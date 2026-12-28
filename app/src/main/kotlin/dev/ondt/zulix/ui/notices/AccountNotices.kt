package dev.ondt.zulix.ui.notices

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSetting
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NoticeCard
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.home.WelcomeBack
import dev.ondt.zulix.ui.settings.isOther
import dev.ondt.zulix.ui.settings.zoneName
import java.time.ZoneId
import javax.inject.Inject

/** What there is to say about the account. */
internal sealed interface Notice {
    /** The phone is in [phone], and the profile in another one, or none if it's empty. */
    data class Zone(val phone: String, val profile: String) : Notice

    /** Names of what the organization requires in a profile. */
    data class MissingFields(val names: List<String>) : Notice
}

/** A [notice] in a list that has opened. It stays as it is until it's answered or closed, whatever changes meanwhile. */
internal class OpenNotice(val notice: Notice) {
    var isDone by mutableStateOf(false)
}

/** What lists say of the account itself, now and then. */
@HiltViewModel
class AccountNoticesViewModel @Inject constructor(
    shown: ShownLogin,
    private val closed: ClosedNotices,
    private val welcomeBack: WelcomeBack,
    private val failures: UnseenFailures,
) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    private val account = login.account.key

    /** What was answered, as the server may not know yet when the next list opens. */
    private val answered = HashSet<Notice>()

    /** How many times Zulix came on screen. */
    internal var returns by mutableIntStateOf(0)
        private set

    private val onReturn = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            returns++
        }
    }

    init {
        ProcessLifecycleOwner.get().lifecycle.addObserver(onReturn)
    }

    override fun onCleared() = ProcessLifecycleOwner.get().lifecycle.removeObserver(onReturn)

    /** For a list that opens now: the most important one, if any. */
    internal fun next(): OpenNotice? {
        val realm = session.state.value ?: return null
        // One thing at a time.
        if (welcomeBack.isExpected(account)) return null
        return (zone(realm) ?: missingFields(realm))?.let(::OpenNotice)
    }

    private fun zone(realm: RealmState): Notice? {
        val zone = realm.settings[AccountSettings.TIME_ZONE]
        val phone = ZoneId.systemDefault().id
        if (zone == null || realm.settings[AccountSettings.OFFERS_TIME_ZONE] != true || !isOther(phone, zone)) return null
        return Notice.Zone(phone, zone).takeUnless { it in answered || closed.isClosed(account, ZONE) }
    }

    private fun missingFields(realm: RealmState): Notice? {
        val fields = realm.missingFields().ifEmpty { return null }
        return if (closed.isClosed(account, FIELDS)) null else Notice.MissingFields(fields.map { it.name })
    }

    /** Closing isn't refusing for good. */
    internal fun close(open: OpenNotice) {
        open.isDone = true
        when (open.notice) {
            is Notice.Zone -> closed.onClosed(account, ZONE)
            is Notice.MissingFields -> closed.onClosed(account, FIELDS)
        }
    }

    internal fun <T : Any> answer(open: OpenNotice, setting: AccountSetting<T>, value: T) {
        open.isDone = true
        answered += open.notice
        failures.request(viewModelScope, session, R.string.unseen_setting).also { it.close() }.start {
            var isSet = false
            try {
                session.change(setting, value)
                isSet = true
            } finally {
                if (!isSet) answered -= open.notice
            }
        }
    }

    private companion object {
        const val ZONE = "zone"
        const val FIELDS = "fields"
    }
}

/** Those of the account on screen, with a way to other screens. Null in previews and bubbles. */
class AccountNotices(internal val viewModel: AccountNoticesViewModel, internal val onNavigate: (Screen) -> Unit)

val LocalAccountNotices = staticCompositionLocalOf<AccountNotices?> { null }

/** What a profile has to have and yours doesn't, without what only administrators can fill in. */
internal fun RealmState.missingFields(): List<ProfileField> {
    val self = users[selfUserId] ?: return emptyList()
    return profileFields.filter { it.isRequired && (it.isEditable || self.isAdministrator) && self.profile[it.id]?.value.isNullOrEmpty() }
}

/**
 * What to say at the top of a list, if anything. It's only looked for as the list opens and as Zulix comes back on screen, so that
 * nothing comes above rows you're looking at.
 */
@Composable
internal fun rememberNotice(): OpenNotice? {
    val notices = LocalAccountNotices.current ?: return null
    val openings = LocalPlace.current?.returns
    return remember(notices, openings, notices.viewModel.returns) { notices.viewModel.next() }
}

/** The first item of a list, above anything else in it. */
internal fun LazyListScope.noticeItem(open: OpenNotice?, modifier: Modifier = Modifier) {
    if (open != null) item(key = "notice", contentType = "notice") { OpenNoticeCard(open, animatedRow().then(modifier)) }
}

/** The same above what isn't a lazy list. */
@Composable
internal fun ColumnScope.NoticePart(open: OpenNotice?, modifier: Modifier = Modifier) {
    if (open != null) key(open) { PartVisibility(!open.isDone) { OpenNoticeCard(open, modifier) } }
}

@Composable
private fun OpenNoticeCard(open: OpenNotice, modifier: Modifier) {
    val notices = LocalAccountNotices.current ?: return
    val viewModel = notices.viewModel
    val onClose = { viewModel.close(open) }
    when (val notice = open.notice) {
        is Notice.Zone -> NoticeCard(
            stringResource(if (notice.profile.isEmpty()) R.string.notice_zone_unset else R.string.profile_time_zone_differs),
            modifier,
            onClose = onClose,
            buttons = {
                TextAction(stringResource(R.string.question_off), { viewModel.answer(open, AccountSettings.OFFERS_TIME_ZONE, false) })
                MainButton(
                    stringResource(R.string.profile_time_zone_update),
                    { viewModel.answer(open, AccountSettings.TIME_ZONE, notice.phone) },
                )
            },
        ) {
            Text(
                if (notice.profile.isEmpty()) {
                    stringResource(R.string.profile_time_zone_unset_text, zoneName(notice.phone))
                } else {
                    stringResource(R.string.profile_time_zone_differs_text, zoneName(notice.phone), zoneName(notice.profile))
                },
            )
        }

        is Notice.MissingFields -> NoticeCard(
            stringResource(R.string.notice_fields),
            modifier,
            onClose = onClose,
            buttons = {
                MainButton(stringResource(R.string.notice_fields_edit), { notices.onNavigate(Screen.EditProfile(showsMissing = true)) })
            },
        ) { Text(stringResource(R.string.notice_fields_about, notice.names.joinToString())) }
    }
}
