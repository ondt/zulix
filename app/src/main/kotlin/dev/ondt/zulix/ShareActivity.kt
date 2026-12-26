package dev.ondt.zulix

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.ShownLogins
import dev.ondt.zulix.data.UserInput
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.ui.AnimationSpeed
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.components.showNavigationButtonsPlainly
import dev.ondt.zulix.ui.share.ShareSheet
import dev.ondt.zulix.ui.share.ShareViewModel
import dev.ondt.zulix.ui.share.Shared
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * What other apps share comes here. It's only a sheet over them that asks for a conversation, which then opens in
 * [ZulixActivity] with a draft of it. Nothing is sent from here.
 */
@AndroidEntryPoint
class ShareActivity : ComponentActivity() {
    @Inject lateinit var sessions: SessionManager

    @Inject lateinit var shown: ShownLogins

    @Inject lateinit var userInput: UserInput

    @Inject lateinit var animationSpeed: AnimationSpeed

    private val viewModel: ShareViewModel by viewModels()

    private var returning: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        StartTimes.runsWithoutScreen()
        super.onCreate(savedInstanceState)
        if (viewModel.isNew) {
            if (!Shared.isIn(intent)) return finish()
            viewModel.take(intent, isAgain = savedInstanceState != null)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.account.collectLatest { if (it != null) sessions.sessions.show(it) }
            }
        }
        enableEdgeToEdge()
        window.showNavigationButtonsPlainly()
        setContent(animationSpeed.recomposerFor(this)) {
            val opening = viewModel.opening
            LaunchedEffect(opening) { if (opening != null) open(opening) }
            viewModel.target?.login?.let(shown::add)
            ShareSheet(viewModel, ::logIn, ::openInZulix) { if (viewModel.opening == null) finish() }
        }
    }

    private fun open(conversation: Intent) {
        try {
            startActivity(conversation)
        } catch (_: SecurityException) {
            // The other app didn't let Zulix read a file, which the message box says then.
            conversation.clipData = null
            startActivity(conversation)
        }
        finish()
    }

    /** Where a sheet of something held leads to. */
    private fun openInZulix(request: LaunchRequest) {
        startActivity(InAppRequest.intent(this, request))
        finish()
    }

    /** The share waits here meanwhile, and comes back over the app once there's a login. */
    private fun logIn() {
        startActivity(Intent(this, ZulixActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        returning?.cancel()
        returning = lifecycleScope.launch {
            viewModel.awaitLogin()
            startActivity(Intent(this@ShareActivity, ShareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onUserInteraction() {
        userInput.happened.set(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Without anything shared, it only came back to the front.
        if (!Shared.isIn(intent)) return
        setIntent(intent)
        viewModel.take(intent)
    }
}
