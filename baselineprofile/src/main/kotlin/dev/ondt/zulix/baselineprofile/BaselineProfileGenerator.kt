package dev.ondt.zulix.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the code the release build runs, for the Baseline Profile (compiled ahead of time on
 * install) and the Startup Profile (laid out first in the dex files). It never logs in, so it only
 * covers a cold start up to the login screen and typing a server address there; everything behind
 * the login runs from the libraries' own profiles and the JIT.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun startup() = rule.collect(PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        device.wait(Until.hasObject(By.text(SERVER_FIELD)), TIMEOUT_MS)
    }

    @Test
    fun typeServerAddress() = rule.collect(PACKAGE) {
        pressHome()
        startActivityAndWait()
        val field = device.wait(Until.findObject(By.text(SERVER_FIELD)), TIMEOUT_MS)
            ?: error("No login screen")
        field.click()
        // Typed only: the app doesn't look the address up until Continue is pressed.
        field.text = "chat.example.com"
        device.waitForIdle()
    }

    private companion object {
        const val PACKAGE = "dev.ondt.zulix"
        const val SERVER_FIELD = "Server address"
        const val TIMEOUT_MS = 10_000L
    }
}
