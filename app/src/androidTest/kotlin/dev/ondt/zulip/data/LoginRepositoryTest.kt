package dev.ondt.zulip.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LoginRepositoryTest {
    /** Encrypts the way the server's mobile_auth_otp.py does: XOR, digit by hex digit. */
    private fun serverEncrypt(key: String, pad: String): String {
        val hex = key.encodeToByteArray().toHexString()
        return hex.indices.joinToString("") { (hex[it].digitToInt(16) xor pad[it].digitToInt(16)).toString(16) }
    }

    @Test fun readsTheKeyTheServerEncrypts() {
        val key = "abcdefghijklmnopqrstuvwxyz012345"
        val pad = ByteArray(32) { (it * 37).toByte() }.toHexString()
        assertEquals(key, LoginRepository.decryptApiKey(serverEncrypt(key, pad), pad))
    }

    @Test fun refusesKeysMeantForAnotherLogin() {
        val pad = "00".repeat(32)
        assertNull(LoginRepository.decryptApiKey(serverEncrypt("a".repeat(32), "ff".repeat(32)), pad))
        assertNull(LoginRepository.decryptApiKey("zz", pad))
    }

    @Test fun completesServerAddresses() {
        assertEquals("https://chat.example.com", LoginRepository.normalizeUrl(" chat.example.com/ "))
        assertThrows(LoginException::class.java) { LoginRepository.normalizeUrl("http://chat.example.com") }
    }
}
