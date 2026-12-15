package com.competitivewords.core.util

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin, zero-dependency **Protocol Buffers v3** binary wire-format encoder & decoder.
 *
 * Implements the official Protobuf wire encoding spec:
 * - Wire type 0: Varint (`uint32`, `int32`, `uint64`, `int64`, `bool`, `enum`, zigzag `sint32`/`sint64`)
 * - Wire type 1: 64-bit fixed (`fixed64`, `sfixed64`, `double`)
 * - Wire type 2: Length-delimited (`string`, `bytes`, embedded messages, packed repeated scalars)
 * - Wire type 5: 32-bit fixed (`fixed32`, `sfixed32`, `float`)
 *
 * Unknown field tags are automatically skipped by [ProtoReader.skipField], providing full
 * forward and backward compatibility across app versions without code-generation or runtime bloat.
 */
object ProtoWire {

    const val WIRE_VARINT = 0
    const val WIRE_FIXED64 = 1
    const val WIRE_LENGTH_DELIMITED = 2
    const val WIRE_FIXED32 = 5

    fun encodeZigZag32(n: Int): Long = ((n shl 1) xor (n shr 31)).toLong() and 0xFFFFFFFFL
    fun decodeZigZag32(n: Long): Int {
        val u = n.toInt()
        return (u ushr 1) xor -(u and 1)
    }

    fun encodeZigZag64(n: Long): Long = (n shl 1) xor (n shr 63)
    fun decodeZigZag64(n: Long): Long = (n ushr 1) xor -(n and 1L)

    class ProtoWriter(initialCapacity: Int = 256) {
        private val out = ByteArrayOutputStream(initialCapacity)

        fun toByteArray(): ByteArray = out.toByteArray()

        fun writeTag(fieldNumber: Int, wireType: Int) {
            writeRawVarint64(((fieldNumber.toLong() shl 3) or wireType.toLong()))
        }

        fun writeUInt32(fieldNumber: Int, value: Int, omitIfDefault: Boolean = true) {
            if (omitIfDefault && value == 0) return
            writeTag(fieldNumber, WIRE_VARINT)
            writeRawVarint64(value.toLong() and 0xFFFFFFFFL)
        }

        fun writeSInt32(fieldNumber: Int, value: Int, omitIfDefault: Boolean = true) {
            if (omitIfDefault && value == 0) return
            writeTag(fieldNumber, WIRE_VARINT)
            writeRawVarint64(encodeZigZag32(value))
        }

        fun writeUInt64(fieldNumber: Int, value: Long, omitIfDefault: Boolean = true) {
            if (omitIfDefault && value == 0L) return
            writeTag(fieldNumber, WIRE_VARINT)
            writeRawVarint64(value)
        }

        fun writeSInt64(fieldNumber: Int, value: Long, omitIfDefault: Boolean = true) {
            if (omitIfDefault && value == 0L) return
            writeTag(fieldNumber, WIRE_VARINT)
            writeRawVarint64(encodeZigZag64(value))
        }

        fun writeBool(fieldNumber: Int, value: Boolean, omitIfDefault: Boolean = true) {
            if (omitIfDefault && !value) return
            writeTag(fieldNumber, WIRE_VARINT)
            out.write(if (value) 1 else 0)
        }

        fun writeString(fieldNumber: Int, value: String, omitIfDefault: Boolean = true) {
            if (omitIfDefault && value.isEmpty()) return
            writeBytes(fieldNumber, value.toByteArray(StandardCharsets.UTF_8), omitIfDefault = false)
        }

        fun writeBytes(fieldNumber: Int, bytes: ByteArray, omitIfDefault: Boolean = true) {
            if (omitIfDefault && bytes.isEmpty()) return
            writeTag(fieldNumber, WIRE_LENGTH_DELIMITED)
            writeRawVarint64(bytes.size.toLong())
            out.write(bytes)
        }

        fun writeMessage(fieldNumber: Int, build: ProtoWriter.() -> Unit) {
            val child = ProtoWriter(64)
            child.build()
            writeBytes(fieldNumber, child.toByteArray(), omitIfDefault = false)
        }

        fun writePackedUInt32(fieldNumber: Int, values: List<Int>) {
            if (values.isEmpty()) return
            val buf = ProtoWriter(values.size * 2)
            for (v in values) {
                buf.writeRawVarint64(v.toLong() and 0xFFFFFFFFL)
            }
            writeBytes(fieldNumber, buf.toByteArray(), omitIfDefault = false)
        }

