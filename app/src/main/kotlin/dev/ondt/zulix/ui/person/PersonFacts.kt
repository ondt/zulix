package dev.ondt.zulix.ui.person

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.ProfileEntry
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.profileEntries
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.bots.typeName
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Hold
import dev.ondt.zulix.ui.components.PersonName
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.groupTextMargin
import dev.ondt.zulix.ui.content.HeldLink
import dev.ondt.zulix.ui.content.HoldMenuSheet
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.theme.MessageFont
import kotlinx.coroutines.delay
import java.io.IOException
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** That there's something unusual about someone's account, if there is. */
@Composable
internal fun PersonNote(user: User) {
    val text = when {
        user.isDeleted -> R.string.person_deleted
        !user.isActive && user.isBot -> R.string.person_bot_deactivated
        !user.isActive -> R.string.person_deactivated
        user.isImportedStub && !user.isBot -> R.string.person_imported
        else -> return
    }
    GroupNote(stringResource(text))
}

/**
 * What's known about [user], in the web app's order, and then the people among it: a manager, or a bot's owner. A [isWhole]
 * profile has all of every text.
 */
@Composable
internal fun PersonFacts(
    user: User,
    realm: RealmState,
    fields: List<ProfileField>,
    isWhole: Boolean,
    copy: (String) -> Unit,
    /** Opens someone else's card. */
    onOpen: (Int) -> Unit,
) {
    if (user.isDeleted) return
    val entries = remember(user, fields) { profileEntries(user, fields) }
    val email = user.deliveryEmail?.takeIf { user.isActive && it.isNotEmpty() }
    val botType = user.botType?.takeIf { isWhole }
    val facts = entries.filter { it !is ProfileEntry.People }
    var held by remember { mutableStateOf<HeldLink?>(null) }
    if (email != null || botType != null || facts.isNotEmpty()) {
        Group {
            if (email != null) {
                CopiedFact(R.drawable.ic_symbol_mail, email, stringResource(R.string.person_email), copy, R.string.person_copy_email)
            }
            if (botType != null) {
                GroupRow(
                    stringResource(typeName(botType)),
                    icon = R.drawable.ic_bot,
                    summary = stringResource(R.string.profile_bot_type),
                )
            }
            facts.forEach { EntryRow(it, isWhole, copy) { link -> held = link } }
        }
    }
    val owner = user.botOwnerId?.takeIf { user.isBot && !user.isSystemBot && it in realm.users }
    val ownerLabel = stringResource(R.string.person_bot_owner)
    val people = listOfNotNull(owner?.let { it to ownerLabel }) + entries.filterIsInstance<ProfileEntry.People>().flatMap { entry ->
        entry.userIds.filter(realm.users::containsKey).map { it to entry.field.name }
    }
    if (people.isNotEmpty()) {
        Group {
            people.forEach { (id, label) ->
                GroupRow(
                    onClick = { onOpen(id) },
                    hold = rememberHold(R.string.person_open_short) { onOpen(id) },
                    lead = { UserPicture(realm.users[id], 32.dp) },
                    below = { Text(label) },
                    end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
                ) { PersonName(id, realm) }
            }
        }
    }
    held?.let { HoldMenuSheet(it) { held = null } }
}

@Composable
private fun EntryRow(entry: ProfileEntry, isWhole: Boolean, copy: (String) -> Unit, onHold: (HeldLink) -> Unit) {
    val name = entry.field.name
    when (entry) {
        is ProfileEntry.Text -> {
            val icon = when {
                entry.isPhoneNumber -> R.drawable.ic_symbol_call
                entry.field.type == ProfileField.PRONOUNS -> R.drawable.ic_symbol_person
                else -> R.drawable.ic_symbol_short_text
            }
            val html = entry.html?.takeIf { it.hasFormatting }
            if (html == null) CopiedFact(icon, entry.text, name, copy) else FormattedFact(icon, html, name)
        }

        is ProfileEntry.LongText ->
            CopiedFact(R.drawable.ic_symbol_description, entry.text, name, copy, maxLines = if (isWhole) Int.MAX_VALUE else 3)

        is ProfileEntry.Link -> {
            val environment = LocalContentEnvironment.current
            GroupRow(
                onClick = { environment.onOpenLink(entry.url) },
                hold = Hold(stringResource(R.string.more_options)) { onHold(HeldLink(environment.absolute(entry.url), entry.text)) },
                lead = { AppIcon(entry.icon) },
                below = { Text(name) },
                end = { AppIcon(R.drawable.ic_symbol_open_in_new) },
            ) { Text(entry.text, maxLines = if (isWhole) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis) }
        }

        is ProfileEntry.Date ->
            GroupRow(Times.recentDate(entry.date, withYear = true), icon = R.drawable.ic_symbol_calendar_month, summary = name)

        is ProfileEntry.People -> {}
    }
}

