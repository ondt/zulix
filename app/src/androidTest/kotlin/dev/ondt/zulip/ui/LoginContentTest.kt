package dev.ondt.zulip.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.ondt.zulip.core.api.ExternalAuthMethod
import dev.ondt.zulip.core.api.ServerSettings
import dev.ondt.zulip.ui.login.LoginContent
import dev.ondt.zulip.ui.login.LoginUiState
import dev.ondt.zulip.ui.theme.ZulipTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LoginContentTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = mutableListOf<String>()

    /** A server like one that only allows Google through SAML. */
    private fun show(canBrowsePrivately: Boolean) = compose.setContent {
        ZulipTheme {
            LoginContent(LoginUiState(ServerSettings("13.5", 517, "https://chat.example.com", "Example Org",
                externalMethods = listOf(ExternalAuthMethod("saml:google", "Google", loginUrl = "/accounts/login/social/saml/google")))),
                wasRevoked = false, canBrowsePrivately, onFindServer = {},
                onBrowser = { method, isPrivate -> calls += "${method.displayName} private=$isPrivate" },
                onPassword = { _, _ -> calls += "password" }, onApiKey = { email, key -> calls += "$email $key" }, onChangeServer = {})
        }
    }

    @Test fun canAskForAPrivateWindow() {
        show(canBrowsePrivately = true)
        compose.onNodeWithText("Log in with Google").performClick()
        compose.onNodeWithText("Choose the account myself").performClick()
        compose.onRoot().captureRoboImage("build/screens/login_methods.png")
        compose.onNodeWithText("Log in with Google").performClick()
        assertEquals(listOf("Google private=false", "Google private=true"), calls)
    }

    @Test fun hidesThePrivateOptionWhenTheBrowserLacksIt() {
        show(canBrowsePrivately = false)
        compose.onNodeWithText("Choose the account myself").assertDoesNotExist()
    }

    @Test fun acceptsAnApiKeyEvenWithoutPasswordLogin() {
        show(canBrowsePrivately = true)
        compose.onNodeWithText("Log in with an API key").performClick()
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("me@example.com")
        compose.onNode(hasSetTextAction() and hasText("API key")).performTextInput("secret")
        compose.onRoot().captureRoboImage("build/screens/login_api_key.png")
        compose.onNodeWithText("Log in").performClick()
        assertEquals(listOf("me@example.com secret"), calls)
    }
}