        fun writeFixed32(fieldNumber: Int, value: Int) {
            writeTag(fieldNumber, WIRE_FIXED32)
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        fun writeFixed64(fieldNumber: Int, value: Long) {
            writeTag(fieldNumber, WIRE_FIXED64)
            for (shift in 0..56 step 8) {
                out.write(((value ushr shift) and 0xFFL).toInt())
            }
        }

        internal fun writeRawVarint64(initial: Long) {
            var v = initial
            while ((v and 0x7FL.inv()) != 0L) {
                out.write(((v.toInt() and 0x7F) or 0x80))
                v = v ushr 7
            }
            out.write(v.toInt() and 0x7F)
        }
    }

    class ProtoReader(
        private val data: ByteArray,
        private var pos: Int = 0,
        private val end: Int = data.size,
        private val depth: Int = 0
    ) {
        companion object {
            private const val MAX_NESTING_DEPTH = 32
        }

        fun hasRemaining(): Boolean = pos < end

        /** Returns `(fieldNumber shl 3) or wireType`, or `0` if EOF. */
        fun readTag(): Int {
            if (pos >= end) return 0
            val raw = readRawVarint64()
            require(raw in 1L..0xFFFFFFFFL) { "Invalid protobuf tag: $raw" }
            val tag = raw.toInt()
            require((tag ushr 3) != 0) { "Invalid zero protobuf field number" }
            return tag
        }

        fun fieldNumber(tag: Int): Int = tag ushr 3
        fun wireType(tag: Int): Int = tag and 0x7

        fun readUInt32(): Int = readRawVarint64().toInt()
        fun readSInt32(): Int = decodeZigZag32(readRawVarint64())
        fun readUInt64(): Long = readRawVarint64()
        fun readSInt64(): Long = decodeZigZag64(readRawVarint64())
        fun readBool(): Boolean = readRawVarint64() != 0L

        private fun readBoundedLength(label: String): Int {
            val rawLen = readRawVarint64()
            val remaining = (end - pos).toLong()
            require(rawLen in 0L..remaining) { "Truncated $label ($rawLen bytes, $remaining remaining)" }
            return rawLen.toInt()
        }

        fun readBytes(): ByteArray {
            val len = readBoundedLength("length-delimited field")
            val slice = data.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }

        fun readString(): String = String(readBytes(), StandardCharsets.UTF_8)

        fun readSubMessage(): ProtoReader {
            require(depth < MAX_NESTING_DEPTH) { "Protobuf message nesting exceeds maximum depth ($MAX_NESTING_DEPTH)" }
            val len = readBoundedLength("nested message")
            val sub = ProtoReader(data, pos, pos + len, depth + 1)
            pos += len
            return sub
        }

        fun readPackedUInt32(dest: MutableList<Int>) {
            val sub = readSubMessage()
            while (sub.hasRemaining()) {
                dest += sub.readUInt32()
            }
        }

        /** Skips any unknown field cleanly so newer schema versions never break older decoders. */
        fun skipField(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readRawVarint64()
                WIRE_FIXED64 -> {
                    require(end - pos >= 8) { "Truncated fixed64 field" }
                    pos += 8
                }
                WIRE_LENGTH_DELIMITED -> {
                    val len = readBoundedLength("length-delimited skip")
                    pos += len
                }
                WIRE_FIXED32 -> {
                    require(end - pos >= 4) { "Truncated fixed32 field" }
                    pos += 4
                }
                else -> throw IllegalArgumentException("Unsupported protobuf wire type: $wireType")
            }
        }

        private fun readRawVarint64(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                require(pos < end) { "Truncated varint in protobuf stream" }
                val b = data[pos++].toInt() and 0xFF
                // The tenth byte has room for only the top bit of a 64-bit value; anything more
                // would be silently shifted away and yield a smaller, wrong number.
                if (shift == 63) require((b and 0x7E) == 0) { "Malformed varint (> 64 bits)" }
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("Malformed varint (> 64 bits)")
        }
    }

    inline fun encode(build: ProtoWriter.() -> Unit): ByteArray {
        val writer = ProtoWriter()
        writer.build()
        return writer.toByteArray()
    }
}
