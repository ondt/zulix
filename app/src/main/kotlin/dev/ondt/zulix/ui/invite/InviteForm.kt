package dev.ondt.zulix.ui.invite

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.ActivityRetainedSavedState
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.InvitationFailedException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.InviteTerms
import dev.ondt.zulix.core.model.Invitee
import dev.ondt.zulix.core.model.InviteeText
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.channelsToInviteTo
import dev.ondt.zulix.core.session.defaultChannels
import dev.ondt.zulix.core.session.groupsToInviteTo
import dev.ondt.zulix.core.session.invitableRoles
import dev.ondt.zulix.ui.components.AccountForms
import kotlinx.serialization.Serializable
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** How long an invitation can be used (settings_config.ts expires_in_values). */
enum class InviteExpiry(@param:StringRes val label: Int, val duration: Duration?) {
    ONE_DAY(R.string.invite_expiry_1, 1.days),
    THREE_DAYS(R.string.invite_expiry_3, 3.days),
    TEN_DAYS(R.string.invite_expiry_10, 10.days),
    THIRTY_DAYS(R.string.invite_expiry_30, 30.days),
    NEVER(R.string.invite_never, null),
    CUSTOM(R.string.invite_expiry_custom, null),
}

enum class ExpiryUnit(@param:StringRes val label: Int, @param:PluralsRes val count: Int, val duration: Duration) {
    MINUTES(R.string.invite_minutes, R.plurals.invite_count_minutes, 1.minutes),
    HOURS(R.string.invite_hours, R.plurals.invite_count_hours, 1.hours),
    DAYS(R.string.invite_days, R.plurals.invite_count_days, 1.days),
    WEEKS(R.string.invite_weeks, R.plurals.invite_count_weeks, 7.days),
}

/** The default channels, or those chosen instead. Null [ids] are the default ones too, to start choosing from. */
@Serializable
data class InviteChannels(val hasDefaults: Boolean, val ids: Set<Int>?)

/**
 * What's filled in for inviting by email or by a link, on all pages of the form. It outlives them: [InviteForms] has it.
 *
 * What's typed stays in the app: never put it in a log.
 */
@Stable
class InviteForm internal constructor(saved: Saved?) {
    @Serializable
    class Saved(
        val typed: String,
        val invitees: List<Invitee>,
        val reasons: Map<String, String>,
        val role: Int,
        val expiry: InviteExpiry,
        val number: String,
        val unit: ExpiryUnit,
        val channels: InviteChannels,
        val guestChannels: InviteChannels,
        val groupIds: Set<Int>,
        val notifiesYou: Boolean,
        val hasOwnMessage: Boolean,
        val message: String?,
    )

    /** What's typed after the [invitees], and isn't one yet. */
    val typed = TextFieldState(saved?.typed.orEmpty())
    var invitees by mutableStateOf(saved?.invitees.orEmpty())
        private set

    /** Why the server refused some of them, by their address. */
    var reasons by mutableStateOf(saved?.reasons.orEmpty())
        private set

    /** The one that the next backspace removes, by its place, or null. */
    var marked by mutableStateOf<Int?>(null)

    var role by mutableStateOf(saved?.role ?: User.ROLE_MEMBER)
    var expiry by mutableStateOf(saved?.expiry ?: InviteExpiry.TEN_DAYS)

    /** For [InviteExpiry.CUSTOM]. */
    val number = TextFieldState(saved?.number ?: "10")
    var unit by mutableStateOf(saved?.unit ?: ExpiryUnit.DAYS)

    // Apart for guests, who get no channel unless it's chosen for them, as in the web app.
    private var memberChannels by mutableStateOf(saved?.channels ?: InviteChannels(hasDefaults = true, ids = null))
    private var guestChannels by mutableStateOf(saved?.guestChannels ?: InviteChannels(hasDefaults = false, ids = emptySet()))
    private var channels: InviteChannels
        get() = if (role == User.ROLE_GUEST) guestChannels else memberChannels
        set(value) = if (role == User.ROLE_GUEST) guestChannels = value else memberChannels = value

    var groupIds by mutableStateOf(saved?.groupIds.orEmpty())
    var notifiesYou by mutableStateOf(saved?.notifiesYou ?: true)

    /** Whether Welcome Bot's message has [message] in it and not the organization's text. */
    var hasOwnMessage by mutableStateOf(saved?.hasOwnMessage ?: false)
        private set
    private var isMessageStarted = saved?.message != null
    val message = TextFieldState(saved?.message.orEmpty())

    /** Whether leaving it would lose anything that takes effort. */
    val hasWork get() = invitees.isNotEmpty() || typed.text.isNotBlank() || (hasOwnMessage && message.text.isNotBlank())

    internal fun save() = Saved(
        typed.text.toString(),
        invitees,
        reasons,
        role,
        expiry,
        number.text.toString(),
        unit,
        memberChannels,
        guestChannels,
        groupIds,
        notifiesYou,
        hasOwnMessage,
        message.text.toString().takeIf { isMessageStarted },
    )

