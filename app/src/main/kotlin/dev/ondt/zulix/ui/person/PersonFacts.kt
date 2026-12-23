package dev.ondt.zulix.ui.person

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.ProfileEntry
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.profileEntries
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.theme.MessageFont
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.io.IOException
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The rest of what a card says about [user], in the web app's order. */
@Composable
internal fun PersonFacts(
    user: User,
    realm: RealmState,
    session: ZulipSession,
    presence: PresenceStatus?,
    copy: (String) -> Unit,
    /** Opens someone else's card. */
    onOpen: (Int) -> Unit,
    /** Closes the card, and then does the rest. */
    closeFirst: (() -> Unit) -> Unit,
) = Column(Modifier.fillMaxWidth()) {
    if (user.isDeleted) return@Column Note(stringResource(R.string.person_deleted))
    val now by produceState(Instant.now()) {
        while (true) {
            delay(MINUTE - System.currentTimeMillis() % MINUTE)
            value = Instant.now()
        }
    }
    if (user.isActive) {
        if (user.isImportedStub && !user.isBot) Note(stringResource(R.string.person_imported))
        if (!user.isBot &&
            !user.isImportedStub
        ) {
            lastActive(user, realm, session, presence, now)?.let { Fact(R.drawable.ic_symbol_history_toggle_off, it) }
        }
        localTime(user, now)?.let { Fact(R.drawable.ic_symbol_schedule, it) }
    } else {
        Note(stringResource(if (user.isBot) R.string.person_bot_deactivated else R.string.person_deactivated))
    }
    user.botOwnerId?.takeIf { user.isBot && !user.isSystemBot }?.let(realm.users::get)?.let { owner ->
        PersonFact(stringResource(R.string.person_bot_owner), listOf(owner.id), realm, onOpen)
    }
    user.deliveryEmail?.takeIf { user.isActive && it.isNotEmpty() }?.let {
        Fact(null, it, stringResource(R.string.person_email), copyLabel = stringResource(R.string.person_copy_email), onCopy = { copy(it) })
    }
    val environment = LocalContentEnvironment.current
    remember(user, realm.profileFields) { profileEntries(user, realm.profileFields) }.forEach { entry ->
        val name = entry.field.name
        when (entry) {
            is ProfileEntry.Text -> if (entry.html == null) Fact(null, entry.text, name) else FormattedFact(entry.html!!, name, closeFirst)

            is ProfileEntry.LongText ->
                Fact(null, entry.text, name, maxLines = 3, copyLabel = stringResource(R.string.person_copy), onCopy = { copy(entry.text) })

            is ProfileEntry.Link -> Fact(
                null,
                entry.text,
                name,
                copyLabel = stringResource(R.string.person_copy_url),
                onCopy = { copy(entry.url) },
                onClick = { closeFirst { environment.onOpenLink(entry.url) } },
            )

            is ProfileEntry.Date -> Fact(null, Times.recentDate(entry.date, withYear = true), name)

            is ProfileEntry.People -> PersonFact(name, entry.userIds.filter(realm.users::containsKey), realm, onOpen)
        }
    }
}

private const val MINUTE = 60_000L

/**
 * When someone was last active, in the web app's words (buddy_data.ts user_last_seen_time_status),
 * or null if there's no telling: offline, or where the organization turned presence off.
 */
@Composable
private fun lastActive(user: User, realm: RealmState, session: ZulipSession, presence: PresenceStatus?, now: Instant): String? {
    if (realm.isPresenceOff) return null
    val isYou = user.id == realm.selfUserId
    val isAround = if (isYou) realm.settings.isPresenceShared else presence == PresenceStatus.ACTIVE
    val status by session.status.collectAsStateWithLifecycle()
    val isLive = status == ConnectionStatus.LIVE
    var hasFailed by remember(user.id) { mutableStateOf(false) }
    LaunchedEffect(user.id, isLive, isAround) {
        if (!isLive || isAround) return@LaunchedEffect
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

        presence == PresenceStatus.IDLE -> stringResource(R.string.presence_idle)

        last != null -> if (Duration.between(last, now).seconds < realm.presenceOfflineAfter.inWholeSeconds && !isYou) {
            // Just now, and the list of who is around doesn't say so yet.
            stringResource(R.string.person_active_now)
        } else {
            activeAgo(last, now)
        }

        isLive && !hasFailed -> stringResource(R.string.person_loading)

        else -> null
    }
}

