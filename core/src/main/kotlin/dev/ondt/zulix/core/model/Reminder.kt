package dev.ondt.zulix.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

/** A message Notification Bot will send you at [at], about [messageId]. */
@Serializable
data class Reminder(
    val id: Int,
    val messageId: Long,
    @Serializable(with = InstantInMillis::class) val at: Instant,
    /** What the message will say, in Markdown: your note, and a quote of the message. */
    val content: String,
    /** [content] as HTML. */
    val html: String,
    /** The server tried to send it and couldn't. */
    val hasFailed: Boolean = false,
)

/** An [Instant] as milliseconds since 1970. */
internal object InstantInMillis : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("dev.ondt.zulix.InstantInMillis", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeLong(value.toEpochMilli())
    override fun deserialize(decoder: Decoder): Instant = Instant.ofEpochMilli(decoder.decodeLong())
}
