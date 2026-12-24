package dev.ondt.zulix.push

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutManagerCompat
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.data.Account

/**
 * The account a shortcut is from. The shortcut says it itself, as one on the home screen outlives a logout, which
 * takes everything else the app knows of the account. [realmName] is the organization's, or empty if it isn't known.
 */
data class ShortcutOwner(val realmUrl: String, val userId: Int, val realmName: String = "") {
    constructor(account: Account, realmName: String = "") : this(account.realmUrl, account.userId, realmName)

    val serverAddress get() = realmUrl.removePrefix("https://").trimEnd('/')

    /** Whatever the organization is called by now. */
    fun isSameAccount(other: ShortcutOwner) = userId == other.userId && isSameOrigin(realmUrl, other.realmUrl)

    fun putInto(intent: Intent): Intent =
        intent.putExtra(EXTRA_REALM_URL, realmUrl).putExtra(EXTRA_USER_ID, userId).putExtra(EXTRA_REALM_NAME, realmName)

    companion object {
        private const val EXTRA_REALM_URL = "dev.ondt.zulix.REALM_URL"
        private const val EXTRA_USER_ID = "dev.ondt.zulix.USER_ID"
        private const val EXTRA_REALM_NAME = "dev.ondt.zulix.REALM_NAME"

        /**
         * The same as this app's own shortcuts say it, or null if none does. Any app can start the activity with an
         * address of its choice, and the login must not open with that.
         */
        fun ofShortcuts(context: Context, owner: ShortcutOwner): ShortcutOwner? = runCatching {
            ShortcutManagerCompat.getShortcuts(
                context,
                ShortcutManagerCompat.FLAG_MATCH_PINNED or ShortcutManagerCompat.FLAG_MATCH_DYNAMIC,
            ).firstNotNullOfOrNull { shortcut -> of(shortcut.intent)?.takeIf(owner::isSameAccount) }
        }.getOrNull()

        /** Null for a shortcut of an earlier version that wasn't updated. */
        fun of(intent: Intent): ShortcutOwner? {
            val realmUrl = intent.getStringExtra(EXTRA_REALM_URL) ?: return null
            return ShortcutOwner(realmUrl, intent.getIntExtra(EXTRA_USER_ID, 0), intent.getStringExtra(EXTRA_REALM_NAME).orEmpty())
        }
    }
}
