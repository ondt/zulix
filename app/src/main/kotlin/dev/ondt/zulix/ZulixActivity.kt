package dev.ondt.zulix

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.LocusIdCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.LauncherIcons
import dev.ondt.zulix.data.LoginRepository
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.data.UserInput
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.ZulixApp
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ZulixActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager

    @Inject lateinit var userInput: UserInput

    @Inject lateinit var launcherIcons: LauncherIcons

    private var request by mutableStateOf<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        StartTimes.begin(this)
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
        StartTimes.watchFirstFrame(this)
        if (Build.VERSION.SDK_INT >= 31) lifecycleScope.launch { followIcon() }
        if (savedInstanceState == null) nameTask()
    }

    /** The app's next starts, from a notification too, show the chosen app icon on the splash screen. Android remembers it. */
    @RequiresApi(31)
    private suspend fun followIcon() = launcherIcons.chosen.filterNotNull().collect {
        splashScreen.setSplashScreenTheme(it.splashTheme)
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

    override fun onUserInteraction() {
        userInput.happened.set(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // The intent that only names the task may come before the request of the one it follows was handled.
        read(intent)?.let { request = it }
        nameTask()
    }

    private fun read(intent: Intent): LaunchRequest? {
        // Reopening from the recent apps list repeats the original intent.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        if (intent.action == BubbleActivity.ACTION_FROM_BUBBLE) return BubbleHandoff.take()?.let { LaunchRequest(screen = it) }
        val redirect = intent.data?.takeIf(LoginRepository::isLoginRedirect)
        val conversation = MessageNotifications.conversation(intent)
        return if (redirect == null && conversation == null) null else LaunchRequest(conversation, redirect)
    }
}
