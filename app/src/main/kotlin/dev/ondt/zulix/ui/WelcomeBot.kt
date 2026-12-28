package dev.ondt.zulix.ui

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState

/** The server's name for opening the messages from Welcome Bot, which every new account gets. */
internal const val STEP_WELCOME = "narrow_to_dm_with_welcome_bot_new_user"

/** Where Welcome Bot wrote to you, if you haven't been led there in any Zulip app yet. */
internal fun RealmState.welcomeToOpen(): Conversation.Direct? {
    if (STEP_WELCOME !in onboardingSteps) return null
    val bot = users.values.find { it.isSystemBot && it.email.startsWith("welcome-bot@") } ?: return null
    return Conversation.Direct.of(listOf(bot.id), selfUserId).takeIf { it in recentDirect }
}
