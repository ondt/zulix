package dev.ondt.zulix.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.Log
import androidx.datastore.preferences.preferencesDataStoreFile
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.debug.DebugLogs
import dev.ondt.zulix.push.ChannelLooks
import dev.ondt.zulix.push.PeopleNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/** What the app stores, by what it's for. Every file belongs to exactly one, if nothing else to [OTHER]. */
enum class StoragePart {
    MESSAGES,
    PICTURES,
    EMOJI,
    VIDEO_FRAMES,
    ACCOUNT,
    DRAFTS,
    SETTINGS,
    CRASH_REPORTS,
    DEBUG_LOGS,
    BACKGROUND,
    APP,
    COMPILED,
    OTHER,
}

/** One file or folder, by its path as shown. A folder's size is its own entry, without what's in it. */
data class StoredFile(val path: String, val bytes: Long)

/** [largest] is only the largest of its [count] files. [limit] is what its caches may grow to, if they have a limit in bytes. */
data class PartUsage(val part: StoragePart, val bytes: Long, val count: Int, val largest: List<StoredFile>, val limit: Long?)

/** Sizes as App info in Android's settings splits them: [data] doesn't hold [cache]. */
data class StorageSplit(val app: Long, val data: Long, val cache: Long) {
    val total get() = app + data + cache
}

/** [parts] has only those with anything in them, largest first; they add up to [counted]'s total. */
data class StorageReport(val parts: List<PartUsage>, val counted: StorageSplit) {
    val total get() = counted.total
}

/** What Android says the app takes. */
sealed interface AndroidStorage {
    data class Known(val split: StorageSplit) : AndroidStorage
    data object Unknown : AndroidStorage
}

/** What an APK holds, by kind, compressed as it is there. */
data class ApkContents(val code: Long, val libraries: Long, val emoji: Long, val rest: Long)

/**
 * Counts everything the app stores on the phone. It walks all the folders Android gives the app and
 * looks up which part each file belongs to, rather than going through the parts, so a file no part
 * claims still counts, as [StoragePart.OTHER]. The parts' places come from the code that owns them.
 *
 * Sizes are the space files take up on disk (their blocks), not their lengths: that's what's gone
 * from the phone, and what Android counts too. A folder's own entry counts as well.
 */
