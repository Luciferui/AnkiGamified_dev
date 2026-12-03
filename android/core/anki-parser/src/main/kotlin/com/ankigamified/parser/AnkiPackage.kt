package com.ankigamified.parser

import java.io.Closeable
import java.nio.file.Path

enum class AnkiCardType { BASIC, CLOZE }
enum class AnkiParseStage { EXTRACTING, DEDUPLICATING_MEDIA }
data class AnkiParseProgress(val stage: AnkiParseStage, val current: Int = 0, val total: Int = 0)

data class ClozeDetails(
    val number: Int,
    val answer: String,
    val hint: String?,
)

data class CardContent(
    val text: String,
    val html: String,
    val media: List<String>,
    val cloze: ClozeDetails? = null,
    val typeAnswer: String? = null,
    val css: String? = null,
)

data class AnkiCard(
    val noteGuid: String,
    val type: AnkiCardType,
    val front: CardContent,
    val back: CardContent,
    val tags: List<String>,
    val cardOrdinal: Int = 0,
)

/** Stable identity for one generated Anki card, including reversed/template cards. */
val AnkiCard.importGuid: String
    get() = when {
        type == AnkiCardType.CLOZE && front.cloze != null -> "$noteGuid#c${front.cloze.number}"
        cardOrdinal > 0 -> "$noteGuid#card${cardOrdinal + 1}"
        else -> noteGuid
    }

data class ExtractedMedia(
    val sha256: String,
    val fileName: String,
    val extension: String,
    val path: Path,
) {
    val reference: String get() = "$sha256.$extension"
}

/** Owns the isolated extraction directory. Close it once media files are no longer needed. */
class AnkiPackage internal constructor(
    val cards: List<AnkiCard>,
    val media: List<ExtractedMedia>,
    private val temporaryDirectory: Path,
) : Closeable {
    override fun close() {
        temporaryDirectory.toFile().deleteRecursively()
    }
}

/** A JSON view compatible with the card content shape documented in API_CONTRACT.md. */
fun CardContent.toJson(): String = buildString {
    append("{\"text\":${jsonString(text)},\"html\":${jsonString(html)},\"media\":[")
    append(media.joinToString(",") { jsonString(it) })
    append(']')
    cloze?.let {
        append(",\"cloze\":{\"number\":${it.number},\"answer\":${jsonString(it.answer)}")
        it.hint?.let { hint -> append(",\"hint\":${jsonString(hint)}") }
        append('}')
    }
    typeAnswer?.let { append(",\"type_answer\":${jsonString(it)}") }
    css?.takeIf { it.isNotBlank() }?.let { append(",\"css\":${jsonString(it)}") }
    append('}')
}

internal fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000c' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
    append('"')
}
