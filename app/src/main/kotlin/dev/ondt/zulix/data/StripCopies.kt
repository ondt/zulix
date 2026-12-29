package dev.ondt.zulix.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** What Coil loads to show the copy of the small picture at [url] that [StripCopies] has. */
data class StripCopy(val account: AccountKey, val url: String)

/**
 * Copies of small pictures at the size the media viewer's filmstrip shows them. The server's thumbnails are ten times as large, and a
 * video's frame or another site's picture more, so a fling along pictures seen before needs neither the network nor much decoding.
 *
 * They're WebP, a third smaller than JPEG at about 3 kB, in one database, as files would each take up at least 4 kB. Those not used
 * for longest go first once they take more than [MAX_BYTES].
 */
@Singleton
class StripCopies @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    private val helper by lazy {
        val folder = folder(context).apply { mkdirs() }
        object : SQLiteOpenHelper(context, File(folder, "copies.db").path, null, VERSION) {
            override fun onConfigure(db: SQLiteDatabase) {
                db.enableWriteAheadLogging()
            }

            override fun onCreate(db: SQLiteDatabase) = db.execSQL(
                "CREATE TABLE copy (account TEXT NOT NULL, url TEXT NOT NULL, used INTEGER NOT NULL, picture BLOB NOT NULL, " +
                    "PRIMARY KEY (account, url))",
            )

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                db.execSQL("DROP TABLE copy")
                onCreate(db)
            }

            override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = onUpgrade(db, oldVersion, newVersion)
        }
    }

    /** Those shown since the last [add]. On [dispatcher]. */
    private val shown = HashSet<StripCopy>()

    /** The WebP file's bytes, or null without a copy. */
    suspend fun read(copy: StripCopy): ByteArray? = use { db ->
        db.rawQuery("SELECT picture FROM copy WHERE account = ? AND url = ?", arrayOf(copy.account.id, copy.url)).use {
            if (it.moveToFirst()) it.getBlob(0).also { shown += copy } else null
        }
    }

    /** Which of these there are copies of. */
    suspend fun having(account: AccountKey, urls: Collection<String>): Set<String> = use { db ->
        urls.chunked(500).flatMapTo(HashSet()) { some ->
            db.rawQuery(
                "SELECT url FROM copy WHERE account = ? AND url IN (${some.joinToString { "?" }})",
                (listOf(account.id) + some).toTypedArray(),
            ).use { rows -> List(rows.count) { rows.moveToPosition(it).let { rows.getString(0) } } }
        }
    }.orEmpty()

    /** Keeps a copy of [picture], as already decoded, no larger than [side] each way. */
    suspend fun add(copy: StripCopy, picture: Bitmap, side: Int) {
        val bytes = withContext(Dispatchers.Default) { encoded(picture, side) } ?: return
        use { db ->
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                val row = ContentValues().apply {
                    put("account", copy.account.id)
                    put("url", copy.url)
                    put("used", now)
                    put("picture", bytes)
                }
                db.insertWithOnConflict("copy", null, row, SQLiteDatabase.CONFLICT_REPLACE)
                for (seen in shown) {
                    db.execSQL("UPDATE copy SET used = ? WHERE account = ? AND url = ?", arrayOf<Any>(now, seen.account.id, seen.url))
                }
                shown.clear()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            trim(db)
        }
    }

    /** The account was logged out. */
    suspend fun forget(account: AccountKey) {
        use { db -> db.delete("copy", "account = ?", arrayOf(account.id)) }
    }

    private var bytes = -1L
    private var added = 0

    private fun trim(db: SQLiteDatabase) {
        // Adding it all up reads the whole table, so not each time.
        if (bytes >= 0 && ++added < TRIM_EVERY) return
        added = 0
        bytes = db.compileStatement("SELECT COALESCE(SUM(LENGTH(picture)), 0) FROM copy").use { it.simpleQueryForLong() }
        if (bytes <= MAX_BYTES) return
        // Down to nine tenths, so that this comes rarely.
        val over = bytes - MAX_BYTES * 9 / 10
        var gone = 0L
        val rows = ArrayList<Long>()
        db.rawQuery("SELECT rowid, LENGTH(picture) FROM copy ORDER BY used", null).use {
            while (gone < over && it.moveToNext()) {
                rows += it.getLong(0)
                gone += it.getLong(1)
            }
        }
        db.delete("copy", "rowid IN (${rows.joinToString()})", null)
    }

    /** Null where the database can't be used: the pictures then come as they do without copies. */
    private suspend fun <T> use(block: (SQLiteDatabase) -> T): T? = withContext(dispatcher) {
        try {
            block(helper.writableDatabase)
        } catch (_: SQLiteException) {
            null
        }
    }

    /** The middle of [picture], as a tile shows it. */
    private fun encoded(picture: Bitmap, side: Int): ByteArray? {
        val soft = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) ?: return null else picture
        val shorter = minOf(soft.width, soft.height)
        val size = minOf(side, shorter)
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val left = (soft.width - shorter) / 2
        val top = (soft.height - shorter) / 2
        Canvas(tile).drawBitmap(
            soft,
            Rect(left, top, left + shorter, top + shorter),
            Rect(0, 0, size, size),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        if (soft !== picture) soft.recycle()
        val format = if (Build.VERSION.SDK_INT >= 30) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        val out = ByteArrayOutputStream()
        val isDone = tile.compress(format, QUALITY, out)
        tile.recycle()
        return out.toByteArray().takeIf { isDone }
    }

    object CopyKeyer : Keyer<StripCopy> {
        override fun key(data: StripCopy, options: Options) = "strip-copy:${data.account.id}:${data.url}"
    }

    class FetcherFactory(private val context: Context) : Fetcher.Factory<StripCopy> {
        override fun create(data: StripCopy, options: Options, imageLoader: ImageLoader) = object : Fetcher {
            override suspend fun fetch(): FetchResult {
                val bytes = get(context).read(data) ?: throw IOException("No copy")
                return SourceFetchResult(ImageSource(Buffer().write(bytes), FileSystem.SYSTEM), "image/webp", DataSource.DISK)
            }
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun stripCopies(): StripCopies
    }

    companion object {
        const val MAX_BYTES = 20L * 1024 * 1024
        private const val VERSION = 1
        private const val QUALITY = 75
        private const val TRIM_EVERY = 100

        fun folder(context: Context) = File(context.cacheDir, "filmstrip")

        fun get(context: Context): StripCopies =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).stripCopies()
    }
}
