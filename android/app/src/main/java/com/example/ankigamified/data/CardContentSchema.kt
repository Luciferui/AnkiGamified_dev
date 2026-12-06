package com.example.ankigamified.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

data class AnswerField(val id: String, val label: String, val answer: String)

/** Versioned builders for structured card content; legacy basic/cloze content stays unversioned. */
object CardContentSchema {
    const val VERSION = 1

    fun multipleFront(instruction: String, fields: List<AnswerField>): JsonObject = buildJsonObject {
        put("schema_version", VERSION)
        put("text", instruction.trim())
        put("html", instruction.trim().replace("\n", "<br>"))
        putJsonArray("fields") { fields.forEach { field -> add(buildJsonObject {
            put("id", field.id); put("label", field.label.trim())
        }) } }
        put("media", JsonArray(emptyList()))
    }

    fun multipleBack(fields: List<AnswerField>): JsonObject = buildJsonObject {
        put("schema_version", VERSION)
        put("text", fields.joinToString("\n") { "${it.label.trim()}: ${it.answer.trim()}" })
        put("html", fields.joinToString("<br>") { "<b>${escape(it.label.trim())}:</b> ${escape(it.answer.trim())}" })
        putJsonArray("answers") { fields.forEach { field -> add(buildJsonObject {
            put("field_id", field.id); put("answer", field.answer.trim())
        }) } }
        put("media", JsonArray(emptyList()))
    }

    fun textContent(value: String, media: List<String> = emptyList()): JsonObject = buildJsonObject {
        put("schema_version", VERSION)
        put("text", value.trim())
        put("html", value.trim().replace("\n", "<br>"))
        putJsonArray("media") { media.forEach { add(JsonPrimitive(it)) } }
    }

    fun multipleAnswers(front: JsonElement, back: JsonElement): List<Pair<String, String>> {
        val labels = (front as? JsonObject)?.get("fields") as? JsonArray ?: return emptyList()
        val answers = ((back as? JsonObject)?.get("answers") as? JsonArray).orEmpty()
            .mapNotNull { item -> (item as? JsonObject)?.let { obj ->
                val id = obj.stringValue("field_id") ?: return@let null
                id to (obj.stringValue("answer") ?: "")
            } }.toMap()
        return labels.mapNotNull { item -> (item as? JsonObject)?.let { obj ->
            val id = obj.stringValue("id") ?: return@let null
            (obj.stringValue("label") ?: id) to (answers[id] ?: return@let null)
        } }
    }

    fun isValidMultiple(instruction: String, fields: List<AnswerField>) =
        instruction.isNotBlank() && fields.size >= 2 && fields.all { it.label.isNotBlank() && it.answer.isNotBlank() } &&
            fields.map { it.id }.distinct().size == fields.size

    private fun JsonObject.stringValue(key: String) = (get(key) as? JsonPrimitive)?.content
    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
