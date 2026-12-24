package dev.ondt.zulix

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import dev.ondt.zulix.data.AccountStore
import java.io.File

/** Things only a real phone or emulator has. */
object Device {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
        .use { it.readBytes().decodeToString() }

    /** The whole screen, with Android's own bars and keyboard. Read it from the app's external files. */
    fun screenshot(name: String) {
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "screens").apply { mkdirs() }
        val image = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Logs out of everything, without telling a server. */
suspend fun AccountStore.removeAll() = all().forEach { remove(it.key) }
