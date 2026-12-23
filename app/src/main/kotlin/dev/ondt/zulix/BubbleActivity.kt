package dev.ondt.zulix

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.data.UserInput
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.ui.BubbleApp
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.theme.FontSetting
import dev.ondt.zulix.ui.theme.LocalAppFont
import javax.inject.Inject

/**
 * One conversation in a notification's bubble, with the app's login and session. Android starts
 * an instance for each conversation, told apart by the notification's intent. Collapsing the
 * bubble stops it, so it's on screen exactly while expanded.
 */
@AndroidEntryPoint
class BubbleActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager

    @Inject lateinit var userInput: UserInput

    @Inject lateinit var fonts: FontSetting

    override fun onCreate(savedInstanceState: Bundle?) {
        StartTimes.runsWithoutScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val conversation = MessageNotifications.conversation(intent) ?: return finish()
        setContent {
            val state by sessions.state.collectAsStateWithLifecycle()
            val font by fonts.font.collectAsStateWithLifecycle()
            when (val current = state) {
                is SessionState.LoggedIn -> font?.let {
                    CompositionLocalProvider(LocalAppFont provides it) { BubbleApp(current, conversation, ::openInApp) }
                }

                // Logging out cancels the notifications and so their bubbles; this is only a moment.
                is SessionState.LoggedOut -> LaunchedEffect(Unit) { openInApp(null) }

                SessionState.Loading -> {}
            }
        }
    }

    override fun onUserInteraction() {
        userInput.happened.set(true)
    }

    /** Opens the full app, at [screen] if given. Android collapses the bubble as it comes up. */
    private fun openInApp(screen: Screen?) {
        BubbleHandoff.screen = screen
        startActivity(Intent(this, MainActivity::class.java).setAction(ACTION_FROM_BUBBLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        const val ACTION_FROM_BUBBLE = "dev.ondt.zulix.FROM_BUBBLE"
    }
}

/** The screen a bubble asks the full app for. Kept in memory, so no other app can ask for one. */
internal object BubbleHandoff {
    @Volatile var screen: Screen? = null

    fun take(): Screen? = screen.also { screen = null }
}
