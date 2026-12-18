package dev.ondt.zulix

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.LoginRepository
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.data.UserInput
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.ZulixApp
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager
    @Inject lateinit var userInput: UserInput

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
            ZulixApp(state, request, onRequestHandled = { request = null })
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) userInput.happened.set(true)
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        userInput.happened.set(true)
        return super.dispatchKeyEvent(event)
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
