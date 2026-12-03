package com.ankigamified.parser

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.github.luben.zstd.ZstdInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

class AnkiPackageParser(private val sqliteDriver: SQLiteDriver = BundledSQLiteDriver()) {
    fun parse(apkg: File, onProgress: (AnkiParseProgress) -> Unit = {}): AnkiPackage {
        require(apkg.isFile) { "Anki package does not exist: $apkg" }
        onProgress(AnkiParseProgress(AnkiParseStage.EXTRACTING, 0, 1))
        val temp = Files.createTempDirectory("anki-import-")
        try {
            ZipFile(apkg).use { zip ->
                val collectionEntry = sequenceOf("collection.anki21b", "collection.anki21", "collection.anki2")
                    .mapNotNull(zip::getEntry)
                    .firstOrNull() ?: error("Archive contains neither collection.anki2 nor collection.anki21b")
                val collectionFile = temp.resolve("collection.sqlite")
                zip.getInputStream(collectionEntry).use { raw ->
                    val buffered = BufferedInputStream(raw)
                    buffered.mark(4)
                    val prefix = ByteArray(4)
                    var prefixLength = 0
                    while (prefixLength < prefix.size) {
                        val read = buffered.read(prefix, prefixLength, prefix.size - prefixLength)
                        if (read < 0) break
                        prefixLength += read
                    }
                    buffered.reset()
                    val decoded = if (prefixLength == 4 && AnkiBinary.isZstandardFrame(prefix)) {
                        ZstdInputStream(buffered)
                    } else {
                        buffered
                    }
                    decoded.use { input -> Files.copy(input, collectionFile) }
                }

                val mediaByName = extractMedia(zip, temp, onProgress)
                val database = sqliteDriver.open(collectionFile.toAbsolutePath().toString())
                val cards = try {
                    readCards(database, mediaByName)
                } finally {
                    database.close()
                }
                return AnkiPackage(
                    cards = cards,
                    media = mediaByName.values.distinctBy { it.reference }.sortedBy { it.reference },
                    temporaryDirectory = temp,
                )
            }
        } catch (error: Throwable) {
            temp.toFile().deleteRecursively()
            throw error
        }
    }

    private fun extractMedia(
        zip: ZipFile,
        temp: Path,
        onProgress: (AnkiParseProgress) -> Unit,
    ): Map<String, ExtractedMedia> {
        val mediaEntry = zip.getEntry("media") ?: return emptyMap()
        val rawManifest = zip.getInputStream(mediaEntry).use(InputStream::readBytes)
        val decodedManifest = AnkiBinary.maybeDecompressZstd(rawManifest)
        val manifestText = decodedManifest.toString(Charsets.UTF_8).trim()
        val mapping: Map<String, String> = when {
            decodedManifest.isEmpty() || manifestText.isBlank() -> emptyMap()
            manifestText.startsWith("{") -> {
                Json.parseToJsonElement(manifestText).jsonObject.mapValues { it.value.jsonPrimitive.content }
            }
            else -> AnkiProtobuf.decodeMediaManifest(decodedManifest)
        }

        val result = linkedMapOf<String, ExtractedMedia>()
        val byReference = linkedMapOf<String, ExtractedMedia>()
        onProgress(AnkiParseProgress(AnkiParseStage.DEDUPLICATING_MEDIA, 0, mapping.size))
        mapping.toSortedMap(compareBy { it.toLongOrNull() ?: Long.MAX_VALUE }).entries.forEachIndexed { index, (number, originalName) ->
            val name = AnkiTemplateRenderer.normalizeMediaName(originalName)
            if (name.isBlank()) return@forEachIndexed
            val entry = zip.getEntry(number) ?: return@forEachIndexed
            val rawBytes = zip.getInputStream(entry).use(InputStream::readBytes)
            val bytes = AnkiBinary.maybeDecompressZstd(rawBytes)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val ext = name.substringAfterLast('.', "bin")
                .lowercase(Locale.ROOT)
                .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
            val reference = "$digest.$ext"
            val media = byReference.getOrPut(reference) {
                val output = temp.resolve("media").resolve(reference)
                Files.createDirectories(output.parent)
                if (!Files.exists(output)) Files.write(output, bytes)
                ExtractedMedia(digest, name, ext, output)
            }
            result[name] = media
            result[name.lowercase(Locale.ROOT)] = media
            onProgress(AnkiParseProgress(AnkiParseStage.DEDUPLICATING_MEDIA, index + 1, mapping.size))
        }
        return result
    }