@Singleton
class AppStorage @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val messages: MessageDatabases,
    private val accounts: SavedAccounts,
    private val looks: ChannelLooks,
    private val names: PeopleNames,
    private val avatars: AvatarStore,
) {
    private val _report = MutableStateFlow<StorageReport?>(null)

    /** As last counted, or null before the first time. */
    val report: StateFlow<StorageReport?> = _report.asStateFlow()

    private val _android = MutableStateFlow<AndroidStorage?>(null)

    /** As Android last said, or null before the first time. */
    val android: StateFlow<AndroidStorage?> = _android.asStateFlow()

    private val counting = Mutex()

    /** Counts again, unless that's under way already. */
    suspend fun refresh() {
        if (!counting.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                _report.value = count()
                _android.value = askAndroid()
            }
        } finally {
            counting.unlock()
        }
    }

    /** Files and folders at [file] and below, and files named after it, such as "drafts.json.tmp". */
    private class Place(val part: StoragePart, val file: File, val limit: Long? = null) {
        fun has(path: String) = path.startsWith(file.path) && (path.length == file.path.length || path[file.path.length] in "/.")
    }

    private fun places(): List<Place> = listOfNotNull(
        Place(StoragePart.MESSAGES, messages.folder),
        // Coil's own choice of folder and size.
        place(StoragePart.PICTURES, SingletonImageLoader.get(context).diskCache),
        place(StoragePart.PICTURES, avatars.loader.diskCache),
        place(StoragePart.EMOJI, EmojiImages.loader(context).diskCache),
        Place(StoragePart.EMOJI, CacheFile.folder(context)),
        Place(StoragePart.VIDEO_FRAMES, VideoFrameFetcher.folder(context)),
        Place(StoragePart.ACCOUNT, accounts.folder),
        Place(StoragePart.ACCOUNT, accounts.unsentFolder),
        Place(StoragePart.ACCOUNT, looks.file),
        *names.files.map { Place(StoragePart.ACCOUNT, it) }.toTypedArray(),
        Place(StoragePart.ACCOUNT, AccountStore.file(context)),
        Place(StoragePart.DRAFTS, DraftStore.file(context)),
        Place(StoragePart.DRAFTS, FileUploads.folder(context)),
        // The folders of every preferences file, whatever its name. The login and the drafts are in the first too.
        context.preferencesDataStoreFile("any").parentFile?.let { Place(StoragePart.SETTINGS, it) },
        Place(StoragePart.SETTINGS, File(context.dataDir, "shared_prefs")),
        Place(StoragePart.CRASH_REPORTS, CrashRecorder.folder(context)),
        Place(StoragePart.DEBUG_LOGS, DebugLogs.folder(context)),
        Place(StoragePart.COMPILED, context.codeCacheDir),
        Place(StoragePart.COMPILED, protectedStorage().codeCacheDir),
    ).sortedByDescending { it.file.path.length } // the closest place wins

    private fun place(part: StoragePart, cache: DiskCache?) = cache?.let { Place(part, it.directory.toFile(), it.maxSize) }

    private fun protectedStorage() = context.createDeviceProtectedStorageContext()

    private enum class Kind { APP, DATA, CACHE }

    private class Tally {
        var bytes = 0L
        val files = ArrayList<StoredFile>()
    }

    private fun group(file: File): Int? = try {
        Os.lstat(file.path).st_gid
    } catch (_: ErrnoException) {
        null
    }

    private fun count(): StorageReport {
        val places = places()
        val tallies = StoragePart.entries.associateWith { Tally() }
        val kinds = LongArray(Kind.entries.size)

        /** [shown] is the path to show, starting with what the folder is to the app. */
        fun add(shown: String, part: StoragePart, kind: Kind, bytes: Long, isFolder: Boolean) {
            val tally = tallies.getValue(part)
            tally.bytes += bytes
            kinds[kind.ordinal] += bytes
            // Folders are listed only where they may be the only trace of something unknown.
            if (!isFolder || part == StoragePart.OTHER) tally.files += StoredFile(shown + if (isFolder) "/" else "", bytes)
        }

        /** What [partOf] doesn't know belongs with the folder it's in, [within]. */
        fun walk(
            file: File,
            shown: String,
            kind: Kind,
            partOf: (File) -> StoragePart?,
            within: StoragePart = StoragePart.OTHER,
            kindOf: (File, StructStat) -> Kind? = { _, _ -> null },
        ) {
            // Never follows links. Whatever is gone by now or can't be read is left out.
            val stat = try {
                Os.lstat(file.path)
            } catch (_: ErrnoException) {
                return
            }
            val isFolder = OsConstants.S_ISDIR(stat.st_mode)
            val itsKind = kindOf(file, stat) ?: kind
            val part = partOf(file) ?: within
            add(shown, part, itsKind, stat.st_blocks * BLOCK, isFolder)
            if (!isFolder) return
            for (name in file.list() ?: compiledNames(file)) walk(File(file, name), "$shown/$name", itsKind, partOf, part, kindOf)
        }

        val partOf = { file: File ->
            when {
                LIBRARIES.any { file.name.startsWith(it) } -> StoragePart.BACKGROUND
                file.name.startsWith("profileinstall", ignoreCase = true) -> StoragePart.COMPILED
                else -> places.firstOrNull { it.has(file.path) }?.part
            }
        }

        // Its cache folders and the rest of its data, for each of the two storages Android gives it.
        // Android tells them apart by the group a file belongs to, not by its folder: SQLite makes the
        // messages' files in the cache folder with the group of the rest.
        for ((storage, name) in listOf(context to "", protectedStorage() to "device-protected/")) {
            val caches = setOf(storage.cacheDir, storage.codeCacheDir)
            val cacheGroup = group(storage.cacheDir)?.takeIf { it != group(storage.dataDir) }
            walk(storage.dataDir, name + "data", Kind.DATA, partOf) { file, stat ->
                when {
                    cacheGroup != null -> if (stat.st_gid == cacheGroup) Kind.CACHE else Kind.DATA
                    file in caches -> Kind.CACHE
                    else -> null
                }
            }
        }

        // Shared storage. Not through getExternalFilesDir and the like, which would make the folders.
        for (root in sharedStorages()) {
            for ((folder, kind) in listOf("data" to Kind.DATA, "media" to Kind.DATA, "obb" to Kind.APP)) {
                val file = File(root, "Android/$folder/${context.packageName}")
                val cache = File(file, "cache").takeIf { folder == "data" }
                walk(file, "shared/$folder", kind, partOf) { folderOrFile, _ -> if (folderOrFile == cache) Kind.CACHE else null }
            }
        }

        // The APK, with what Android unpacked and compiled from it beside it.
        File(context.applicationInfo.sourceDir).parentFile?.let { folder ->
            val compiled = Place(StoragePart.COMPILED, File(folder, "oat"))
            walk(folder, "app", Kind.APP, { if (compiled.has(it.path)) StoragePart.COMPILED else StoragePart.APP })
        }
        // What Android has noted about which code runs most.
        val user = Process.myUid() / UIDS_PER_USER
        val profile = File("/data/misc/profiles/cur/$user/${context.packageName}/primary.prof")
        walk(profile, "profiles/${profile.name}", Kind.DATA, { StoragePart.COMPILED })

        val limits = places.filter { it.limit != null }.groupBy({ it.part }, { it.limit!! })
        val parts = tallies.filterValues { it.bytes > 0 }.map { (part, tally) ->
            val largest = tally.files.sortedByDescending { it.bytes }.take(LISTED)
            PartUsage(part, tally.bytes, tally.files.size, largest, limits[part]?.sum())
        }.sortedByDescending { it.bytes }
        return StorageReport(
            parts,
            StorageSplit(kinds[Kind.APP.ordinal], kinds[Kind.DATA.ordinal], kinds[Kind.CACHE.ordinal]),
        )
    }

    /** Android lets apps read what's compiled from them, but not list its folders, so their usual names are tried. */
    private fun compiledNames(folder: File): Array<String> = when {
        folder.name == "oat" -> arrayOf("arm64", "arm", "x86_64", "x86")

        folder.parentFile?.name == "oat" -> {
            val apks = listOf(context.applicationInfo.sourceDir) + context.applicationInfo.splitSourceDirs.orEmpty()
            apks.flatMap { apk -> COMPILED_TYPES.map { File(apk).nameWithoutExtension + it } }.toTypedArray()
        }

        else -> emptyArray()
    }

    private fun sharedStorages(): List<File> {
        if (Build.VERSION.SDK_INT < 30) return listOf(Environment.getExternalStorageDirectory())
        return context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { it.directory }.distinct()
    }

    /** Needs no permission for the app itself. */
    private fun askAndroid(): AndroidStorage = try {
        val stats = context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForPackage(context.applicationInfo.storageUuid, context.packageName, Process.myUserHandle())
        // Its data includes the cache.
        AndroidStorage.Known(StorageSplit(stats.appBytes, (stats.dataBytes - stats.cacheBytes).coerceAtLeast(0), stats.cacheBytes))
    } catch (e: Exception) {
        Log.w(TAG, "Android didn't say how much the app stores: ${e::class.simpleName}")
        AndroidStorage.Unknown
    }

    /** What the saved messages take, in each account's file. */
    suspend fun messageFiles(): List<MessageFile> = withContext(Dispatchers.IO) { messages.measure() }

    suspend fun apkContents(): ApkContents? = withContext(Dispatchers.IO) {
        try {
            val apk = File(context.applicationInfo.sourceDir)
            var code = 0L
            var libraries = 0L
            var emoji = 0L
            ZipFile(apk).use { zip ->
                for (entry in zip.entries()) {
                    when {
                        entry.name.endsWith(".dex") -> code += entry.compressedSize
                        entry.name.startsWith("lib/") -> libraries += entry.compressedSize
                        entry.name.startsWith("assets/${EmojiImages.FOLDER}/") -> emoji += entry.compressedSize
                    }
                }
            }
            ApkContents(code, libraries, emoji, apk.length() - code - libraries - emoji)
        } catch (_: IOException) {
            null // replaced by an update just now
        }
    }

    private companion object {
        const val TAG = "AppStorage"

        /** The unit of st_blocks, whatever the file system's own blocks are. */
        const val BLOCK = 512L
        const val UIDS_PER_USER = 100_000

        /** How many of a part's files are listed. */
        const val LISTED = 20
        val COMPILED_TYPES = listOf(".odex", ".vdex", ".art", ".sdc")

        /** How the files of WorkManager and Firebase start, which push and background work need. */
        val LIBRARIES = listOf("androidx.work.", "com.google.", "PersistedInstallation", "FirebaseHeartBeat")
    }
}
