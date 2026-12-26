package dev.ondt.zulix

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.data.ShownLogins
import dev.ondt.zulix.data.UserInput
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.AnimationSpeed
import dev.ondt.zulix.ui.BubbleApp
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.showNavigationButtonsPlainly
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * One conversation in a notification's bubble, in its own account, whichever one the app has open. Android starts
 * an instance for each conversation, told apart by the notification's intent. Collapsing the
 * bubble stops it, so it's on screen exactly while expanded.
 */
@AndroidEntryPoint
class BubbleActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager

    @Inject lateinit var shown: ShownLogins

    private val stay: BubbleViewModel by viewModels()

    @Inject lateinit var userInput: UserInput

    @Inject lateinit var animationSpeed: AnimationSpeed

    override fun onCreate(savedInstanceState: Bundle?) {
        StartTimes.runsWithoutScreen()
        super.onCreate(savedInstanceState)
        val conversation = MessageNotifications.conversation(intent) ?: return finish()
        val owner = ShortcutOwner.of(intent) ?: return finish()
        stay.use(owner.account)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { sessions.sessions.show(owner.account) } }
        enableEdgeToEdge()
        window.showNavigationButtonsPlainly()
        setContent(animationSpeed.recomposerFor(this)) {
            val state by remember { sessions.sessions.state(owner.account) }
                .collectAsStateWithLifecycle(remember { sessions.sessions.now(owner.account) })
            (state as? SessionState.LoggedIn)?.let(shown::add)
            when (val current = state) {
                is SessionState.LoggedIn -> BubbleApp(current, conversation) { openInApp(LaunchRequest(screen = it, owner = owner)) }

                // Logging out cancels the notifications and so their bubbles; this is only a moment.
                is SessionState.LoggedOut -> LaunchedEffect(Unit) { finish() }

                SessionState.Loading -> {}
            }
        }
    }

    override fun onUserInteraction() {
        userInput.happened.set(true)
    }

    /** Opens the full app there. Android collapses the bubble as it comes up. */
    private fun openInApp(request: LaunchRequest) {
        startActivity(InAppRequest.intent(this, request))
    }
}

/** Keeps the account in use while the bubble is collapsed too, as its screens stay. */
@HiltViewModel
class BubbleViewModel @Inject constructor(private val sessions: SessionManager) : ViewModel() {
    private var isUsing = false

    fun use(account: AccountKey) {
        if (isUsing) return
        isUsing = true
        viewModelScope.launch { sessions.sessions.state(account).collect {} }
    }
}

/** What a bubble or the share sheet asks the full app for. Kept in memory, so no other app can ask for it. */
internal object InAppRequest {
    const val ACTION = "dev.ondt.zulix.IN_APP_REQUEST"

    @Volatile private var request: LaunchRequest? = null

    /** Opens the full app with [request]. */
    fun intent(context: Context, request: LaunchRequest): Intent {
        this.request = request
        return Intent(context, ZulixActivity::class.java).setAction(ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun take(): LaunchRequest? = request.also { request = null }
}