    private fun readCards(
        db: SQLiteConnection,
        mediaByName: Map<String, ExtractedMedia>,
    ): List<AnkiCard> {
        val models = readModels(db)
        val decks = readDecks(db)
        val notes = mutableListOf<Note>()
        db.prepare("SELECT id, guid, mid, tags, flds FROM notes ORDER BY id").use { statement ->
            while (statement.step()) {
                notes += Note(
                    id = statement.getLong(0),
                    guid = statement.getText(1),
                    modelId = statement.getLong(2),
                    tags = statement.getText(3),
                    fields = statement.getText(4),
                )
            }
        }
        val slotsByNote = mutableMapOf<Long, MutableList<CardSlot>>()
        val hasDeckId = "did" in columns(db, "cards")
        val cardQuery = if (hasDeckId) {
            "SELECT nid, ord, did FROM cards ORDER BY nid, ord"
        } else {
            "SELECT nid, ord, 0 FROM cards ORDER BY nid, ord"
        }
        db.prepare(cardQuery).use { statement ->
            while (statement.step()) {
                slotsByNote.getOrPut(statement.getLong(0)) { mutableListOf() } +=
                    CardSlot(ord = statement.getInt(1), deckId = statement.getLong(2))
            }
        }

        return notes.flatMap { note ->
            val rawFields = note.fields.split('\u001f')
            val sanitizedFields = rawFields.map(AnkiTemplateRenderer::sanitizeFieldValue)
            val model = models[note.modelId] ?: Model(
                name = "Basic",
                cloze = false,
                css = "",
                fields = sanitizedFields.indices.map { "Field${it + 1}" },
                templates = emptyMap(),
            )
            val fieldValues = buildMap {
                sanitizedFields.forEachIndexed { index, value -> put("Field${index + 1}", value) }
                model.fields.forEachIndexed { index, name -> sanitizedFields.getOrNull(index)?.let { put(name, it) } }
            }
            val tags = note.tags.trim().split(Regex("\\s+")).filter(String::isNotBlank).distinct()
            val clozeMatches = sanitizedFields.flatMap { AnkiTemplateRenderer.CLOZE.findAll(it).toList() }
            val slots = slotsByNote[note.id].orEmpty()

            if (clozeMatches.isNotEmpty() || model.cloze) {
                val grouped = clozeMatches.groupBy { it.groupValues[1].toInt() }
                if (grouped.isEmpty()) return@flatMap emptyList()
                val sortedNumbers = grouped.keys.sorted()
                val targetSlots = slots.ifEmpty { sortedNumbers.indices.map { CardSlot(it, 0L) } }
                val template = model.templates[0] ?: model.templates.values.firstOrNull()
                    ?: CardTemplate(
                        ordinal = 0,
                        name = "Cloze",
                        questionFormat = "{{cloze:${model.fields.firstOrNull() ?: "Field1"}}}",
                        answerFormat = "{{cloze:${model.fields.firstOrNull() ?: "Field1"}}}",
                    )
                targetSlots.mapNotNull { slot ->
                    val number = if ((slot.ord + 1) in grouped) slot.ord + 1 else sortedNumbers.getOrNull(slot.ord)
                    number ?: return@mapNotNull null
                    val match = grouped.getValue(number).first()
                    val deckName = decks[slot.deckId].orEmpty()
                    val frontContext = TemplateRenderContext(
                        modelName = model.name,
                        templateName = template.name,
                        deckName = deckName,
                        fields = fieldValues,
                        tags = tags,
                        isAnswer = false,
                        clozeNumber = number,
                    )
                    val frontRender = AnkiTemplateRenderer.render(template.questionFormat, model.css, frontContext, mediaByName)
                    val front = frontRender.content.copy(
                        cloze = ClozeDetails(
                            number = number,
                            answer = AnkiTemplateRenderer.htmlText(match.groupValues[2]),
                            hint = match.groupValues[3].ifBlank { null }?.let(AnkiTemplateRenderer::htmlText),
                        ),
                    )
                    val backContext = frontContext.copy(frontSideHtml = frontRender.rawHtml, isAnswer = true)
                    val backRender = AnkiTemplateRenderer.render(template.answerFormat, model.css, backContext, mediaByName)
                    AnkiCard(note.guid, AnkiCardType.CLOZE, front, backRender.content, tags, slot.ord)
                }
            } else {
                val hasExplicitSlots = slots.isNotEmpty()
                val targetSlots = slots.ifEmpty {
                    model.templates.keys.sorted().ifEmpty { listOf(0) }.map { CardSlot(it, 0L) }
                }
                targetSlots.mapNotNull { slot ->
                    val fallbackFront = "{{${model.fields.getOrElse(0) { "Field1" }}}}"
                    val fallbackBack = if (model.fields.size > 1) {
                        model.fields.drop(1).joinToString("<br>") { "{{$it}}" }
                    } else {
                        "{{Field2}}"
                    }
                    val template = model.templates[slot.ord]
                        ?: model.templates.values.sortedBy { it.ordinal }.getOrNull(slot.ord)
                        ?: CardTemplate(slot.ord, "Card ${slot.ord + 1}", fallbackFront, fallbackBack)
                    val deckName = decks[slot.deckId].orEmpty()
                    val frontContext = TemplateRenderContext(
                        modelName = model.name,
                        templateName = template.name,
                        deckName = deckName,
                        fields = fieldValues,
                        tags = tags,
                        isAnswer = false,
                    )
                    val frontRender = AnkiTemplateRenderer.render(template.questionFormat, model.css, frontContext, mediaByName)
                    if (!hasExplicitSlots && frontRender.content.text.isBlank() && frontRender.content.media.isEmpty()) {
                        return@mapNotNull null
                    }
                    val backContext = frontContext.copy(frontSideHtml = frontRender.rawHtml, isAnswer = true)
                    val backRender = AnkiTemplateRenderer.render(template.answerFormat, model.css, backContext, mediaByName)
                    val backContent = if (backRender.content.typeAnswer != null) {
                        backRender.content
                    } else {
                        backRender.content.copy(typeAnswer = frontRender.content.typeAnswer)
                    }
                    AnkiCard(note.guid, AnkiCardType.BASIC, frontRender.content, backContent, tags, slot.ord)
                }
            }
        }
    }

