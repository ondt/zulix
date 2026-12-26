package dev.ondt.zulix

import android.content.Intent
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.app.ActivityCompat
import androidx.core.content.LocusIdCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.LauncherIcons
import dev.ondt.zulix.data.LoginRepository
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.data.ShownLogins
import dev.ondt.zulix.data.UserInput
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.AnimationSpeed
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ZulixApp
import dev.ondt.zulix.ui.components.showNavigationButtonsPlainly
import dev.ondt.zulix.ui.isZulipLink
import dev.ondt.zulix.ui.organizations.SwitchNote
import dev.ondt.zulix.ui.organizations.SwitchNotes
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ZulixActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager

    @Inject lateinit var shown: ShownLogins

    @Inject lateinit var accounts: AccountStore

    @Inject lateinit var notes: SwitchNotes

    @Inject lateinit var userInput: UserInput

    @Inject lateinit var animationSpeed: AnimationSpeed

    @Inject lateinit var launcherIcons: LauncherIcons

    @Inject lateinit var choices: ChoiceStores

    private var request by mutableStateOf<LaunchRequest?>(null)

    /** A request whose account is being opened. */
    private var coming by mutableStateOf<LaunchRequest?>(null)

    /** How many lists aren't there yet, see [dev.ondt.zulix.ui.home.KeepSplashScreen]. */
    var listsComing = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        StartTimes.begin(this)
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { sessions.showOpen() } }
        enableEdgeToEdge()
        window.showNavigationButtonsPlainly()
        var hasShown = false
        // Until a frame has them. The state alone would let one with the old ones through.
        var hasLooks = choices.areRead
        splash.setKeepOnScreenCondition { !hasLooks || !hasShown || listsComing > 0 }
        // After a restart the saved screens already include whatever this intent asked for, if it came that far.
        if (savedInstanceState?.getBoolean(IS_REQUEST_OPEN) != false) read(intent)?.let(::handle)
        setContent(animationSpeed.recomposerFor(this)) {
            val state by sessions.state.collectAsStateWithLifecycle()
            (state as? SessionState.LoggedIn)?.let(shown::add)
            LaunchedEffect(Unit) {
                choices.awaitRead()
                withFrameNanos {}
                hasLooks = true
            }
            // It starts with what was asked for, rather than show another account first.
            if (!hasShown && coming != null) return@setContent
            // What's composed, as the state may change between that and the drawing.
            hasShown = state != SessionState.Loading
            ZulixApp(state, request, onRequestHandled = { request = null })
        }
        StartTimes.watchFirstFrame(this)
        // 0.66.0 set a splash screen theme for each app icon, which Android remembers by name until it's cleared. It
        // ignores the names of removed themes, so this only tidies up and can go once nobody updates from 0.66.0.
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setSplashScreenTheme(Resources.ID_NULL)
        if (savedInstanceState == null) nameTask()
    }

    /** Notifications, shortcuts and links open the activity itself, for which the recent apps show the default icon. */
    private fun nameTask() {
        if (intent.component?.className == ZulixActivity::class.java.name) launcherIcons.nameTask()
    }

    private var locus: LocusIdCompat? = null

    /**
     * Tells Android which conversation is on screen, so it hides that conversation's bubble
     * meanwhile. Only here: a bubble showing its own conversation must stay.
     */
    fun showLocus(id: LocusIdCompat) {
        locus = id
        ActivityCompat.setLocusContext(this, id, null)
        reportLocus()
    }

    /** Ends [showLocus], unless another screen set its own since. */
    fun hideLocus(id: LocusIdCompat) {
        if (locus != id) return
        locus = null
        ActivityCompat.setLocusContext(this, null, null)
        reportLocus()
    }

    /**
     * Android sends a task's locus on to the bubbles only with its next window layout, which
     * a screen change inside Compose doesn't cause. Setting the window's attributes again does.
     */
    private fun reportLocus() {
        window.attributes = window.attributes
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(IS_REQUEST_OPEN, request != null || coming != null)
    }

    override fun onUserInteraction() {
        userInput.happened.set(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // The intent that only names the task may come before the request of the one it follows was handled.
        read(intent)?.let(::handle)
        nameTask()
    }

    /** Opens its account first. If that isn't logged in, [ZulixApp] says so. */
    private fun handle(asked: LaunchRequest) {
        val owner = asked.owner
        if (owner == null) {
            coming = null
            request = asked
            return
        }
        coming = asked
        lifecycleScope.launch {
            val before = accounts.open()
            val isOpen = sessions.open(owner.account)
            // Another one may have come meanwhile.
            if (coming !== asked) return@launch
            val hasTarget = asked.conversation != null || asked.screen != null || asked.link != null
            if (hasTarget && isOpen && before != null && before.key != owner.account && !before.hasEnded) {
                notes.tell(SwitchNote.Opened(owner.account, before.key))
            }
            coming = null
            request = asked
        }
    }

    private fun read(intent: Intent): LaunchRequest? {
        // Reopening from the recent apps list repeats the original intent.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        if (intent.action == BubbleActivity.ACTION_FROM_BUBBLE) return BubbleHandoff.take()
        val redirect = intent.data?.takeIf(LoginRepository::isLoginRedirect)
        val conversation = MessageNotifications.conversation(intent)
        val channel = MessageNotifications.channelId(intent)?.let { Screen.ChannelTopics(it) }
        val owner = ShortcutOwner.of(intent)
        return when {
            redirect != null -> LaunchRequest(loginRedirect = redirect)

            // Without an account, there's no telling whose it is. With only that, it's to open the organization.
            owner == null -> null

            else -> LaunchRequest(
                conversation,
                screen = channel,
                link = MessageNotifications.link(intent)?.takeIf { isZulipLink(it, owner.account.realmUrl) },
                owner = owner,
                isShared = MessageNotifications.isShared(intent),
            )
        }
    }

    private companion object {
        const val IS_REQUEST_OPEN = "is_request_open"
    }
}