/** The server wraps every text in a paragraph. Only one with more than that isn't the same as its plain text. */
private val String.hasFormatting get() = '<' in trim().removePrefix("<p>").removeSuffix("</p>")

/** Only for the icon. It has to start with a plus or a field's name has to say so: other numbers look the same. */
private val ProfileEntry.Text.isPhoneNumber: Boolean
    get() = text.matches(PhoneNumber) && (text.startsWith("+") || PhoneFields.any { field.name.contains(it, ignoreCase = true) })

private val PhoneNumber = Regex("""\+?[\d\s()./-]{5,}""")
private val PhoneFields = listOf("phone", "mobile", "cell", "tel")

private val ProfileEntry.Link.icon: Int
    @DrawableRes get() = when {
        field.type != ProfileField.EXTERNAL_ACCOUNT -> R.drawable.ic_symbol_link
        "github" in field.urlPattern.orEmpty() || "gitlab" in field.urlPattern.orEmpty() -> R.drawable.ic_symbol_code
        else -> R.drawable.ic_symbol_alternate_email
    }

/** Plain text, which a tap or the button copies. */
@Composable
private fun CopiedFact(
    @DrawableRes icon: Int,
    text: String,
    label: String,
    copy: (String) -> Unit,
    copyLabel: Int = R.string.person_copy,
    maxLines: Int = Int.MAX_VALUE,
) = GroupRow(
    onClick = { copy(text) },
    onClickLabel = stringResource(copyLabel),
    lead = { AppIcon(icon) },
    below = { Text(label) },
    end = {
        // Its icon stands where those without a button around them do.
        AppIconButton(R.drawable.ic_symbol_content_copy, stringResource(copyLabel), { copy(text) }, Modifier.offset(x = 8.dp))
    },
) { Text(text, maxLines = maxLines, overflow = TextOverflow.Ellipsis) }

/** A text the server formatted, which may have links. */
@Composable
private fun FormattedFact(@DrawableRes icon: Int, html: String, label: String) = GroupRow(
    lead = { AppIcon(icon) },
    below = { Text(label) },
) {
    CompositionLocalProvider(
        LocalTextStyle provides MessageFont.ROBOTO.text.copy(color = MaterialTheme.colorScheme.onSurface),
        // Its pictures have no place on the screen below.
        LocalContainerTransform provides remember { ContainerTransform() },
    ) { MessageContentView(remember(html) { parseMessageContent(html) }) }
}

/** What matters least: when [user] joined, and their ID. */
@Composable
internal fun PersonFootnotes(user: User, copy: (String) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(start = groupTextMargin, end = groupTextMargin, bottom = 4.dp),
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodyMedium
    user.joinedAt?.let {
        val label = when {
            user.isBot -> R.string.profile_created_on
            user.isImportedStub -> R.string.profile_imported_on
            else -> R.string.profile_joined_on
        }
        val date = Times.recentDate(Times.day(Instant.ofEpochSecond(it)), withYear = true)
        Text(stringResource(label, date), color = color, style = style)
    }
    val id = user.id.toString()
    Row(
        Modifier.clickable(onClickLabel = stringResource(R.string.profile_copy_user_id)) { copy(id) }.heightIn(min = 40.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.profile_user_id, id), color = color, style = style)
        AppIcon(R.drawable.ic_symbol_content_copy, size = 18.dp, tint = color)
    }
}