    private fun readDecks(db: SQLiteConnection): Map<Long, String> {
        if (tableExists(db, "decks")) {
            return buildMap {
                db.prepare("SELECT id, name FROM decks NOT INDEXED").use { st ->
                    while (st.step()) {
                        put(st.getLong(0), st.getText(1).replace("\u001f", "::"))
                    }
                }
            }
        }
        if (tableExists(db, "col") && "decks" in columns(db, "col")) {
            val raw = db.prepare("SELECT decks FROM col LIMIT 1").use { if (it.step()) it.getText(0) else "{}" }
            if (raw.isBlank()) return emptyMap()
            return runCatching {
                Json.parseToJsonElement(raw).jsonObject.mapNotNull { (id, value) ->
                    val name = value.jsonObject["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    id.toLongOrNull()?.let { it to name.replace("\u001f", "::") }
                }.toMap()
            }.getOrDefault(emptyMap())
        }
        return emptyMap()
    }

    private fun readModels(db: SQLiteConnection): Map<Long, Model> {
        if (tableExists(db, "notetypes") && tableExists(db, "fields") && tableExists(db, "templates")) {
            return readNormalizedModels(db)
        }
        val json = when {
            tableExists(db, "models") -> readModelTable(db, "models")
            tableExists(db, "col") -> {
                val col = columns(db, "col")
                val field = listOf("models", "notetypes").firstOrNull(col::contains) ?: return emptyMap()
                db.prepare("SELECT $field FROM col LIMIT 1").use { if (it.step()) it.getText(0) else "{}" }
            }
            else -> return emptyMap()
        }
        if (json.isBlank()) return emptyMap()
        return runCatching { ModelJsonReader(json).readModels() }.getOrDefault(emptyMap())
    }

    private fun readNormalizedModels(db: SQLiteConnection): Map<Long, Model> {
        val hasConfig = "config" in columns(db, "notetypes")
        val notetypes = mutableMapOf<Long, Pair<String, AnkiProtobuf.NotetypeConfig>>()
        val query = if (hasConfig) "SELECT id, name, config FROM notetypes NOT INDEXED" else "SELECT id, name FROM notetypes NOT INDEXED"
        db.prepare(query).use { statement ->
            while (statement.step()) {
                val cfg = if (hasConfig) {
                    runCatching { AnkiProtobuf.decodeNotetypeConfig(statement.getBlob(2)) }
                        .getOrDefault(AnkiProtobuf.NotetypeConfig(isCloze = false, css = ""))
                } else {
                    AnkiProtobuf.NotetypeConfig(isCloze = false, css = "")
                }
                notetypes[statement.getLong(0)] = statement.getText(1) to cfg
            }
        }
        val fields = mutableMapOf<Long, MutableList<Pair<Int, String>>>()
        db.prepare("SELECT ntid, ord, name FROM fields NOT INDEXED").use { statement ->
            while (statement.step()) {
                fields.getOrPut(statement.getLong(0)) { mutableListOf() } += statement.getInt(1) to statement.getText(2)
            }
        }
        val templates = mutableMapOf<Long, MutableMap<Int, CardTemplate>>()
        db.prepare("SELECT ntid, ord, name, config FROM templates NOT INDEXED").use { statement ->
            while (statement.step()) {
                val decoded = AnkiProtobuf.decodeTemplateConfig(statement.getBlob(3))
                val modelId = statement.getLong(0)
                val ordinal = statement.getInt(1)
                templates.getOrPut(modelId) { linkedMapOf() }[ordinal] = CardTemplate(
                    ordinal = ordinal,
                    name = statement.getText(2),
                    questionFormat = decoded.question,
                    answerFormat = decoded.answer,
                )
            }
        }
        return notetypes.mapValues { (id, info) ->
            val (name, config) = info
            val modelTemplates = templates[id].orEmpty().toSortedMap()
            Model(
                name = name,
                cloze = config.isCloze ||
                    name.contains("cloze", ignoreCase = true) ||
                    modelTemplates.values.any { it.questionFormat.contains("{{cloze:", ignoreCase = true) },
                css = config.css,
                fields = fields[id].orEmpty().sortedBy { it.first }.map { it.second },
                templates = modelTemplates,
            )
        }
    }

    private fun readModelTable(db: SQLiteConnection, table: String): String {
        val cols = columns(db, table)
        val jsonColumn = listOf("json", "data", "config").firstOrNull(cols::contains)
        val idColumn = listOf("id", "mid").firstOrNull(cols::contains)
        val typeColumn = listOf("type", "kind").firstOrNull(cols::contains)
        return if (jsonColumn != null && idColumn != null) {
            buildString {
                append('{')
                db.prepare("SELECT $idColumn, $jsonColumn FROM $table").use { st ->
                    var first = true
                    while (st.step()) {
                        if (!first) append(',')
                        first = false
                        append(jsonString(st.getLong(0).toString())).append(':').append(st.getText(1))
                    }
                }
                append('}')
            }
        } else if (idColumn != null && typeColumn != null) {
            val nameColumn = if ("name" in cols) "name" else "''"
            buildString {
                append('{')
                db.prepare("SELECT $idColumn, $typeColumn, $nameColumn FROM $table").use { st ->
                    var first = true
                    while (st.step()) {
                        if (!first) append(',')
                        first = false
                        append(jsonString(st.getLong(0).toString()))
                            .append(":{\"type\":${st.getText(1)},\"name\":${jsonString(st.getText(2))}}")
                    }
                }
                append('}')
            }
        } else "{}"
    }

    private fun tableExists(db: SQLiteConnection, table: String): Boolean =
        db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?").use { st ->
            st.bindText(1, table)
            st.step()
        }

