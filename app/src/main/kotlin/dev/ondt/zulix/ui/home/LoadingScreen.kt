package dev.ondt.zulix.ui.home

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.ZulixActivity
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.FadeVisibility
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.seconds

/** Ends the loading screen over what's in it. */
private val LocalLoadingEnd = staticCompositionLocalOf<() -> Unit> { {} }

/** Put this next to the first thing worth looking at. Once that's on screen, a loading screen over it goes, and [StartTimes] notes it. */
@Composable
fun StartContentShown() {
    val endLoading = LocalLoadingEnd.current
    LaunchedEffect(Unit) {
        withFrameNanos {} // the frame after the one it's first in
        StartTimes.contentShown()
        endLoading()
    }
}

/**
 * Put this in place of a list that's only being worked out from what's saved. The splash screen stays for that moment,
 * rather than give way to a frame without the list.
 */
@Composable
fun KeepSplashScreen() {
    val activity = LocalActivity.current as? ZulixActivity ?: return
    DisposableEffect(activity) {
        activity.listsComing++
        onDispose { activity.listsComing-- }
    }
}

/**
 * [content], under [LoadingScreen] if there's nothing to show yet, neither saved nor from the server.
 *
 * The loading screen fades away only once [content] has drawn the first thing worth looking at ([StartContentShown]).
 * The state comes a moment before that, or longer where the first tab waits for messages, and [content] is composed
 * from then on, so it's all there when it's uncovered. If the messages don't come, nothing is under way any more, and
 * [content] shows after [PATIENCE] without them: the rest of the app works.
 */
@Composable
internal fun WithLoadingScreen(
    viewModel: HomeViewModel,
    serverAddress: String,
    onNavigate: (Screen) -> Unit,
    content: @Composable () -> Unit,
) {
    var isLoading by remember { mutableStateOf(viewModel.hasNothingToShow) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val hasState = state != null
    val startup = LocalStartup.current
    if (isLoading && hasState) {
        LaunchedEffect(startup) {
            startup?.running?.collectLatest { tasks ->
                if (tasks.isNotEmpty()) return@collectLatest
                delay(PATIENCE)
                isLoading = false
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (hasState || !isLoading) {
            CompositionLocalProvider(LocalLoadingEnd provides { isLoading = false }) {
                // TalkBack finds nothing under the loading screen.
                Box(if (isLoading) Modifier.clearAndSetSemantics {} else Modifier) { content() }
            }
        }
        FadeVisibility(isLoading) {
            val error by viewModel.loadingError.collectAsStateWithLifecycle()
            val offersSettings by viewModel.offersSettings.collectAsStateWithLifecycle()
            LoadingScreen(serverAddress, error, offersSettings, onOpenSettings = { onNavigate(Screen.Settings) })
        }
    }
}

/**
 * Only the loading indicator, in the center of the screen, and under it what it waits for or the [error]. If it takes
 * long or fails, also a way to Settings at the bottom, to log out or to end a simulated network. With another
 * organization logged in, it's the way to that instead, whose Settings have the network too.
 *
 * The indicator and the line under it stay where they are as these change. Where the text is too tall for the room above
 * the button, it scrolls.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadingScreen(serverAddress: String, error: Throwable?, offersSettings: Boolean, onOpenSettings: () -> Unit) =
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // As much room above the indicator as below, so that it never moves, whatever comes under it.
            Spacer(Modifier.weight(1f))
            // TalkBack says "Loading" for it and the lines, which it doesn't read; the error it does.
            LoadingIndicator(Modifier.loadingSemantics())
            Column(
                Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Looks like a line of the steps, whose place it takes. Above them, as their number changes with every try.
                    if (error != null) {
                        Text(
                            errorMessage(error),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                    }
                    StartupTasks(fallback = if (error == null) stringResource(R.string.connecting, serverAddress) else null)
                }
                FadeVisibility(offersSettings) {
                    val organizations = LocalOrganizations.current
                    val other = organizations?.list?.previous
                    if (other == null) {
                        TextAction(stringResource(R.string.settings), onOpenSettings, Modifier.padding(bottom = 16.dp))
                    } else {
                        TextAction(
                            stringResource(R.string.organization_back_to, organizations.list.nameOf(other)),
                            { organizations.open(other.key) },
                            Modifier.padding(bottom = 16.dp),
                        )
                    }
                }
            }
        }
    }

/** How long the app waits for the first tab's messages while nothing is fetching them. */
private val PATIENCE = 1.seconds
