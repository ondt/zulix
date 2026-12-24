package dev.ondt.zulix.ui.login

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.components.EmptyState

/**
 * In place of what a shortcut on the home screen leads to, as its account isn't logged in: nobody is, or, with
 * [isOtherLoggedIn], another account. Back leaves the app.
 */
@Composable
fun ForeignShortcutScreen(owner: ShortcutOwner, isOtherLoggedIn: Boolean, onContinue: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    val activity = LocalActivity.current
    BackHandler { activity?.finish() }
    val name = owner.realmName.takeIf { it.isVisible() }
    val organization = name ?: owner.serverAddress
    if (isOtherLoggedIn) {
        EmptyState(
            R.drawable.ic_symbol_logout,
            stringResource(R.string.shortcut_other_account),
            Modifier.safeDrawingPadding(),
            text = stringResource(R.string.shortcut_other_account_text, organization),
            action = stringResource(R.string.shortcut_open_app),
            onAction = onContinue,
        )
    } else {
        EmptyState(
            R.drawable.ic_symbol_logout,
            stringResource(R.string.shortcut_logged_out, organization),
            Modifier.safeDrawingPadding(),
            text = owner.serverAddress.takeIf { name != null },
            action = stringResource(R.string.login_submit),
            onAction = onContinue,
        )
    }
}
