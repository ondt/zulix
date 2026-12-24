package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/** Where GIFs come from, in the order the web app prefers them (gif_state.ts). [title] is its name. */
enum class GifProvider(val title: String) { TENOR("Tenor"), KLIPY("KLIPY"), GIPHY("GIPHY") }

/** How strict the organization is about GIFs. Tenor and KLIPY name what they leave out, by [filter]. */
enum class GifRating(val id: Int, val apiValue: String, val filter: String) {
    G(1, "g", "high"),
    PG(2, "pg", "medium"),
    PG_13(3, "pg-13", "low"),
    R(4, "r", "off"),
}

/** Whether there are GIFs to choose from. */
@Serializable
data class GifSettings(
    /** The server's keys for the services, which it gives to everyone who's logged in. Only of those it has one for. */
    val keys: Map<GifProvider, String> = emptyMap(),
    /** The server's number for the organization's rating. */
    val policy: Int = OFF,
) {
    /** Null if the organization has no GIFs. */
    val source: GifSource?
        get() {
            if (policy == OFF) return null
            val provider = GifProvider.entries.find { it in keys } ?: return null
            // One this version doesn't know is taken as the strictest.
            return GifSource(provider, keys.getValue(provider), GifRating.entries.find { it.id == policy } ?: GifRating.G)
        }

    private companion object {
        const val OFF = 0
    }
}

data class GifSource(val provider: GifProvider, val key: String, val rating: GifRating)

/** A GIF to choose: a small one to show, and the [url] that goes in the message. */
data class Gif(val preview: String, val url: String, val description: String)

/** Some of the GIFs there are. [next] is where more come from, null after the last. */
data class GifPage(val gifs: List<Gif>, val next: String?)
