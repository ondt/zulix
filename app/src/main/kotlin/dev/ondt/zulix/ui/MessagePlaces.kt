package dev.ondt.zulix.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.StoreException
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.ui.components.CenteredLoadingIndicator
import dev.ondt.zulix.ui.components.FloatingElevation
import dev.ondt.zulix.ui.home.loadingSemantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The conversation that a message is in by now, or null if nobody can tell. A saved message says so at once, as events move
 * it along. In a channel you aren't in, no event does, and an old one may have been moved unseen, so there the server goes first.
 */
internal suspend fun ZulipSession.placeNow(messageId: Long, selfUserId: Int): Conversation? {
    suspend fun saved(message: suspend () -> StoredMessage?) = try {
        message()?.conversation
    } catch (_: StoreException) {
        null
    }
    saved { savedMessage(messageId) }?.let { return it }
    val asked = try {
        withTimeoutOrNull(5.seconds) { api.message(messageId).toMessage(selfUserId).conversation }
    } catch (_: IOException) {
        null
    } catch (_: ZulipException) {
        // It's gone, or you may not see it.
        null
    }
    return asked ?: saved { store.message(messageId) }
}

/** Over the screen, while a link that was tapped [isLooking] for its message. Most are found before it would show. */
@Composable
internal fun LinkLoading(isLooking: () -> Boolean) {
    val looks = isLooking()
    var isLate by remember { mutableStateOf(false) }
    LaunchedEffect(looks) {
        if (looks) delay(300.milliseconds)
        isLate = looks
    }
    val motion = MaterialTheme.motionScheme
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        AnimatedVisibility(isLate, enter = fadeIn(motion.fastEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = FloatingElevation,
            ) { CenteredLoadingIndicator(Modifier.loadingSemantics()) }
        }
    }
}