    // region Addresses

    /**
     * Takes the finished addresses out of the text: those before the last separator, and all of them once [isDone] typing. What's
     * no address stays in it.
     */
    fun finish(isDone: Boolean) {
        val text = typed.text.toString()
        // After a space, an address can't go on.
        val end = if (isDone || text.endsWith(' ')) text.length else text.indexOfLast(InviteeText::isSeparator) + 1
        val read = InviteeText.read(text.take(end))
        if (read.invitees.isEmpty()) return
        val known = invitees.mapTo(HashSet()) { it.address.lowercase() }
        invitees = invitees + read.invitees.filter { it.address.lowercase() !in known }
        marked = null
        val rest = listOf(read.rest, text.drop(end).trimStart()).filter { it.isNotEmpty() }.joinToString(", ")
        if (rest.isEmpty()) typed.clearText() else typed.setTextAndPlaceCursorAtEnd(rest)
    }

    fun reasonAgainst(invitee: Invitee): String? = reasons[invitee.address.lowercase()]

    fun remove(invitee: Invitee) {
        invitees = invitees - invitee
        marked = null
    }

    /** With no text before the cursor, backspace marks the last address, and removes the marked one. False if there's text to delete. */
    fun onBackspace(): Boolean {
        val index = marked
        if (index != null) {
            invitees.getOrNull(index)?.let(::remove)
            marked = (index - 1).takeIf { it in invitees.indices }
            return true
        }
        if (typed.selection != TextRange.Zero || invitees.isEmpty()) return false
        marked = invitees.lastIndex
        return true
    }

    /** Keeps the refused ones, and the others too if nobody was invited. */
    internal fun refuse(failure: InvitationFailedException) {
        reasons = failure.refused.associate { it.address.lowercase() to it.reason }
        if (failure.isPartlySent) invitees = invitees.filter { reasonAgainst(it) != null }
    }

    internal fun forgetReasons() {
        reasons = emptyMap()
    }

    // endregion

    /** Null if a custom one makes no sense, also for one that never expires: see [expiry]. */
    val duration: Duration?
        get() = if (expiry == InviteExpiry.CUSTOM) {
            number.text.toString().toIntOrNull()?.takeIf { it > 0 }?.let { unit.duration * it }
        } else {
            expiry.duration
        }

    val isExpiryWrong get() = duration == null && expiry != InviteExpiry.NEVER

    fun role(realm: RealmState) = role.takeIf { it in realm.invitableRoles } ?: User.ROLE_MEMBER

    fun hasDefaultChannels(realm: RealmState) = channels.hasDefaults && realm.defaultChannels.isNotEmpty()

    fun useDefaultChannels(isOn: Boolean) {
        channels = channels.copy(hasDefaults = isOn)
    }

    private fun chosen(realm: RealmState): Set<Int> = channels.ids ?: realm.defaultChannels.mapTo(HashSet()) { it.id }

    /** Those that people will be subscribed to. */
    fun channels(realm: RealmState): List<Channel> = if (hasDefaultChannels(realm)) {
        realm.defaultChannels
    } else {
        chosen(realm).let { ids ->
            realm.channelsToInviteTo.filter { it.id in ids }
        }
    }

    fun toggle(channel: Channel, realm: RealmState) {
        val ids = chosen(realm)
        channels = channels.copy(ids = if (channel.id in ids) ids - channel.id else ids + channel.id)
    }

    fun groups(realm: RealmState): List<UserGroup> = realm.groupsToInviteTo.filter { it.id in groupIds }

    fun toggle(group: UserGroup) {
        groupIds = if (group.id in groupIds) groupIds - group.id else groupIds + group.id
    }

    /** Starts with the organization's text, to change it. */
    fun useOwnMessage(isOn: Boolean, realm: RealmState) {
        if (isOn && !isMessageStarted) {
            message.setTextAndPlaceCursorAtEnd(realm.inviteRules.welcomeMessage)
            isMessageStarted = true
        }
        hasOwnMessage = isOn
    }

    internal fun terms(realm: RealmState): InviteTerms {
        val hasDefaults = hasDefaultChannels(realm)
        // Empty turns off the organization's text. Without one, there's nothing to turn off.
        val text = message.text.trim().toString().takeIf { it.isNotEmpty() || realm.inviteRules.welcomeMessage.isNotEmpty() }
        return InviteTerms(
            role(realm),
            duration,
            hasDefaults,
            if (hasDefaults) emptySet() else channels(realm).mapTo(LinkedHashSet()) { it.id },
            groups(realm).mapTo(LinkedHashSet()) { it.id },
            text.takeIf { hasOwnMessage && realm.users[realm.selfUserId]?.isAdministrator == true },
        )
    }
}

@ActivityRetainedScoped
class InviteForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) :
    AccountForms<InviteForm, InviteForm.Saved>(
        saved,
        "invitations",
        InviteForm.Saved.serializer(),
        make = { _, before -> InviteForm(before) },
        save = InviteForm::save,
    )
