package dev.ondt.zulix.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.core.image.EmojiOriginals
import dev.ondt.zulix.core.image.ImageFrames
import dev.ondt.zulix.core.image.OriginalDecision
import dev.ondt.zulix.core.image.OriginalRecord
import dev.ondt.zulix.core.image.StillPictures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Custom emoji as they were uploaded, for drawing them above the 64 px of the server's copies (see
 * [EmojiOriginals]). Each upload is fetched once and kept in the emoji disk cache as a copy no larger
 * than the app ever draws it (the upload itself passes through a temporary file): still ones cropped square like the server's and scaled with the bicubic
 * filter, saved lossless; animated ones as they are, if small enough to play. What was found for each
 * emoji is kept per organization across restarts, so a 404 or a small upload isn't asked for again.
 *
 * Fetched only where data is free: ahead of time by [EmojiPreloader], or when one is drawn.
 */
@Singleton
class EmojiOriginalStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    okHttpClient: OkHttpClient,
    connectivity: AndroidConnectivity,
    @AppScope private val scope: CoroutineScope,
) {
    private val client = okHttpClient.newBuilder().build()
    private val states = ConcurrentHashMap<String, MutableState<OriginalRecord?>>()
    private val opening = Mutex()

    /** What's known of the organization's emoji, in the cache with the copies it describes. */
    @Volatile private var prefs: CacheFile? = null

    @Volatile private var prefsName: String? = null

    /** Where uploads are until their copies are made. */
    private val downloads get() = File(context.cacheDir, "emoji-downloads")
    private val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val fetching = Semaphore(PARALLEL)

    /** One upload at a time, as reading one can take 64 MB ([EmojiOriginals.MAX_PIXELS]). */
    private val reading = Mutex()

    /** Bytes of uploads fetched by [preload] since the app started. */
    private val fetchedAhead = AtomicLong()

    /** True once what's known for the organization has been read. */
    val isOpen: State<Boolean> get() = _isOpen
    private val _isOpen = mutableStateOf(false)

    val isUnmetered: StateFlow<Boolean> = connectivity.isUnmetered.stateIn(scope, SharingStarted.Eagerly, false)

    /** Counts the copies stored, for warming the memory cache again once some have come. */
    val stored: StateFlow<Int> get() = _stored.asStateFlow()
    private val _stored = MutableStateFlow(0)

    /** Reads what's known about [realmUrl]'s emoji. */
    suspend fun open(realmUrl: String) = opening.withLock {
        val name = "emoji_originals_" + MessageDigest.getInstance("SHA-256").digest(realmUrl.toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
        if (name == prefsName) return@withLock
        val opened = CacheFile(context, name)
        val all = withContext(Dispatchers.IO) {
            CacheFile.deleteOldPreferences(context)
            if (prefs == null) downloads.deleteRecursively() // from a process that was killed; nothing is fetched before this
            opened.all()
        }
        states.values.forEach { it.value = null } // another organization's
        all.forEach { (url, value) -> OriginalRecord.decode(value)?.let { mutableState(url).value = it } }
        prefs = opened
        prefsName = name
        _isOpen.value = true
    }

    /** What's known about the upload of the custom emoji at [url], as state that a picture can follow. */
    fun state(url: String): State<OriginalRecord?> = mutableState(url)

    private fun mutableState(url: String) = states.computeIfAbsent(url) { mutableStateOf(null) }

    fun record(url: String): OriginalRecord? = states[url]?.value

    /** The side of the copies stored: the largest an emoji is drawn, rounded up. Follows the font size. */
    fun cap(): Int = EmojiOriginals.storedSide(EmojiImages.largestDrawnPixels(context))

    /** An emoji at [url] is being drawn [pixels] square: fetches its upload now, if it should (see [EmojiOriginals.fetchesOnDemand]). */
    fun onDrawn(url: String, pixels: Int) {
        if (prefs == null) return
        if (EmojiOriginals.fetchesOnDemand(pixels, record(url), cap(), isUnmetered.value)) scope.launch { fetch(url) }
    }

    /** Its stored copy has gone from the disk cache, so it's fetched again when wanted. */
    fun lost(url: String, record: OriginalRecord) {
        if (record(url) == record) set(url, null)
    }

    /** The phone couldn't read the stored copy. */
    fun unreadable(url: String) {
        if (record(url) is OriginalRecord.Ready) set(url, OriginalRecord.Absent)
    }

    /** Forgets emoji the organization no longer has ([urls] are all it has, deactivated ones too). */
    fun retain(urls: Set<String>) {
        val known = prefs?.all()?.keys ?: return
        for (url in EmojiOriginals.stale(known, urls)) {
            (record(url) as? OriginalRecord.Ready)?.let { removeCopy(url, it.stored) }
            set(url, null)
        }
    }

    /**
     * Fetches the uploads of [urls], in this order, that aren't stored yet, if data is free. First
     * checks the stored copies are still on disk: the phone may have cleared the cache. Stops after
     * [EmojiOriginals.MAX_PRELOAD_BYTES], and once the emoji cache is half full, so that a large set of
     * emoji can't push its own copies out and fetch them again each time.
     */
    suspend fun preload(urls: List<String>) = coroutineScope {
        if (prefs == null) return@coroutineScope
        val cache = EmojiImages.loader(context).diskCache
        withContext(Dispatchers.IO) {
            for (url in urls) {
                val ready = record(url) as? OriginalRecord.Ready ?: continue
                if (cache?.openSnapshot(EmojiOriginals.diskKey(url, ready.stored))?.use { } == null) lost(url, ready)
            }
        }
        val wanted = EmojiOriginals.toPreload(urls, ::record, cap(), isUnmetered.value)
        if (wanted.isNotEmpty()) Log.d(TAG, "Fetching ${wanted.size} uploads")
        wanted.map { url -> async { fetch(url, isAhead = true) } }.awaitAll()
    }

    private fun hasRoomAhead(): Boolean {
        val cache = EmojiImages.loader(context).diskCache ?: return false
        return fetchedAhead.get() < EmojiOriginals.MAX_PRELOAD_BYTES && cache.size < cache.maxSize / 2
    }

    private suspend fun fetch(url: String, isAhead: Boolean = false) {
        if (!inFlight.add(url)) return
        try {
            fetching.withPermit { if (!isAhead || withContext(Dispatchers.IO) { hasRoomAhead() }) fetchNow(url, isAhead) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't fetch the upload of $url", e) // tried again later
        } finally {
            inFlight.remove(url)
        }
    }

    private suspend fun fetchNow(url: String, isAhead: Boolean) {
        val cap = cap()
        val previous = record(url)
        if (!EmojiOriginals.needsFetch(previous, cap)) return
        val file = File(downloads, UUID.randomUUID().toString())
        val record = try {
            val fetched = runInterruptible(Dispatchers.IO) { download(url, file, EmojiOriginals.maxDownload(url)) }
            if (isAhead) fetchedAhead.addAndGet(file.length())
            when (fetched) {
                Fetched.NONE -> OriginalRecord.Absent
                Fetched.TOO_LARGE -> OriginalRecord.Heavy(0)
                Fetched.WHOLE -> reading.withLock { withContext(Dispatchers.Default) { store(url, file, cap) } }
            }
        } finally {
            file.delete()
        }
        if (previous is OriginalRecord.Ready && (record !is OriginalRecord.Ready || record.stored != previous.stored)) {
            removeCopy(url, previous.stored)
        }
        set(url, record)
    }

    private enum class Fetched { WHOLE, TOO_LARGE, NONE }

    /** The upload of [url] into [file], unless it's larger than [most] bytes, whatever the server says of its size. */
    private fun download(url: String, file: File, most: Long): Fetched =
        client.newCall(Request.Builder().url(EmojiOriginals.originalUrl(url)).build()).execute().use { response ->
            when {
                // none: uploaded before servers kept them
                response.code in 400..499 -> Fetched.NONE

                !response.isSuccessful -> throw java.io.IOException("HTTP ${response.code}")

                response.body.contentLength() > most -> Fetched.TOO_LARGE

                else -> {
                    downloads.mkdirs()
                    file.sink().use { sink ->
                        val chunk = Buffer()
                        var total = 0L
                        while (total <= most) {
                            val count = response.body.source().read(chunk, 1L shl 16)
                            if (count < 0) return Fetched.WHOLE
                            sink.write(chunk, count)
                            total += count
                        }
                    }
                    Fetched.TOO_LARGE
                }
            }
        }

    /** Makes and stores the copy of an upload that's arrived in [file], and says what was done. */
    private fun store(url: String, file: File, cap: Int): OriginalRecord {
        // Only one small enough to be kept has its frames counted.
        val isAnimated = if (file.length() <= EmojiOriginals.ANIMATED_KEEP_BYTES) {
            ImageFrames.isAnimated(file.readBytes())
        } else {
            ImageFrames.mayBeAnimated(file.source().buffer().use { it.readByteArray(21) })
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (isAnimated) {
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return OriginalRecord.Absent
            return when (val decision = EmojiOriginals.decide(bounds.outWidth, bounds.outHeight, true, file.length(), cap)) {
                is OriginalDecision.Small -> OriginalRecord.Small(decision.side)

                is OriginalDecision.Heavy -> OriginalRecord.Heavy(decision.side)

                is OriginalDecision.KeepAsIs -> {
                    write(url, decision.side, file.readBytes())
                    OriginalRecord.Ready(decision.side, decision.side, isAnimated = true)
                }

                is OriginalDecision.Derive -> error("Animated")
            }
        }
        var decision: OriginalDecision? = null
        val isReadInRows = file.inputStream().buffered().use(StillPictures::isReadInRows)
        val bitmap = try {
            decodeStill(file, bounds) { width, height ->
                EmojiOriginals.decide(width, height, false, file.length(), cap, isReadInRows).also { decision = it }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the upload of $url", e)
            return OriginalRecord.Absent
        }
        return when (val decided = decision) {
            is OriginalDecision.Derive -> {
                val square = resizeBicubic(bitmap ?: return OriginalRecord.Absent, decided.stored, crop = true)
                val encoded = java.io.ByteArrayOutputStream().also {
                    @Suppress("DEPRECATION")
                    square.compress(
                        if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.PNG,
                        100,
                        it,
                    )
                }.toByteArray()
                write(url, decided.stored, encoded)
                OriginalRecord.Ready(decided.side, decided.stored, isAnimated = false)
            }

            is OriginalDecision.Small -> OriginalRecord.Small(decided.side)

            is OriginalDecision.Heavy -> OriginalRecord.Heavy(decided.side)

            else -> OriginalRecord.Absent
        }
    }

    /**
     * Decodes a still picture, reading it at the fraction [decide] gives once its size is known, or
     * nothing if it decides on no copy. Turned as its EXIF data says, as the server does, where the
     * phone can (Android 9 and later).
     */
    private fun decodeStill(file: File, bounds: BitmapFactory.Options, decide: (Int, Int) -> OriginalDecision): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            return try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val decision = decide(info.size.width, info.size.height)
                    if (decision !is OriginalDecision.Derive) throw NoCopy()
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetSampleSize(decision.sampleSize)
                }
            } catch (_: NoCopy) {
                null
            }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw java.io.IOException("Unreadable")
        val decision = decide(bounds.outWidth, bounds.outHeight)
        if (decision !is OriginalDecision.Derive) return null
        return BitmapFactory.decodeFile(
            file.path,
            BitmapFactory.Options().apply {
                inSampleSize = decision.sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: throw java.io.IOException("Unreadable")
    }

    private class NoCopy : RuntimeException()

    /** Into the emoji disk cache, with no metadata: [OriginalEmoji.Fetcher] reads it. */
    private fun write(url: String, stored: Int, bytes: ByteArray) {
        val cache = EmojiImages.loader(context).diskCache ?: throw java.io.IOException("No disk cache")
        val editor = cache.openEditor(EmojiOriginals.diskKey(url, stored)) ?: throw java.io.IOException("Being written")
        try {
            cache.fileSystem.write(editor.data) { write(bytes) }
            cache.fileSystem.write(editor.metadata) { }
            editor.commit()
        } catch (e: Exception) {
            editor.abort()
            throw e
        }
    }

    private fun removeCopy(url: String, stored: Int) {
        EmojiImages.loader(context).diskCache?.remove(EmojiOriginals.diskKey(url, stored))
    }

    private fun set(url: String, record: OriginalRecord?) {
        mutableState(url).value = record
        prefs?.set(url, record?.encode())
        if (record is OriginalRecord.Ready) _stored.update { it + 1 }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun emojiOriginals(): EmojiOriginalStore
    }

    companion object {
        private const val TAG = "EmojiOriginals"

        /** Each upload, up to [EmojiOriginals.maxDownload], is on disk while it's made smaller. */
        private const val PARALLEL = 3

        fun get(context: Context): EmojiOriginalStore =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).emojiOriginals()
    }
}