    private fun columns(db: SQLiteConnection, table: String): Set<String> =
        db.prepare("PRAGMA table_info($table)").use { st ->
            buildSet { while (st.step()) add(st.getText(1)) }
        }

    private data class Note(val id: Long, val guid: String, val modelId: Long, val tags: String, val fields: String)
    private data class CardSlot(val ord: Int, val deckId: Long)
    private data class CardTemplate(val ordinal: Int, val name: String, val questionFormat: String, val answerFormat: String)
    private data class Model(
        val name: String,
        val cloze: Boolean,
        val css: String,
        val fields: List<String>,
        val templates: Map<Int, CardTemplate>,
    )

    private class ModelJsonReader(private val source: String) {
        fun readModels(): Map<Long, Model> {
            val root = Json.parseToJsonElement(source).jsonObject
            return root.mapNotNull { (id, value) ->
                val obj = value.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content?.toIntOrNull()
                val name = obj["name"]?.jsonPrimitive?.content.orEmpty()
                val css = obj["css"]?.jsonPrimitive?.content.orEmpty()
                val fields = obj["flds"]?.jsonArray?.mapIndexedNotNull { index, field ->
                    val fieldObj = field.jsonObject
                    val ordinal = fieldObj["ord"]?.jsonPrimitive?.content?.toIntOrNull() ?: index
                    ordinal to fieldObj["name"]?.jsonPrimitive?.content.orEmpty()
                }?.sortedBy { it.first }?.map { it.second }.orEmpty()
                val templates = obj["tmpls"]?.jsonArray?.mapIndexedNotNull { index, template ->
                    val templateObj = template.jsonObject
                    val ordinal = templateObj["ord"]?.jsonPrimitive?.content?.toIntOrNull() ?: index
                    ordinal to CardTemplate(
                        ordinal = ordinal,
                        name = templateObj["name"]?.jsonPrimitive?.content.orEmpty(),
                        questionFormat = templateObj["qfmt"]?.jsonPrimitive?.content.orEmpty(),
                        answerFormat = templateObj["afmt"]?.jsonPrimitive?.content.orEmpty(),
                    )
                }?.toMap().orEmpty()
                id.toLongOrNull()?.let {
                    it to Model(
                        name = name,
                        cloze = type == 1 || name.contains("cloze", ignoreCase = true) ||
                            templates.values.any { template -> template.questionFormat.contains("{{cloze:", true) },
                        css = css,
                        fields = fields,
                        templates = templates,
                    )
                }
            }.toMap()
        }
    }
}
