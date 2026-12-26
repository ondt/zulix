package dev.ondt.zulix.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder

/** A service that can send messages through an incoming webhook. [eventTypes] is null if it can't be told which events to send. */
@Serializable
class Integration(
    val name: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("all_event_types") val eventTypes: List<String>? = null,
    @SerialName("url_options") val options: List<Option> = emptyList(),
) {
    /** More that its address can say. */
    @Serializable
    class Option(val key: String, val label: String = "", @SerialName("input_type") private val type: String = "") {
        val isSwitch get() = type == "checkbox" || isOnAtFirst
        val isOnAtFirst get() = type == "checkbox_enabled"
        val isText get() = type == "text"
    }

    val hasBranches get() = options.any { it.key == BRANCHES }

    /** Whether each of the service's channels can go to the Zulip channel with its name. */
    val mapsChannels get() = options.any { it.key == CHANNELS }

    /** Whether topics can be named after the service's own channels. */
    val mapsTopics get() = name == "slack"

    /** Those without a control of their own. */
    val otherOptions get() = options.filter { it.key != BRANCHES && it.key != CHANNELS && (it.isSwitch || it.isText) }

    companion object {
        internal const val BRANCHES = "branches"
        internal const val CHANNELS = "mapping"
    }
}

/** What the messages of an [Integration] are and where they go. */
@Serializable
data class IntegrationChoice(
    val integration: String,
    val target: Target = Target.DIRECT,
    val channelId: Int? = null,
    /** Null leaves it to the service, except with [Target.MATCHING], where it's an empty one. */
    val topic: String? = null,
    /** Whether topics are named after the service's channels, instead of [topic]. */
    val mapsTopics: Boolean = false,
    /** Separated by commas, or null for all. */
    val branches: String? = null,
    /** Only those switches that were changed, by their keys. */
    val switches: Map<String, Boolean> = emptyMap(),
    val texts: Map<String, String> = emptyMap(),
    /** Null for all. */
    val events: Set<String>? = null,
) {
    enum class Target {
        /** To the bot's owner. */
        DIRECT,

        /** The Zulip channels with the names of the service's. */
        MATCHING,
        CHANNEL,
    }

    /** The address to give to the service (integration_url_modal.ts update_url), with [apiKey] of the bot in it. */
    fun url(realmUrl: String, service: Integration, apiKey: String): String {
        val parameters = buildList {
            add("api_key" to apiKey)
            when (target) {
                Target.DIRECT -> {}

                Target.CHANNEL -> {
                    channelId?.let { add("stream" to it.toString()) }
                    if (service.mapsTopics && mapsTopics) add("channels_map_to_topics" to "1") else topic?.let { add("topic" to it) }
                }

                Target.MATCHING -> {
                    add(Integration.CHANNELS to "channels")
                    add("topic" to topic.orEmpty())
                }
            }
            if (!events.isNullOrEmpty()) add("only_events" to JsonArray(events.sorted().map(::JsonPrimitive)).toString())
            if (service.hasBranches) {
                val names = branches.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)
                if (names.isNotEmpty()) add(Integration.BRANCHES to names.joinToString(","))
            }
            for (option in service.otherOptions) {
                if (option.isSwitch) {
                    val isOn = switches[option.key] ?: option.isOnAtFirst
                    if (isOn || option.isOnAtFirst) add(option.key to isOn.toString())
                } else {
                    texts[option.key]?.trim()?.takeIf(String::isNotEmpty)?.let { add(option.key to it) }
                }
            }
        }
        val query = parameters.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, Charsets.UTF_8)}" }
        return "${realmUrl.trimEnd('/')}/api/v1/external/${service.name}?$query"
    }
}
