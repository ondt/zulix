package dev.ondt.zulix.core.content

import java.util.IdentityHashMap

/**
 * A key for each part of [content] that the screen keeps something about: spoilers, which open, and
 * code, tables and formulas, which scroll sideways.
 *
 * A key comes from what the part says, so after an edit it's still the key of the same part, or of
 * none, whatever was added or removed around it. Parts that say the same are told apart by their
 * order. Previews don't count: the server adds them later, and you can hide them.
 */
class MessageParts(val content: MessageContent) {
    // By identity, as equal parts have keys of their own. So only the very blocks of [content] have one.
    private val keys = IdentityHashMap<Block, Long>()
    private val seen = HashMap<Int, Int>()

    init {
        add(content.blocks)
    }

    /** Null for what isn't such a part of [content]. */
    fun key(part: Block): Long? = keys[part]

    private fun add(blocks: List<Block>): Unit = blocks.forEach { block ->
        when (block) {
            is Block.Code, is Block.Table, is Block.MathBlock -> addKey(block)

            is Block.Quote -> add(block.blocks)

            is Block.ItemList -> block.items.forEach(::add)

            is Block.Spoiler -> {
                addKey(block)
                add(block.header)
                add(block.content)
            }

            else -> Unit
        }
    }

    private fun addKey(part: Block) {
        val hash = part.said().hashCode()
        val before = seen[hash] ?: 0
        seen[hash] = before + 1
        keys[part] = (hash.toLong() shl Int.SIZE_BITS) or before.toLong()
    }
}

/** All the text in it, what's in spoilers too, and its files. */
private fun Block.said(): String = when (this) {
    is Block.Quote -> blocks.said()
    is Block.ItemList -> items.joinToString("\n") { it.said() }
    is Block.Spoiler -> header.said() + "\n\n" + content.said()
    is Block.Images -> images.filter { it.kind == MediaKind.IMAGE || it.kind == MediaKind.VIDEO }.joinToString("\n") { it.originalUrl }
    is Block.Media -> url
    else -> plainText()
}

private fun List<Block>.said(): String = map { it.said() }.filter { it.isNotEmpty() }.joinToString("\n")
