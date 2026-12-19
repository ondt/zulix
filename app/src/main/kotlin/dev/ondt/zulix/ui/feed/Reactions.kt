package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.reactionPills
import dev.ondt.zulix.core.session.reactorsByEmoji
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.theme.ZulixTheme

/** One emoji under a message. */
data class ReactionChip(
    val emoji: Emoji,
    /** Pictures to try, best first. */
    val imageUrls: List<String>,
    /** With the "text" emoji set, the chip shows :name: instead, as the web app does. */
    val showsName: Boolean,
    val count: Int,
    val isYours: Boolean,
    /** Who reacted, in the order they did with you in your place, or null to show the count instead. */
    val names: List<Reactor>?,
)

/*
 * The pill is the web app's, scaled to our message text. The web app sizes it for 14px message text and
 * ours is 16sp (bodyLarge), so every size below is the web app's times 16/14, about 1.14, rounded to half
 * a dp. The pill is drawn smaller than 48dp, but Compose still takes a touch within 48dp of it as a tap
 * on it, picking the nearest pill.
 */

/** 17px in the web app. */
private val ReactionEmojiSize = 19.5.dp

/** 24px: the emoji, its 1px margins and the pill's 2.5px padding above and below. */
private val ReactionPillHeight = 27.5.dp

/** 44px. */
private val ReactionPillMinWidth = 50.5.dp

/** The pill's padding: 4px before the emoji, 5px after the count and 2.5px above and below. */
private val ReactionPadding = PaddingValues(start = 4.5.dp, end = 5.5.dp, top = 3.dp, bottom = 3.dp)

/** 3px either side of the emoji, the :name: and the count, and 1px above and below the emoji. */
private val ReactionItemMargin = 3.5.dp
private val ReactionEmojiMarginVertical = 1.dp

/** 12.6px count on a 13px line. */
private val ReactionCountSize = 14.5.sp
private val ReactionCountLine = 15.sp

/** 0.8em of the 14px text: 11.2px. */
private val ReactionNameSize = 13.sp

/** 4px between pills, across and down. */
private val ReactionGap = 4.5.dp

/** The web app's pills, naming people while the message has few reactions (see [reactionPills]). */
fun Message.reactionChips(realm: RealmState): List<ReactionChip> = realm.reactionPills(reactions).map { pill ->
    ReactionChip(pill.emoji, realm.emojiUrls(pill.emoji), realm.showsEmojiAsText, pill.count, pill.isYours, pill.names)
}

/**
 * Names someone who reacted as the web app does (people.get_display_full_name): "You", "Muted
 * user", and "(guest)" after a guest's name where the organization marks guests.
 */
