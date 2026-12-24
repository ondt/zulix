package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/** Text you saved to write again. The server has them, so they're the same everywhere you're logged in. */
@Serializable
data class Snippet(
    val id: Int,
    val title: String,
    /** In Markdown. */
    val content: String,
) {
    companion object {
        /** In characters (zerver/models/saved_snippets.py). The content can be as long as a message. */
        const val MAX_TITLE_LENGTH = 60
    }
}
