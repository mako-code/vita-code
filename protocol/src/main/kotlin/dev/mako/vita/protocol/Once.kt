package dev.mako.vita.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Hears of things that a computer has sent twice, by what they are and never by what is in them. */
object Twice {
    @Volatile var heard: ((what: String) -> Unit)? = null
}

/**
 * The first of each among [what] a computer has sent, which are told apart by [key]. A list can't show two rows with one key,
 * and the page would end over it. So the second is left out where it comes in, and no list has to look again.
 */
inline fun <T> List<T>.once(what: String, key: (T) -> Any?): List<T> {
    if (size < 2) return this
    val seen = HashSet<Any?>(size * 2)
    val first = filter { seen.add(key(it)) }
    if (first.size == size) return this
    Twice.heard?.invoke(what)
    return first
}

/** The same for a list in something that is read as a whole. It stands on the field: `@Serializable(CommentsOnce::class)`. */
abstract class OnceEach<T>(element: KSerializer<T>, private val what: String, private val key: (T) -> Any?) : KSerializer<List<T>> {
    private val all = ListSerializer(element)
    override val descriptor: SerialDescriptor = all.descriptor
    override fun deserialize(decoder: Decoder): List<T> = all.deserialize(decoder).once(what, key)
    override fun serialize(encoder: Encoder, value: List<T>) = all.serialize(encoder, value)
}
