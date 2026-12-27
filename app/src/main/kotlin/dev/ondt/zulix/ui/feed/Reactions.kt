package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.reactionPills
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.theme.MessageTypography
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
 * ours looks as big as 16sp there, so every size below is the web app's times 16/14, about
 * 1.14, rounded to half a dp. The pill is drawn smaller than 48dp, but Compose still takes a touch within
 * 48dp of it as a tap on it, picking the nearest pill.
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

/** 4px between pills, across and down. */
internal val ReactionGap = 4.5.dp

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

/** Without [onToggle], as in an archived channel, they only show, and who reacted. It has no height without [chips]. */
@Composable
fun ReactionRow(chips: List<ReactionChip>, onToggle: ((Emoji) -> Unit)?, onShowReactors: (Emoji) -> Unit) {
    val motion = rememberReactionMotion(chips)
    if (motion.shown.isEmpty()) return
    val above = InterelementSpace
    Layout(
        content = {
            motion.shown.forEach { chip ->
                key(chip.emoji) { ReactionChip(chip, motion, onToggle?.let { { it(chip.emoji) } }, { onShowReactors(chip.emoji) }) }
            }
        },
        modifier = with(motion) { Modifier.cutToHeight() },
        measurePolicy = remember(motion, above) { motion.measurePolicy(above) },
    )
}

@Composable
private fun ReactionChip(chip: ReactionChip, motion: ReactionMotion, onToggle: (() -> Unit)?, onShowReactors: () -> Unit) {
    val colors = ZulixTheme.colors
    val presses = remember { MutableInteractionSource() }
    val description = pluralStringResource(R.plurals.reaction_count, chip.count, chip.emoji.name, chip.count)
    val yours = stringResource(R.string.reaction_yours)
    Row(
        with(motion) { Modifier.pill(chip.emoji, colors) }
            .tapArea(onToggle, presses)
            .combinedClickable(
                interactionSource = presses,
                onClickLabel = onToggle?.let { stringResource(if (chip.isYours) R.string.reaction_remove else R.string.reaction_add) },
                onClick = onToggle ?: {},
                onLongClickLabel = stringResource(R.string.reactions_who),
                onLongClick = onShowReactors,
            )
            .sizeIn(minWidth = ReactionPillMinWidth, minHeight = ReactionPillHeight)
            .padding(ReactionPadding)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (chip.isYours) stateDescription = yours
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chip.showsName) {
            Text(
                ":${chip.emoji.name}:",
                Modifier.padding(horizontal = ReactionItemMargin).widthIn(max = 160.dp),
                style = ZulixTheme.messageFont.small,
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
        val change = motion.change
        val before = change?.before(chip.emoji)?.takeIf { it.names != chip.names || it.count != chip.count || it.isYours != chip.isYours }
        Box(Modifier.padding(horizontal = ReactionItemMargin).clearAndSetSemantics {}) {
            if (change == null || before == null) {
                ReactionLabel(chip)
            } else {
                // What both begin with, such as the names before one that's added, stays as it is.
                val text = reactionText(chip)
                val textBefore = reactionText(before)
                val isSameWeight = chip.isYours == before.isYours
                val staysNew = isSameWeight && textBefore.startsWith(text)
                val staysOld = isSameWeight && text.startsWith(textBefore)
                ReactionLabel(chip, Modifier.fades { if (staysNew) 1f else change.textPart() })
                // It takes no room.
                val old = Modifier.layout { label, constraints ->
                    val placed = label.measure(constraints)
                    layout(0, 0) { placed.placeRelative(0, 0) }
                }
                ReactionLabel(before, old.fades { if (staysOld) 1f else 1 - change.textPart() })
            }
        }
    }
}

private fun Modifier.fades(part: () -> Float) = graphicsLayer {
    alpha = part()
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/**
 * The web app's vote text: the names joined with ", " (comma_separated_usernames), or the count. Names are as wide as the
 * screen allows: a pill that doesn't fit beside others goes to the next line, and the names in one wider than a whole line wrap.
 */
@Composable
private fun ReactionLabel(chip: ReactionChip, modifier: Modifier = Modifier) {
    val colors = ZulixTheme.colors
    Text(
        reactionText(chip),
        modifier,
        style = ZulixTheme.messageFont.reactionCount,
        color = colors.reactionText,
        fontWeight = when {
            !chip.isYours -> FontWeight.Normal

            // The web app's --font-weight-message-reaction. Roboto's nearest is SemiBold.
            colors.isDark -> FontWeight(550)

            else -> FontWeight.SemiBold
        },
    )
}

@Composable
private fun reactionText(chip: ReactionChip): String {
    val nameOf = reactorNamer()
    return chip.names?.joinToString(", ") { nameOf(it) } ?: "${chip.count}"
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
        val style = MessageTypography.bodySmall.copy(fontFamily = LocalTextStyle.current.fontFamily)
        Text(":${emoji.name}:", modifier.clearAndSetSemantics {}, maxLines = 1, style = style)
    } else {
        // A custom emoji drawn above 64 px uses the copy made from its upload, once it's been fetched.
        EmojiImage(
            imageUrls.map { absoluteUrl(it) },
            size,
            modifier.size(size).clearAndSetSemantics {},
            fallback = text,
            isCustom = emoji.type == Emoji.CUSTOM,
        )
    }
}
