package dev.ondt.zulix

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dev.ondt.zulix.data.Organizations
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.openOutside
import dev.ondt.zulix.ui.ownerOfLink
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Links to organizations that were tapped in other apps come here, once Zulix may open them (Android's "Open by default"
 * page). It shows nothing itself: [ZulixActivity] opens those that Zulix has a screen for, and the browser all others.
 */
@AndroidEntryPoint
class LinkActivity : ComponentActivity() {
    @Inject lateinit var organizations: Organizations

    @Inject lateinit var notifications: MessageNotifications

    override fun onCreate(savedInstanceState: Bundle?) {
        StartTimes.runsWithoutScreen()
        super.onCreate(savedInstanceState)
        val uri = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW && (it.scheme == "https" || it.scheme == "http") }
            ?: return finish()
        lifecycleScope.launch {
            val link = uri.toString()
            val owner = organizations.list.filterNotNull().first().ownerOfLink(link)
            if (owner != null) startActivity(notifications.linkIntent(ShortcutOwner(owner), link)) else openOutside(uri)
            finish()
        }
    }
}
