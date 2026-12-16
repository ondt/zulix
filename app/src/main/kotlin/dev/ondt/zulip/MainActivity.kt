package dev.ondt.zulip

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulip.data.LoginRepository
import dev.ondt.zulip.data.SessionManager
import dev.ondt.zulip.data.SessionState
import dev.ondt.zulip.push.MessageNotifications
import dev.ondt.zulip.ui.LaunchRequest
import dev.ondt.zulip.ui.ZulipApp
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager

    private var request by mutableStateOf<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        splash.setKeepOnScreenCondition { sessions.state.value == SessionState.Loading }
        // After a restart the saved screens already include whatever this intent asked for.
        if (savedInstanceState == null) request = read(intent)
        setContent {
            val state by sessions.state.collectAsStateWithLifecycle()
            ZulipApp(state, request, onRequestHandled = { request = null })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request = read(intent)
    }

    private fun read(intent: Intent): LaunchRequest? {
        // Reopening from the recent apps list repeats the original intent.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val redirect = intent.data?.takeIf(LoginRepository::isLoginRedirect)
        val conversation = MessageNotifications.conversation(intent)
        return if (redirect == null && conversation == null) null else LaunchRequest(conversation, redirect)
    }
}
