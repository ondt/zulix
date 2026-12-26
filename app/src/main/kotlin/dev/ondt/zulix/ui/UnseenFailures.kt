package dev.ondt.zulix.ui

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.ChangeKind
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Requests that failed after you had left their dialog or screen. [TellUnseenFailures] says so over
 * whatever shows by then, or once the app shows again. View models make their requests with [request].
 */
@Singleton
class UnseenFailures @Inject constructor() {
    class Failure(val session: ZulipSession, @param:StringRes val text: Int, val error: Throwable)

    private val waiting = Channel<Failure>(8, BufferOverflow.DROP_OLDEST)

    /** Each comes once. */
    val all = waiting.receiveAsFlow()

    /** A request in a view model's [scope]. [text] says what failed, as nothing else on the screen does by then, and takes the reason. */
    fun request(scope: CoroutineScope, session: ZulipSession, @StringRes text: Int) =
        ServerRequest(scope) { waiting.trySend(Failure(session, text, it)) }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun unseenFailures(): UnseenFailures
    }

    companion object {
        fun get(context: Context): UnseenFailures =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).unseenFailures()
    }
}

/**
 * Tells the [UnseenFailures] of [session] over any screen, and what the server refused of your changes
 * ([ZulipSession.refusals]), maybe of an earlier run of the app. Another login's are dropped.
 */
@Composable
fun TellUnseenFailures(session: ZulipSession) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(session, context, resources, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val failures = UnseenFailures.get(context).all.filter { it.session === session }
            val refusals = session.refusals.map { UnseenFailures.Failure(session, it.kind.failureText, it.error) }
            var last: Pair<String, Toast>? = null
            merge(failures, refusals).collect {
                val text = resources.getString(it.text, resources.errorMessage(it.error))
                // The same for several messages is said once.
                last?.let { (before, toast) -> if (before == text) toast.cancel() }
                last = text to Toast.makeText(context, text, Toast.LENGTH_LONG).also(Toast::show)
            }
        }
    }
}

private val ChangeKind.failureText
    get() = when (this) {
        ChangeKind.COLLAPSE -> R.string.unseen_collapse
        ChangeKind.LINK_PREVIEWS -> R.string.unseen_link_previews
        ChangeKind.STAR -> R.string.unseen_star
        ChangeKind.TOPIC_VISIBILITY -> R.string.unseen_topic_visibility
        ChangeKind.CHANNEL -> R.string.unseen_channel
        ChangeKind.USER_MUTED -> R.string.unseen_user_muted
        ChangeKind.STATUS -> R.string.unseen_status
        ChangeKind.SETTING -> R.string.unseen_setting
        ChangeKind.REACTION -> R.string.unseen_reaction
        ChangeKind.READ -> R.string.unseen_read
        ChangeKind.OTHER -> R.string.unseen_change
    }
