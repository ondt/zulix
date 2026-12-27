package dev.ondt.zulix.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.data.organizationName
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.components.EmptyState

/** In place of what a shortcut on the home screen leads to, as its account isn't logged in. */
@Composable
fun ForeignShortcutScreen(owner: ShortcutOwner, onLogIn: () -> Unit, onBack: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    BackHandler(onBack = onBack)
    val name = organizationName(owner.realmName, owner.account.realmUrl)
    EmptyState(
        R.drawable.ic_symbol_logout,
        stringResource(R.string.shortcut_logged_out, name ?: owner.serverAddress),
        Modifier.safeDrawingPadding(),
        text = owner.serverAddress.takeIf { name != null },
        action = stringResource(R.string.login_submit),
        onAction = onLogIn,
    )
}
