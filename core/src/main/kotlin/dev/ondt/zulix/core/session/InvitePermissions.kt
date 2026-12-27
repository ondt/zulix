package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Invitation
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup

/*
 * What you may do about invitations, by the web app's rules at 13.5 (settings_data.ts, invite.ts, settings_invites.ts). As in
 * MessagePermissions.kt, the server has the last word.
 */

/** Whether you may invite people by email (user_can_invite_users_by_email). */
val RealmState.canInviteByEmail: Boolean get() = allows(inviteRules.canInviteByEmail, guests = false)

/** Whether you may create a link that anyone can join with (user_can_create_multiuse_invite). */
val RealmState.canCreateInviteLinks: Boolean get() = allows(inviteRules.canCreateLinks, guests = false)

val RealmState.canInvite: Boolean get() = canInviteByEmail || canCreateInviteLinks

/** An owner of a trial organization who hasn't given an email address yet. The server takes no invitations from them. */
val RealmState.needsEmailToInvite: Boolean
    get() = users[selfUserId]?.let { it.role == User.ROLE_OWNER && it.deliveryEmail == "" } == true

/** The roles you may invite people to, the one with the fewest rights last. */
val RealmState.invitableRoles: List<Int>
    get() {
        val you = users[selfUserId]
        return listOfNotNull(
            User.ROLE_OWNER.takeIf { you?.role == User.ROLE_OWNER },
            User.ROLE_ADMINISTRATOR.takeIf { you?.isAdministrator == true },
            User.ROLE_MODERATOR.takeIf { you?.isAdministrator == true },
            User.ROLE_MEMBER,
            User.ROLE_GUEST,
        )
    }

/** The default channels you know of. */
val RealmState.defaultChannels: List<Channel>
    get() = inviteRules.defaultChannelIds.mapNotNull(::channel).filter { !it.isArchived }

/** The channels to invite people to: those you may subscribe others to, and the default ones (stream_data.ts get_invite_stream_data). */
val RealmState.channelsToInviteTo: List<Channel>
    get() = (channels.values + otherChannels.values)
        .filter { !it.isArchived && (it.id in inviteRules.defaultChannelIds || canSubscribeOthers(it)) }

/** The groups people can be invited to. */
val RealmState.groupsToInviteTo: List<UserGroup> get() = userGroups.values.filter { !it.isDeactivated && canAddTo(it) }

/** Whether a guest sees everyone, and not only the people in their own channels (guests_can_access_all_other_users). */
val RealmState.doGuestsSeeEveryone: Boolean
    get() = inviteRules.canSeeEveryone.groupIds.any { Role.of(userGroups[it]) == Role.EVERYONE }

/** Whether you may send [invitation] again or revoke it. Only owners may for one that makes an owner. */
fun RealmState.canManage(invitation: Invitation): Boolean = invitation.role != User.ROLE_OWNER || users[selfUserId]?.role == User.ROLE_OWNER
