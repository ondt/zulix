package dev.ondt.zulix.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.ondt.zulix.Device
import dev.ondt.zulix.core.api.ExternalAuthMethod
import dev.ondt.zulix.core.api.ServerSettings
import dev.ondt.zulix.ui.login.LoginContent
import dev.ondt.zulix.ui.login.LoginUiState
import dev.ondt.zulix.ui.theme.ZulixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LoginContentTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = mutableListOf<String>()

    /** A server like one that only allows Google through SAML. */
    private fun show(canBrowsePrivately: Boolean) = compose.setContent {
        ZulixTheme {
            LoginContent(
                LoginUiState(
                    ServerSettings(
                        "13.5",
                        517,
                        "https://chat.example.com",
                        "Example Org",
                        externalMethods = listOf(ExternalAuthMethod("saml:google", "Google", loginUrl = "/accounts/login/social/saml/google")),
                    ),
                ),
                wasRevoked = false,
                canBrowsePrivately,
                onFindServer = {},
                onBrowser = { method, isPrivate -> calls += "${method.displayName} private=$isPrivate" },
                onPassword = { _, _ -> calls += "password" },
                onApiKey = { email, key -> calls += "$email $key" },
                onChangeServer = {},
            )
        }
    }

    @Test fun canAskForAPrivateWindow() {
        show(canBrowsePrivately = true)
        compose.onNodeWithText("Log in with Google").performClick()
        compose.onNodeWithText("Choose the account myself").performClick()
        compose.waitForIdle()
        Device.screenshot("login_methods")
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
        compose.waitForIdle()
        Device.screenshot("login_api_key")
        compose.onNodeWithText("Log in").performClick()
        assertEquals(listOf("me@example.com secret"), calls)
    }
}
