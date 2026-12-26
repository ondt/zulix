package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupSwitch

/** By the API's numbers, from many to nobody. */
private val VISIBILITIES = mapOf(
    1 to R.string.email_visibility_everyone,
    2 to R.string.email_visibility_members,
    5 to R.string.email_visibility_moderators,
    3 to R.string.email_visibility_admins,
    4 to R.string.email_visibility_nobody,
)

/** What others get to know about you. */
@Composable
fun PrivacyScreen(onBack: () -> Unit, viewModel: AccountSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    PrivacyContent(realm, rememberAccountEditor(viewModel), onBack)
}

@Composable
fun PrivacyContent(realm: RealmState?, editor: AccountEditor?, onBack: () -> Unit) =
    SettingsPage(stringResource(R.string.settings_privacy), onBack) {
        if (realm == null || editor == null) {
            GroupNote(stringResource(R.string.settings_connecting))
            return@SettingsPage
        }
        with(editor) {
            val direct = AccountSettings.SENDS_TYPING_IN_DIRECT
            val channels = AccountSettings.SENDS_TYPING_IN_CHANNELS
            val receipts = AccountSettings.SENDS_READ_RECEIPTS
            val email = AccountSettings.EMAIL_VISIBILITY
            GroupHeading(stringResource(R.string.privacy_others))
            Group {
                Switch(direct, stringResource(R.string.sends_typing_direct))
                Switch(channels, stringResource(R.string.sends_typing_channels))
                Switch(
                    receipts,
                    stringResource(R.string.sends_read_receipts),
                    if (realm.messageRules.hasReadReceipts) null else stringResource(R.string.sends_read_receipts_off),
                )
                val hasEmail = !realm.users[realm.selfUserId]?.deliveryEmail.isNullOrEmpty()
                Choice(email, stringResource(R.string.email_visibility), VISIBILITIES, isEnabled = hasEmail)
            }
            Errors(direct, channels, receipts, email)

            val export = AccountSettings.ALLOWS_EXPORT
            if (!has(export)) return@with
            GroupHeading(stringResource(R.string.exports))
            Group {
                if (rules.canOwnersReadAll) {
                    val always = stringResource(R.string.allows_export_always)
                    GroupSwitch(stringResource(R.string.allows_export), true, {}, summary = always, isEnabled = false)
                } else {
                    Switch(export, stringResource(R.string.allows_export))
                }
            }
            Errors(export)
        }
    }
