package dev.ondt.zulix.ui.notices

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.AccountSetting
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.LocalStillRows
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NoticeCard
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.home.HomeView
import dev.ondt.zulix.ui.home.WelcomeBack
import dev.ondt.zulix.ui.settings.isOther
import dev.ondt.zulix.ui.settings.zoneName
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.ZoneId
import javax.inject.Inject

/** What there is to say about the account. */
internal sealed interface Notice {
    /** The phone is in [phone], and the profile in another one, or none if it's empty. */
    data class Zone(val phone: String, val profile: String) : Notice

    /** Names of what the organization requires in a profile. */
    data class MissingFields(val names: List<String>) : Notice

    /** Explains something once, in whichever Zulip app comes first. The server keeps that it did, by the name of the [step]. */
    sealed class Intro(val step: String) : Notice
    data object InboxIntro : Intro("intro_inbox_view_modal")
    data object RecentIntro : Intro("intro_recent_view_modal")

    /** To the first channel you created. */
    data class ChannelIntro(val channelId: Int) : Intro("first_stream_created_banner")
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
    internal val realm = session.state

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

    /** For [view], which opens now: the most important one, if any. */
    internal fun next(view: HomeView): OpenNotice? {
        val realm = session.state.value ?: return null
        // Read elsewhere meanwhile, so there's nothing left to offer.
        if (realm.unreads.ids.isEmpty()) welcomeBack.end(account)
        // One thing at a time.
        if (welcomeBack.isExpected(account)) return null
        return (zone(realm) ?: missingFields(realm) ?: intro(realm, view))?.let(::OpenNotice)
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

    private fun intro(realm: RealmState, view: HomeView): Notice? {
        val intro = when (view) {
            HomeView.INBOX -> Notice.InboxIntro
            HomeView.RECENT -> Notice.RecentIntro
            else -> return null
        }
        return intro.takeIf { it.step in realm.onboardingSteps && it !in answered }
    }

    /** In the list of topics of the channel you've just created, if it's the first one. */
    internal var channelIntro by mutableStateOf<OpenNotice?>(null)
        private set

    fun onChannelCreated(channelId: Int) {
        val intro = Notice.ChannelIntro(channelId)
        if (intro.step in session.state.value?.onboardingSteps.orEmpty()) channelIntro = OpenNotice(intro)
    }

    /** If the server doesn't get to know, it shows once more after a restart. */
    private fun markRead(intro: Notice.Intro) {
        answered += intro
        viewModelScope.launch {
            try {
                session.api.markOnboardingStepRead(intro.step)
            } catch (_: IOException) {
            } catch (_: ZulipException) {
            }
        }
    }

    /** What's explained was read. The others come back after a while, as closing isn't refusing for good. */
    internal fun close(open: OpenNotice) {
        open.isDone = true
        when (val notice = open.notice) {
            is Notice.Zone -> closed.onClosed(account, ZONE)
            is Notice.MissingFields -> closed.onClosed(account, FIELDS)
            is Notice.Intro -> markRead(notice)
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
            // Once it's known here, the same may be asked again after another change.
            viewModelScope.launch {
                session.state.first { it != null && it.settings[setting] == value }
                answered -= open.notice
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
internal fun rememberNotice(view: HomeView): OpenNotice? {
    val notices = LocalAccountNotices.current ?: return null
    val openings = LocalPlace.current?.returns
    val last = remember(notices, view) { arrayOfNulls<OpenNotice>(1) }
    return remember(notices, view, openings, notices.viewModel.returns) {
        val next = notices.viewModel.next(view)
        // The one that's there already stays.
        (last[0]?.takeIf { !it.isDone && it.notice == next?.notice } ?: next).also { last[0] = it }
    }
}

/** What a list has at its top now, and whether its rows are to stay still ([LocalStillRows]). */
internal class ArrivingNotice(val shown: OpenNotice?, val isStill: Boolean)

/** Lets [open] into a list that's here already without its rows gliding down. */
@Composable
internal fun rememberArriving(open: OpenNotice?): ArrivingNotice {
    var settled by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open === settled) return@LaunchedEffect
        repeat(2) { withFrameNanos {} }
        settled = open
    }
    return ArrivingNotice(open?.takeUnless { it.isDone }, open !== settled)
}

/** What to say at the top of a channel's list of topics. */
@Composable
internal fun rememberNotice(channelId: Int): OpenNotice? =
    LocalAccountNotices.current?.viewModel?.channelIntro?.takeIf { (it.notice as Notice.ChannelIntro).channelId == channelId }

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

        is Notice.InboxIntro -> NoticeCard(stringResource(R.string.notice_inbox), modifier, onClose = onClose) {
            Text(stringResource(R.string.notice_inbox_about))
        }

        is Notice.RecentIntro -> NoticeCard(stringResource(R.string.notice_recent), modifier, onClose = onClose) {
            Text(stringResource(R.string.notice_recent_about))
        }

        is Notice.ChannelIntro -> NoticeCard(stringResource(R.string.notice_channel), modifier, onClose = onClose) {
            val realm by viewModel.realm.collectAsStateWithLifecycle()
            realm?.channel(notice.channelId)?.let {
                TextWithNames(AnnotatedString(stringResource(R.string.notice_channel_about, NAME)), listOf(channelInText(it)))
            }
        }
    }
}
