package com.hereliesaz.graffitixr.common.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.builtins.FloatArraySerializer
import kotlinx.serialization.builtins.IntArraySerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.LongArraySerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Primitive arrays written as one Base64 string (little-endian for floats/ints) instead of a JSON
 * number list. A [WallFeatureMap] at its cap holds megabytes of descriptors and points; as a
 * pretty-printed list every element took its own indented line, and project.json grew past the
 * heap (OOM in ProjectManager.saveProjectInternal). Reading still accepts the old list form, so
 * projects saved before this change open unchanged.
 */
private abstract class PackedArraySerializer<T>(
    name: String,
    private val legacy: KSerializer<T>,
) : KSerializer<T> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(name, PrimitiveKind.STRING)

    abstract fun toBytes(value: T): ByteArray
    abstract fun fromBytes(bytes: ByteArray): T

    override fun serialize(encoder: Encoder, value: T) =
        encoder.encodeString(Base64.getEncoder().encodeToString(toBytes(value)))

    override fun deserialize(decoder: Decoder): T {
        if (decoder is JsonDecoder) {
            return when (val element = decoder.decodeJsonElement()) {
                is JsonArray -> decoder.json.decodeFromJsonElement(legacy, element)
                is JsonPrimitive -> fromBytes(Base64.getDecoder().decode(element.content))
                else -> throw IllegalArgumentException("expected a Base64 string or an array")
            }
        }
        return fromBytes(Base64.getDecoder().decode(decoder.decodeString()))
    }
}

private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

object PackedByteArraySerializer : KSerializer<ByteArray> by object :
    PackedArraySerializer<ByteArray>("PackedByteArray", ByteArraySerializer()) {
    override fun toBytes(value: ByteArray) = value
    override fun fromBytes(bytes: ByteArray) = bytes
}

object PackedFloatArraySerializer : KSerializer<FloatArray> by object :
    PackedArraySerializer<FloatArray>("PackedFloatArray", FloatArraySerializer()) {
    override fun toBytes(value: FloatArray) = le(value.size * 4).apply { asFloatBuffer().put(value) }.array()
    override fun fromBytes(bytes: ByteArray): FloatArray {
        require(bytes.size % 4 == 0) { "packed float array length ${bytes.size} is not a multiple of 4" }
        return FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
    }
}

object PackedLongArraySerializer : KSerializer<LongArray> by object :
    PackedArraySerializer<LongArray>("PackedLongArray", LongArraySerializer()) {
    override fun toBytes(value: LongArray) = le(value.size * 8).apply { asLongBuffer().put(value) }.array()
    override fun fromBytes(bytes: ByteArray): LongArray {
        require(bytes.size % 8 == 0) { "packed long array length ${bytes.size} is not a multiple of 8" }
        return LongArray(bytes.size / 8).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer().get(it) }
    }
}

object PackedIntArraySerializer : KSerializer<IntArray> by object :
    PackedArraySerializer<IntArray>("PackedIntArray", IntArraySerializer()) {
    override fun toBytes(value: IntArray) = le(value.size * 4).apply { asIntBuffer().put(value) }.array()
    override fun fromBytes(bytes: ByteArray): IntArray {
        require(bytes.size % 4 == 0) { "packed int array length ${bytes.size} is not a multiple of 4" }
        return IntArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
    }
}

/**
 * The packed form for fields that existing saves hold as large number lists: `["<Base64>"]`.
 * Being an array like the old form, either is read element by element, without first building a JSON
 * tree of millions of numbers as branching on string-or-array would.
 */
private abstract class WrappedPackedSerializer<T>(private val packed: KSerializer<T>) : KSerializer<T> {
    private val strings = ListSerializer(String.serializer())
    override val descriptor: SerialDescriptor = strings.descriptor

    abstract fun fromNumbers(numbers: Sequence<String>): T

    override fun serialize(encoder: Encoder, value: T) {
        val base64 = Json.encodeToJsonElement(packed, value) as JsonPrimitive
        encoder.encodeSerializableValue(strings, listOf(base64.content))
    }

    override fun deserialize(decoder: Decoder): T {
        fun unpack(base64: String) = Json.decodeFromJsonElement(packed, JsonPrimitive(base64))
        if (decoder !is JsonDecoder) return unpack(decoder.decodeSerializableValue(strings).single())
        return decoder.decodeStructure(descriptor) {
            var result: T? = null
            val numbers = sequence {
                while (true) {
                    val index = decodeElementIndex(descriptor)
                    if (index == CompositeDecoder.DECODE_DONE) break
                    val element = decodeSerializableElement(descriptor, index, JsonElement.serializer())
                    val primitive = element as? JsonPrimitive
                        ?: throw IllegalArgumentException("expected a number or a Base64 string")
                    if (primitive.isString) result = unpack(primitive.content) else yield(primitive.content)
                }
            }
            val legacy = fromNumbers(numbers)
            result ?: legacy
        }
    }
}

object WrappedPackedByteArraySerializer : KSerializer<ByteArray> by object :
    WrappedPackedSerializer<ByteArray>(PackedByteArraySerializer) {
    override fun fromNumbers(numbers: Sequence<String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        numbers.forEach { out.write(it.toByte().toInt()) }
        return out.toByteArray()
    }
}

object WrappedPackedFloatArraySerializer : KSerializer<FloatArray> by object :
    WrappedPackedSerializer<FloatArray>(PackedFloatArraySerializer) {
    override fun fromNumbers(numbers: Sequence<String>): FloatArray =
        numbers.map { it.toFloat() }.toList().toFloatArray()
}

object WrappedPackedLongArraySerializer : KSerializer<LongArray> by object :
    WrappedPackedSerializer<LongArray>(PackedLongArraySerializer) {
    override fun fromNumbers(numbers: Sequence<String>): LongArray =
        numbers.map { it.toLong() }.toList().toLongArray()
}

object PackedFloatListSerializer : KSerializer<List<Float>> by object :
    WrappedPackedSerializer<List<Float>>(FloatListAsPacked) {
    override fun fromNumbers(numbers: Sequence<String>): List<Float> = numbers.map { it.toFloat() }.toList()
}

private object FloatListAsPacked : KSerializer<List<Float>> {
    override val descriptor: SerialDescriptor = PackedFloatArraySerializer.descriptor
    override fun serialize(encoder: Encoder, value: List<Float>) =
        PackedFloatArraySerializer.serialize(encoder, value.toFloatArray())
    override fun deserialize(decoder: Decoder): List<Float> = PackedFloatArraySerializer.deserialize(decoder).asList()
}
