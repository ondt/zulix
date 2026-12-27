package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.canResolveTopics
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.namedTopic
import dev.ondt.zulix.ui.compose.BoxNotice
import dev.ondt.zulix.ui.compose.GuestsSeen
import dev.ondt.zulix.ui.compose.MessageText
import dev.ondt.zulix.ui.compose.Notice
import dev.ondt.zulix.ui.compose.Obstacle
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.offer
import dev.ondt.zulix.ui.compose.text
import dev.ondt.zulix.ui.compose.withBold
import dev.ondt.zulix.ui.home.rememberListFormatter

/** What there is to say about where a new message goes (compose_validate.ts and compose_banner.ts). */
@Composable
internal fun writingNotices(
    writing: FeedWriting,
    realm: RealmState,
    obstacle: Obstacle?,
    /** Whether messages of other conversations show, which are faded while you write. */
    hasOthers: Boolean,
    /** Whether the feed may leave out messages of the conversation. */
    isPartial: Boolean,
    onGo: (() -> Unit)?,
): List<Notice> {
    val to = writing.to
    val topic = to as? Conversation.Topic
    val channel = topic?.let { realm.channel(it.channelId) }
    val text = writing.text
    val isWritten = text.field.text.isNotBlank()
    val notices = ArrayList<Notice>(0)
    fun isOpen(key: Any) = key !in text.closed

    when (obstacle) {
        Obstacle.NOT_SUBSCRIBED -> if (channel != null) {
            val key = "subscribe ${channel.id}"
            val reason = AnnotatedString(stringResource(obstacle.text))
            notices += if (realm.canRead(channel)) {
                val checks = writing.box.checks
                checks.offer(
                    text,
                    key,
                    Notice.Kind.ERROR,
                    R.drawable.ic_symbol_notifications_off,
                    reason,
                    R.string.subscribe,
                    R.string.unseen_subscribe,
                    onClose = null,
                ) { checks.subscribe(channel) }
            } else {
                Notice(key, Notice.Kind.ERROR, R.drawable.ic_symbol_notifications_off, reason)
            }
        }

        Obstacle.TOPIC_REQUIRED, Obstacle.MAY_NOT_START_TOPIC -> if (isOpen(obstacle)) {
            notices += Notice(
                obstacle,
                Notice.Kind.ERROR,
                R.drawable.ic_symbol_topic,
                AnnotatedString(stringResource(obstacle.text)),
                listOf(stringResource(R.string.notice_choose) to { writing.chooseRecipient() }),
                onClose = { text.closed += obstacle },
            )
        }

        // It's about the text.
        Obstacle.MAY_NOT_MENTION_EVERYONE, null -> Unit
    }

    if (isWritten && topic?.isResolved == true && isOpen(topic)) {
        val close = { text.closed += topic }
        val resolved = AnnotatedString(stringResource(R.string.topic_is_resolved))
        val icon = R.drawable.ic_symbol_check
        notices += if (channel != null && realm.canResolveTopics(channel)) {
            val label = R.string.notice_unresolve
            writing.box.checks.offer(text, topic, Notice.Kind.WARNING, icon, resolved, label, R.string.unseen_unresolve, close) {
                writing.unresolve(topic)
            }
        } else {
            Notice(topic, Notice.Kind.WARNING, icon, resolved, onClose = close)
        }
    }

    val guests = guestsIn(to, realm)
    if (isWritten && guests != null && isOpen(guests)) {
        val names = guests.ids.mapNotNull { realm.users[it]?.name }.toTypedArray()
        val people = rememberListFormatter().format(names.toList())
        notices += Notice(
            guests,
            Notice.Kind.WARNING,
            R.drawable.ic_symbol_person,
            pluralStringResource(R.plurals.guests_here, names.size, people).withBold(*names),
            onClose = { text.closed += guests },
        )
    }

    if (isPartial && onGo != null && isOpen("partial $to")) {
        notices += Notice(
            "partial",
            Notice.Kind.WARNING,
            R.drawable.ic_symbol_manage_search,
            AnnotatedString(stringResource(R.string.partial_view)),
            listOf(stringResource(R.string.compose_go) to onGo),
            onClose = { text.closed += "partial $to" },
        )
    }

    when (val notice = text.notice) {
        is BoxNotice.Moved -> if (notice.to == to) {
            val target = namedTopic(notice.to, realm)
            notices += Notice(
                "moved",
                Notice.Kind.NEWS,
                R.drawable.ic_symbol_drive_file_move,
                AnnotatedString(
                    stringResource(R.string.topic_moved, if (target == null) composeTarget(notice.to, realm) else CHANNEL_SYMBOL),
                ),
                onClose = { text.notice = null },
                channels = listOfNotNull(target),
            )
        }

        is BoxNotice.SentToMuted -> if (notice.topic == to) {
            notices += writing.box.checks.offer(
                text,
                "muted" to notice.topic,
                Notice.Kind.WARNING,
                R.drawable.ic_symbol_notifications_off,
                AnnotatedString(stringResource(R.string.sent_to_muted)),
                R.string.topic_unmute,
                R.string.unseen_topic_visibility,
                onClose = { text.notice = null },
            ) {
                writing.unmute(notice.topic)
                text.notice = null
            }
        }

        else -> Unit
    }

    val step = writing.fadingStep
    if (hasOthers && writing.showsRecipient && step in realm.onboardingSteps) {
        notices += Notice(
            "fading",
            Notice.Kind.NEWS,
            R.drawable.ic_symbol_info,
            AnnotatedString(stringResource(R.string.fading_explained)),
            listOf(stringResource(R.string.got_it) to { writing.markRead(step) }),
        )
    }
    return notices
}

/** Says where [text] is while an edit has the box, or null if that isn't new. */
@Composable
internal fun behindEditNotice(text: MessageText): Notice? {
    if (text.notice != BoxNotice.BehindEdit) return null
    return Notice(
        BoxNotice.BehindEdit,
        Notice.Kind.NEWS,
        R.drawable.ic_symbol_info,
        AnnotatedString(stringResource(R.string.behind_edit)),
        onClose = { text.notice = null },
    )
}

/** The guests that a direct message would go to, if the organization wants that said (compose_validate.ts warn_if_guest_in_dm_recipient). */
internal fun guestsIn(to: Conversation?, realm: RealmState): GuestsSeen? {
    if (to !is Conversation.Direct || !realm.guestWarning) return null
    return to.otherUserIds.filterTo(HashSet()) { realm.users[it]?.isGuest == true }.takeIf { it.isNotEmpty() }?.let(::GuestsSeen)
}
