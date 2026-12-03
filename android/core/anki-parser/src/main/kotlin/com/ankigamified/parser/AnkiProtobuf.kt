package com.ankigamified.parser

import java.io.ByteArrayInputStream
import java.io.InputStream
import com.github.luben.zstd.ZstdInputStream

internal object AnkiBinary {
    fun isZstandardFrame(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x28.toByte() &&
            bytes[1] == 0xB5.toByte() &&
            bytes[2] == 0x2F.toByte() &&
            bytes[3] == 0xFD.toByte()

    fun maybeDecompressZstd(bytes: ByteArray): ByteArray {
        if (!isZstandardFrame(bytes)) return bytes
        return runCatching {
            ZstdInputStream(ByteArrayInputStream(bytes)).use(InputStream::readBytes)
        }.getOrElse { bytes }
    }
}

internal object AnkiProtobuf {
    data class TemplateConfig(val question: String, val answer: String)
    data class NotetypeConfig(val isCloze: Boolean, val css: String)

    fun decodeMediaManifest(bytes: ByteArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var index = 0
        readFields(bytes) { fieldNumber, wireType, payload, _ ->
            if (fieldNumber == 1 && wireType == 2) {
                var entryName = ""
                readFields(payload) { innerField, innerWire, innerPayload, _ ->
                    if (innerField == 1 && innerWire == 2) {
                        entryName = innerPayload.toString(Charsets.UTF_8)
                    }
                }
                if (entryName.isNotBlank()) {
                    result[index.toString()] = entryName
                }
                index++
            }
        }
        return result
    }

    fun decodeNotetypeConfig(bytes: ByteArray): NotetypeConfig {
        var isCloze = false
        var css = ""
        readFields(bytes) { fieldNumber, wireType, payload, varintValue ->
            when {
                fieldNumber == 1 && wireType == 0 -> isCloze = varintValue == 1L
                fieldNumber == 3 && wireType == 2 -> css = payload.toString(Charsets.UTF_8)
            }
        }
        return NotetypeConfig(isCloze = isCloze, css = css)
    }

    fun decodeTemplateConfig(bytes: ByteArray): TemplateConfig {
        var question = ""
        var answer = ""
        readFields(bytes) { fieldNumber, wireType, payload, _ ->
            if (wireType == 2) {
                when (fieldNumber) {
                    1 -> question = payload.toString(Charsets.UTF_8)
                    2 -> answer = payload.toString(Charsets.UTF_8)
                }
            }
        }
        return TemplateConfig(question = question, answer = answer)
    }

    private fun readFields(
        bytes: ByteArray,
        onField: (fieldNumber: Int, wireType: Int, payload: ByteArray, varintValue: Long) -> Unit,
    ) {
        var offset = 0
        fun readVarint(): Long {
            var value = 0L
            var shift = 0
            while (offset < bytes.size && shift < 64) {
                val next = bytes[offset++].toInt() and 0xff
                value = value or ((next and 0x7f).toLong() shl shift)
                if (next and 0x80 == 0) return value
                shift += 7
            }
            error("Malformed Anki protobuf varint")
        }

        while (offset < bytes.size) {
            val tag = readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 7L).toInt()
            when (wireType) {
                0 -> {
                    val v = readVarint()
                    onField(fieldNumber, wireType, ByteArray(0), v)
                }
                1 -> {
                    require(offset + 8 <= bytes.size) { "Malformed Anki protobuf fixed64" }
                    offset += 8
                }
                2 -> {
                    val length = readVarint().toInt()
                    require(length >= 0 && offset + length <= bytes.size) { "Malformed Anki protobuf bytes" }
                    val payload = bytes.copyOfRange(offset, offset + length)
                    offset += length
                    onField(fieldNumber, wireType, payload, 0L)
                }
                5 -> {
                    require(offset + 4 <= bytes.size) { "Malformed Anki protobuf fixed32" }
                    offset += 4
                }
                else -> error("Unsupported Anki protobuf wire type: $wireType")
            }
        }
    }
}
