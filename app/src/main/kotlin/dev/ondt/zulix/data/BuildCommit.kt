package dev.ondt.zulix.data

import android.content.Context
import dev.ondt.zulix.BuildConfig
import java.io.IOException

/**
 * The commit this build was made from, as many builds share one version. It's in an asset that Gradle writes
 * (app/build.gradle.kts) and not in BuildConfig, so that a new commit compiles nothing again.
 */
object BuildCommit {
    private const val ASSET = "commit.txt"
    private const val DIRTY = "-dirty"

    @Volatile private var saved: String? = null

    /** "1234abc", or "1234abc, modified" with changes that weren't committed. Null if it was built without git. */
    fun of(context: Context): String? {
        val commit = saved ?: read(context).also { saved = it }
        return commit.ifEmpty { null }
    }

    /** "1.2.3 (1234abc)", or only the version if it was built without git. */
    fun version(context: Context) = BuildConfig.VERSION_NAME + of(context)?.let { " ($it)" }.orEmpty()

    private fun read(context: Context): String = try {
        val text = context.assets.open(ASSET).use { it.readBytes().decodeToString() }.trim()
        if (text.endsWith(DIRTY)) "${text.removeSuffix(DIRTY)}, modified" else text
    } catch (_: IOException) {
        ""
    }
}