/** timerender.ts last_seen_status_from_date. */
@Composable
private fun activeAgo(last: Instant, now: Instant): String {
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

/** "14:05 local time", and how far that is from yours, or null if the zone isn't known. */
@Composable
private fun localTime(user: User, now: Instant): String? {
    val zone = remember(user.timeZone) { zoneOf(user.timeZone) } ?: return null
    val offset = zone.rules.getOffset(now)
    val yours = ZoneId.systemDefault().rules.getOffset(now)
    val time = stringResource(R.string.person_local_time, Times.time(now, LocalContentEnvironment.current.use24HourTime, zone))
    val minutes = (offset.totalSeconds - yours.totalSeconds) / 60
    if (minutes == 0) return time
    val hours = abs(minutes) / 60
    val rest = abs(minutes) % 60
    val difference = when {
        rest == 0 -> stringResource(R.string.person_hours, hours)
        hours == 0 -> stringResource(R.string.person_minutes, rest)
        else -> stringResource(R.string.person_hours_minutes, hours, rest)
    }
    return stringResource(if (minutes > 0) R.string.person_time_ahead else R.string.person_time_behind, time, difference)
}

private fun zoneOf(name: String): ZoneId? = try {
    if (name.isEmpty()) null else ZoneId.of(name)
} catch (_: DateTimeException) {
    null
}

/** Copies a text, and says so where Android doesn't. */
@Composable
internal fun rememberCopy(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(clipboard, scope, context) {
        { text ->
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    Modifier.padding(horizontal = SheetMargin, vertical = 8.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    fontStyle = FontStyle.Italic,
    style = MaterialTheme.typography.bodyLarge,
)

/** One thing about someone, with its [label] above it, and a way to copy it with [onCopy]. A tap does [onClick], or copies. */
@Composable
private fun Fact(
    @DrawableRes icon: Int?,
    text: String,
    label: String? = null,
    maxLines: Int = Int.MAX_VALUE,
    copyLabel: String? = null,
    onCopy: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    val tap = onClick ?: onCopy
    val touch = if (tap == null) Modifier else Modifier.clickable(onClickLabel = if (onClick == null) copyLabel else null, onClick = tap)
    Row(
        Modifier.weight(1f).then(touch).heightIn(min = if (tap == null) 40.dp else 48.dp)
            .padding(start = SheetMargin, end = if (onCopy == null) SheetMargin else 0.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(12.dp), // as Material's rows below them
        Alignment.CenterVertically,
    ) {
        if (icon != null) AppIcon(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            if (label != null) Label(label)
            Text(
                text,
                color = if (onClick == null) MaterialTheme.colorScheme.onSurface else ZulixTheme.colors.link,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
    if (onCopy != null) Box(Modifier.padding(end = 8.dp)) { AppIconButton(R.drawable.ic_symbol_content_copy, copyLabel.orEmpty(), onCopy) }
}

@Composable
private fun Label(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

/** A text the server formatted, which may have links. */
@Composable
private fun FormattedFact(html: String, label: String, closeFirst: (() -> Unit) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin, vertical = 6.dp),
) {
    Label(label)
    val environment = LocalContentEnvironment.current
    CompositionLocalProvider(
        LocalTextStyle provides MessageFont.ROBOTO.text.copy(color = MaterialTheme.colorScheme.onSurface),
        LocalContentEnvironment provides remember(environment, closeFirst) {
            environment.copy(onOpenLink = { closeFirst { environment.onOpenLink(it) } })
        },
        // Its pictures have no place on the screen below.
        LocalContainerTransform provides remember { ContainerTransform() },
    ) { MessageContentView(remember(html) { parseMessageContent(html) }) }
}

/** People, each of whom opens their card. */
@Composable
private fun PersonFact(label: String, userIds: List<Int>, realm: RealmState, onOpen: (Int) -> Unit) {
    if (userIds.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Box(Modifier.padding(horizontal = SheetMargin)) { Label(label) }
        userIds.forEach { id ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(id) }.heightIn(min = 48.dp).padding(horizontal = SheetMargin, vertical = 6.dp),
                Arrangement.spacedBy(10.dp),
                Alignment.CenterVertically,
            ) {
                Avatar(realm.users[id]?.avatarUrl?.let { absoluteUrl(it) }, 28.dp)
                Text(realm.userName(id), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