/**
 * "Active now, 14:05 local time", in the web app's words. Null for who never has such a line, and empty while it can't be known, so
 * that the line keeps its place. Without a [session] it doesn't say when they were last active.
 */
@Composable
internal fun activity(user: User, realm: RealmState, session: ZulipSession?, presence: PresenceStatus?): String? {
    if (!user.isActive || user.isDeleted) return null
    val now by produceState(Instant.now()) {
        while (true) {
            delay(MINUTE - System.currentTimeMillis() % MINUTE)
            value = Instant.now()
        }
    }
    val hasPresence = !user.isBot && !user.isImportedStub && session != null && !realm.isPresenceOff
    val seen = if (hasPresence) lastActive(user, realm, session, presence, now) else null
    // You know your own.
    val zone = remember(user.timeZone) { zoneOf(user.timeZone) }?.takeIf { user.id != realm.selfUserId }
    val time = zone?.let { stringResource(R.string.person_local_time, Times.time(now, LocalContentEnvironment.current.use24HourTime, it)) }
    return when {
        time == null -> seen
        seen.isNullOrEmpty() -> time
        else -> stringResource(R.string.person_active_and_time, seen, time)
    }
}

private const val MINUTE = 60_000L

/** When someone was last active, in the web app's words (buddy_data.ts user_last_seen_time_status), or empty if there's no telling. */
@Composable
private fun lastActive(user: User, realm: RealmState, session: ZulipSession, presence: PresenceStatus?, now: Instant): String {
    val isYou = user.id == realm.selfUserId
    val isAround = if (isYou) realm.settings.isPresenceShared else presence == PresenceStatus.ACTIVE
    val status by session.status.collectAsStateWithLifecycle()
    val isLive = status == ConnectionStatus.LIVE
    var hasFailed by remember(user.id) { mutableStateOf(false) }
    LaunchedEffect(user.id, isLive, isAround) {
        if (!isLive || isAround || isYou) return@LaunchedEffect
        hasFailed = false
        try {
            session.findLastActive(user)
        } catch (_: IOException) {
            hasFailed = true
        } catch (_: ZulipException) {
            hasFailed = true
        }
    }
    val known by session.lastActive.collectAsStateWithLifecycle()
    val last = known[user.id]
    return when {
        isAround -> stringResource(R.string.person_active_now)

        // Always a line, known or not, so that the switch for it stays in its place.
        isYou -> stringResource(R.string.person_appear_offline)

        presence == PresenceStatus.IDLE -> stringResource(R.string.presence_idle)

        last != null -> if (Duration.between(last, now).seconds < realm.presenceOfflineAfter.inWholeSeconds) {
            // Just now, and the list of who is around doesn't say so yet.
            stringResource(R.string.person_active_now)
        } else {
            activeAgo(last, now)
        }

        isLive && !hasFailed -> stringResource(R.string.person_loading)

        else -> ""
    }
}

/** timerender.ts last_seen_status_from_date. */
@Composable
internal fun activeAgo(last: Instant, now: Instant): String {
    val minutes = Duration.between(last, now).toMinutes().toInt().coerceAtLeast(0)
    val date = Times.day(last)
    val today = Times.day(now)
    val days = ChronoUnit.DAYS.between(date, today).toInt()
    return when {
        minutes < 60 -> pluralStringResource(R.plurals.person_active_minutes_ago, minutes, minutes)
        minutes < 24 * 60 -> pluralStringResource(R.plurals.person_active_hours_ago, minutes / 60, minutes / 60)
        days <= 1 -> stringResource(R.string.person_active_yesterday)
        days < 90 -> pluralStringResource(R.plurals.person_active_days_ago, days, days)
        else -> stringResource(R.string.person_active_date, Times.recentDate(date, withYear = date.year != today.year))
    }
}

private fun zoneOf(name: String): ZoneId? = try {
    if (name.isEmpty()) null else ZoneId.of(name)
} catch (_: DateTimeException) {
    null
}
