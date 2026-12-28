package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.CustomEmoji

/*
 * What you may do with custom emoji, by the web app's rules at 13.5. As in MessagePermissions.kt, the server has the last word.
 */

/** Whether you may add custom emoji (settings_data.ts user_can_add_custom_emoji). */
val RealmState.canAddEmoji: Boolean get() = allows(groupsRules.canAddEmoji, guests = false)

/** Whether you may deactivate [emoji] (settings_emoji.ts can_delete_emoji): your own, or any as an administrator. */
fun RealmState.canDeactivate(emoji: CustomEmoji): Boolean = isAdministrator || emoji.authorId == selfUserId

/** Whether you may give a custom emoji the name of a standard one, which it then replaces. */
val RealmState.canOverrideEmoji: Boolean get() = isAdministrator

private val RealmState.isAdministrator get() = users[selfUserId]?.isAdministrator == true