@Composable
fun reactorNamer(): (Reactor) -> String {
    val resources = LocalContext.current.resources
    return remember(resources) {
        { reactor ->
            val name = when {
                reactor.isYou -> resources.getString(R.string.you)
                reactor.isMuted -> resources.getString(R.string.recent_muted_user)
                else -> reactor.name ?: resources.getString(R.string.widget_unknown_user)
            }
            if (reactor.isGuest && !reactor.isYou) resources.getString(R.string.mention_guest, name) else name
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionRow(chips: List<ReactionChip>, onToggle: (Emoji) -> Unit, onShowReactors: () -> Unit) = FlowRow(
    // As in the web app, the content's last margin s above them, and s below (reactions.css), which
    // is the message's bottom padding here.
    Modifier.padding(top = InterelementSpace),
    horizontalArrangement = Arrangement.spacedBy(ReactionGap),
    verticalArrangement = Arrangement.spacedBy(ReactionGap),
) {
    chips.forEach { chip -> ReactionChip(chip, { onToggle(chip.emoji) }, onShowReactors) }
}

@Composable
private fun ReactionChip(chip: ReactionChip, onToggle: () -> Unit, onShowReactors: () -> Unit) {
    val colors = ZulixTheme.colors
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(50)
    val nameOf = reactorNamer()
    // The web app's vote text: the names joined with ", " (comma_separated_usernames), or the count.
    val label = chip.names?.joinToString(", ") { nameOf(it) } ?: "${chip.count}"
    val description = pluralStringResource(R.plurals.reaction_count, chip.count, chip.emoji.name, chip.count)
    val yours = stringResource(R.string.reaction_yours)
    Row(
        Modifier
            .clip(shape)
            .background(if (chip.isYours) colors.reactionBackgroundYours else colors.reactionBackground)
            .border(if (chip.isYours) 1.5.dp else 1.dp, if (chip.isYours) colors.reactionBorderYours else colors.reactionBorder, shape)
            .combinedClickable(
                onClickLabel = stringResource(if (chip.isYours) R.string.reaction_remove else R.string.reaction_add),
                onClick = onToggle,
                onLongClickLabel = stringResource(R.string.reactions_who),
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onShowReactors()
                },
            )
            .sizeIn(minWidth = ReactionPillMinWidth, minHeight = ReactionPillHeight)
            .padding(ReactionPadding)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (chip.isYours) stateDescription = yours
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = MaterialTheme.typography.bodySmall
        if (chip.showsName) {
            Text(
                ":${chip.emoji.name}:",
                Modifier.padding(horizontal = ReactionItemMargin).widthIn(max = 160.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = text.copy(fontSize = ReactionNameSize),
                color = colors.reactionText,
            )
        } else {
            EmojiView(
                chip.emoji,
                chip.imageUrls,
                ReactionEmojiSize,
                Modifier.padding(horizontal = ReactionItemMargin, vertical = ReactionEmojiMarginVertical),
            )
        }
        // Names as wide as the screen allows: a pill that doesn't fit beside others goes to the next
        // line, and only one wider than a whole line is cut short.
        Text(
            label,
            Modifier.padding(horizontal = ReactionItemMargin).clearAndSetSemantics {},
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = text.copy(fontSize = ReactionCountSize, lineHeight = ReactionCountLine),
            color = colors.reactionText,
            fontWeight = if (chip.isYours) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/**
 * Draws an emoji: the server's picture in your emoji set, or the phone's version of a standard emoji
 * if there is none, or the name of a custom emoji that no longer exists. Says nothing to screen readers.
 */
@Composable
fun EmojiView(emoji: Emoji, realm: RealmState, size: Dp, modifier: Modifier = Modifier) =
    EmojiView(emoji, realm.emojiUrls(emoji), size, modifier)

@Composable
fun EmojiView(emoji: Emoji, imageUrls: List<String>, size: Dp, modifier: Modifier = Modifier) {
    val text = emoji.text
    if (imageUrls.isEmpty() && text == null) {
        Text(":${emoji.name}:", modifier.clearAndSetSemantics {}, maxLines = 1, style = MaterialTheme.typography.bodySmall)
    } else {
        // A custom emoji drawn above 64 px uses the copy made from its upload, once it's been fetched.
        EmojiImage(
            imageUrls.map { absoluteUrl(it) },
            modifier.size(size).clearAndSetSemantics {},
            fallback = text,
            isCustom = emoji.type == Emoji.CUSTOM,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReactorsSheet(message: Message, realm: RealmState, onDismiss: () -> Unit) {
    val nameOf = reactorNamer()
    AppBottomSheet(onDismiss) {
        LazyColumn(Modifier.fillMaxWidth()) {
            // The web app's tooltip order: the pills in order, and in each you first, then the others as they reacted.
            realm.reactorsByEmoji(message.reactions).forEach { (emoji, reactors) ->
                item(key = "${emoji.type}${emoji.code}") {
                    Row(
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!realm.showsEmojiAsText) EmojiView(emoji, realm, 24.dp)
                        Text(":${emoji.name}:", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                        Text("${reactors.size}", style = MaterialTheme.typography.bodySmall, color = ZulixTheme.colors.textMuted)
                    }
                }
                items(reactors, key = { "${emoji.type}${emoji.code} ${it.userId}" }) { reactor ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Someone you muted has no picture, as in the recent conversations.
                        if (reactor.isMuted) {
                            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                AppIcon(R.drawable.ic_user, size = 20.dp, tint = ZulixTheme.colors.text.copy(alpha = 0.7f))
                            }
                        } else {
                            Avatar(realm.users[reactor.userId]?.avatarUrl?.let { absoluteUrl(it) }, 32.dp)
                        }
                        Text(
                            nameOf(reactor),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
