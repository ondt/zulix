package dev.ondt.zulix.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.browser.customtabs.CustomTabsClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.ondt.zulix.R
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupRow

// Links between Zulix and other apps. Android gives an app only links to hosts named in its manifest, and none can be added
// later. So it's Zulip's own hosting (LinkActivity in the manifest), and not servers of one's own. Without a file on the server
// that names the app, which only its administrators can add, people have to allow each of the hosts in Android's settings.

/** Which login [link] leads into, if Zulix opens it there: [preferred] if several do, or else the one used last. */
fun OrganizationList.ownerOfLink(link: String, preferred: AccountKey? = open): Account? {
    val all = all.filter { !it.hasEnded && isZulipLink(link, it.realmUrl) }
    return all.find { it.key == preferred } ?: all.maxByOrNull { it.openedAt }
}

/** The browser, for links that Android could give back to Zulix. Null if there is none that can be named. */
private fun Context.browserPackage(): String? = CustomTabsClient.getPackageName(this, emptyList())?.takeIf { it != packageName }

/** Whether Android might give [uri] to Zulix itself. */
private fun Context.takes(uri: Uri): Boolean {
    val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    return packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName == packageName }
}

/** Keeps [uri] out of Zulix, where it came from. Other links go to whichever app is made for them. */
internal fun Intent.awayFromZulix(context: Context, uri: Uri): Intent = apply {
    if (!context.takes(uri)) return@apply
    val browser = context.browserPackage()
    // Without its name, whichever app is the browser.
    if (browser != null) `package` = browser else selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
}

/** Opens the [uri] in the browser itself. */
fun Context.openOutside(uri: Uri) {
    val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(view.awayFromZulix(this, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.open_failed, Toast.LENGTH_LONG).show()
    }
}

/** Leads to where Android lets other apps' links to [accounts] open in Zulix. Only for those that it can give to Zulix. */
@Composable
internal fun OutsideLinksRow(accounts: List<Account>) {
    // Before Android 12 it asks at each link which app to use.
    if (Build.VERSION.SDK_INT < 31) return
    val context = LocalContext.current
    var opensHere by remember(accounts) { mutableStateOf(context.opensLinksTo(accounts)) }
    LifecycleResumeEffect(accounts) {
        opensHere = context.opensLinksTo(accounts)
        onPauseOrDispose {}
    }
    val isOn = opensHere ?: return
    GroupRow(
        stringResource(R.string.outside_links),
        icon = R.drawable.ic_symbol_link,
        summary = stringResource(if (isOn) R.string.outside_links_zulix else R.string.outside_links_browser),
        onClick = { context.openLinkSettings() },
        end = { AppIcon(R.drawable.ic_symbol_open_in_new) },
    )
}

/** Whether links to all of [accounts] open in Zulix, of those that can. Null if none can. */
@RequiresApi(31)
private fun Context.opensLinksTo(accounts: List<Account>): Boolean? {
    val state = try {
        getSystemService(DomainVerificationManager::class.java).getDomainVerificationUserState(packageName)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } ?: return null
    val hosts = accounts.mapNotNull { account ->
        val uri = account.realmUrl.toUri()
        val host = uri.host?.takeIf { uri.scheme == "https" && uri.port == -1 } ?: return@mapNotNull null
        state.hostToStateMap.entries.find { (name, _) -> name == host || (name.startsWith("*.") && host.endsWith(name.drop(1))) }
    }
    if (hosts.isEmpty()) return null
    return state.isLinkHandlingAllowed && hosts.all { it.value != DomainVerificationUserState.DOMAIN_STATE_NONE }
}

@RequiresApi(31)
private fun Context.openLinkSettings() {
    val app = Uri.fromParts("package", packageName, null)
    try {
        startActivity(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, app))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
    }
}
