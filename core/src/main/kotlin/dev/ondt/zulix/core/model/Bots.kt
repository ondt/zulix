package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/** What a bot can do. The numbers are the server's (UserProfile.BOT_TYPES). */
enum class BotType(val apiValue: Int) {
    GENERIC(1),

    /** Only sends messages, for other services. */
    INCOMING_WEBHOOK(2),

    /** The server passes messages to it on to an address. */
    OUTGOING_WEBHOOK(3),

    /** Runs on the server itself. */
    EMBEDDED(4),
    ;

    companion object {
        fun of(apiValue: Int?): BotType? = entries.find { it.apiValue == apiValue }
    }
}

/** Who may create bots, and the part of their addresses after the @, as of register. */
@Serializable
data class BotRules(
    val canCreate: GroupSetting = GroupSetting.NOBODY,
    val canCreateIncoming: GroupSetting = GroupSetting.NOBODY,
    val domain: String = "",
) {
    /** The end of the address of any bot that people create. */
    val emailEnd get() = "-bot@$domain"

    internal fun without(userId: Int) = copy(canCreate = canCreate.without(userId), canCreateIncoming = canCreateIncoming.without(userId))
}

/** How an outgoing webhook gets messages: in Zulip's own format, or as Slack sends them. The numbers are the server's (Service). */
enum class WebhookFormat(val apiValue: Int) {
    ZULIP(1),
    SLACK(2),
    ;

    companion object {
        fun of(apiValue: Int): WebhookFormat = entries.find { it.apiValue == apiValue } ?: ZULIP
    }
}

/** A name for the address of a new bot, without [BotRules.emailEnd] (bot_helper.ts validate_bot_short_name). */
fun isBotShortName(name: String): Boolean = SHORT_NAME.matches(name)

private const val ATOM = "[\\w!#$%&'*+/=?^`{|}~-]+"
private val SHORT_NAME = Regex("$ATOM(\\.$ATOM)*")

/**
 * What tools that use Zulip as a bot or a person read: a zuliprc, or with [isBotserver] one bot's part of a botserverrc (bot_helper.ts
 * generate_bot_config_file_content). Outgoing webhooks have a [token].
 */
fun toolConfig(email: String, apiKey: String, realmUrl: String, token: String? = null, isBotserver: Boolean = false): String = buildString {
    appendLine(if (isBotserver) "[]" else "[api]")
    appendLine("email=$email")
    appendLine("key=$apiKey")
    appendLine("site=${realmUrl.trimEnd('/')}")
    if (token != null) appendLine("token=$token")
}
