package com.ankigamified.parser

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.SQLiteDriver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.safety.Safelist
import com.github.luben.zstd.ZstdInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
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
                val collectionEntry = sequenceOf("collection.anki2", "collection.anki21b")
                    .mapNotNull(zip::getEntry)
                    .firstOrNull() ?: error("Archive contains neither collection.anki2 nor collection.anki21b")
                val collectionFile = temp.resolve("collection.anki2")
                zip.getInputStream(collectionEntry).use { raw ->
                    val decoded = if (collectionEntry.name.endsWith(".anki21b")) ZstdInputStream(BufferedInputStream(raw)) else raw
                    decoded.use { input -> Files.copy(input, collectionFile) }
                }

                val mediaByName = extractMedia(zip, temp, onProgress)
                val mediaByReference = mediaByName.values.associateBy { it.fileName }
                val database = sqliteDriver.open(collectionFile.toAbsolutePath().toString())
                val cards = try {
                    readCards(database, mediaByReference)
                } finally {
                    database.close()
                }
                return AnkiPackage(cards, mediaByName.values.distinctBy { it.reference }.sortedBy { it.reference }, temp)
            }
        } catch (error: Throwable) {
            temp.toFile().deleteRecursively()
            throw error
        }
    }

    private fun extractMedia(zip: ZipFile, temp: Path, onProgress: (AnkiParseProgress) -> Unit): Map<String, ExtractedMedia> {
        val mediaEntry = zip.getEntry("media") ?: return emptyMap()
        val manifestBytes = zip.getInputStream(mediaEntry).use(InputStream::readBytes)
        val manifestText = ByteArrayInputStream(manifestBytes).let { raw ->
            val decoded = if (isZstandardFrame(manifestBytes)) ZstdInputStream(BufferedInputStream(raw)) else raw
            decoded.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val mapping = if (manifestText.isBlank()) emptyMap() else {
            Json.parseToJsonElement(manifestText).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }
        val result = linkedMapOf<String, ExtractedMedia>()
        onProgress(AnkiParseProgress(AnkiParseStage.DEDUPLICATING_MEDIA, 0, mapping.size))
        mapping.toSortedMap(compareBy { it.toLongOrNull() ?: Long.MAX_VALUE }).entries.forEachIndexed { index, (number, originalName) ->
            val name = originalName.substringAfterLast('/').substringAfterLast('\\')
            val entry = zip.getEntry(number) ?: return@forEachIndexed
            val bytes = zip.getInputStream(entry).use(InputStream::readBytes)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val ext = name.substringAfterLast('.', "bin").lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
            val outputName = "$digest.$ext"
            val output = temp.resolve("media").resolve(outputName)
            Files.createDirectories(output.parent)
            if (!Files.exists(output)) Files.write(output, bytes)
            result[name] = ExtractedMedia(digest, name, ext, output)
            onProgress(AnkiParseProgress(AnkiParseStage.DEDUPLICATING_MEDIA, index + 1, mapping.size))
        }
        return result
    }

    private fun readCards(
        db: androidx.sqlite.SQLiteConnection,
        mediaByName: Map<String, ExtractedMedia>,
    ): List<AnkiCard> {
        val models = readModels(db)
        val notes = mutableListOf<Note>()
        db.prepare("SELECT id, guid, mid, tags, flds FROM notes ORDER BY id").use { statement ->
            while (statement.step()) {
                notes += Note(statement.getLong(0), statement.getText(1), statement.getLong(2), statement.getText(3), statement.getText(4))
            }
        }
        val ordsByNote = mutableMapOf<Long, MutableList<Int>>()
        db.prepare("SELECT nid, ord FROM cards ORDER BY nid, ord").use { statement ->
            while (statement.step()) ordsByNote.getOrPut(statement.getLong(0)) { mutableListOf() } += statement.getInt(1)
        }

        return notes.flatMap { note ->
            val fields = note.fields.split('\u001f')
            val model = models[note.modelId]
            val isCloze = model?.cloze == true || fields.any { CLOZE.containsMatchIn(it) }
            val tags = note.tags.trim().split(Regex("\\s+")).filter(String::isNotBlank).distinct()
            if (!isCloze) {
                val front = fields.getOrElse(0) { "" }.normalize(mediaByName)
                val back = fields.drop(1).joinToString("<br>") { it }.normalize(mediaByName)
                listOf(AnkiCard(note.guid, AnkiCardType.BASIC, front, back, tags))
            } else {
                val source = fields.firstOrNull().orEmpty()
                val matches = CLOZE.findAll(source).toList()
                val grouped = matches.groupBy { it.groupValues[1].toInt() }
                val available = ordsByNote[note.id].orEmpty()
                val numbers = grouped.keys.sorted()
                val selected = if (available.isEmpty()) numbers else numbers.filterIndexed { index, _ -> available.contains(index) }
                selected.mapIndexed { index, number ->
                    val details = grouped.getValue(number).first()
                    val answer = details.groupValues[2]
                    val hint = details.groupValues[3].ifBlank { null }
                    val promptHtml = CLOZE.replace(source) { match ->
                        if (match.groupValues[1].toInt() == number) "<span class=\"cloze\">[...]</span>" else match.groupValues[2]
                    }
                    val front = promptHtml.normalize(mediaByName).copy(cloze = ClozeDetails(number, htmlText(answer), hint?.let(::htmlText)))
                    val extra = fields.drop(1).joinToString("<br>") { it }
                    val answerHtml = ("<div class=\"cloze-answer\">${answer}</div>" + if (extra.isBlank()) "" else "<br>$extra").normalize(mediaByName)
                    AnkiCard(note.guid, AnkiCardType.CLOZE, front, answerHtml, tags)
                }
            }
        }
    }

    private fun readModels(db: androidx.sqlite.SQLiteConnection): Map<Long, Model> {
        val json = when {
            tableExists(db, "models") -> readModelTable(db, "models")
            tableExists(db, "notetypes") -> readModelTable(db, "notetypes")
            tableExists(db, "col") -> {
                val col = columns(db, "col")
                val field = listOf("models", "notetypes").firstOrNull(col::contains) ?: return emptyMap()
                db.prepare("SELECT $field FROM col LIMIT 1").use { if (it.step()) it.getText(0) else "{}" }
            }
            else -> return emptyMap()
        }
        return runCatching { ModelJsonReader(json).readModels() }.getOrDefault(emptyMap())
    }

    private fun readModelTable(db: androidx.sqlite.SQLiteConnection, table: String): String {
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

    private fun tableExists(db: androidx.sqlite.SQLiteConnection, table: String): Boolean =
        db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?").use { st ->
            st.bindText(1, table)
            st.step()
        }

    private fun columns(db: androidx.sqlite.SQLiteConnection, table: String): Set<String> =
        db.prepare("PRAGMA table_info($table)").use { st ->
            buildSet { while (st.step()) add(st.getText(1)) }
        }

    private data class Note(val id: Long, val guid: String, val modelId: Long, val tags: String, val fields: String)
    private data class Model(val cloze: Boolean)

    private fun String.normalize(mediaByName: Map<String, ExtractedMedia>): CardContent {
        val document = Jsoup.parseBodyFragment(this)
        document.select("script,style,iframe,object,embed").remove()
        document.body().select("*").forEach { element ->
            element.attributes().asList().map { it.key }.filter { it.startsWith("on", true) }.forEach(element::removeAttr)
        }
        document.select("img[src]").forEach { img -> replaceWithMedia(img, img.attr("src"), "image", mediaByName) }
        var html = document.body().html()
        val audioRefs = mutableListOf<String>()
        html = SOUND.replace(html) { match ->
            val name = match.groupValues[1]
            val media = mediaByName[name]
            if (media == null) "" else {
                audioRefs += media.reference
                "<anki-media src=\"${media.reference}\" kind=\"audio\"></anki-media>"
            }
        }
        val safe = Jsoup.clean(html, Safelist.relaxed().addTags("anki-media").addAttributes("anki-media", "src", "kind").addTags("div", "span", "table", "tbody", "tr", "td", "th"))
        val mediaRefs = (Regex("<anki-media[^>]*src=\"([^\"]+)\"[^>]*>").findAll(safe).map { it.groupValues[1] } + audioRefs.asSequence()).distinct().toList()
        return CardContent(htmlText(safe), safe, mediaRefs)
    }

    private fun replaceWithMedia(img: Element, source: String, kind: String, mediaByName: Map<String, ExtractedMedia>) {
        val media = mediaByName[source.substringAfterLast('/')] ?: return img.remove()
        img.after("<anki-media src=\"${media.reference}\" kind=\"$kind\"></anki-media>")
        img.remove()
    }

    private fun htmlText(html: String): String = Jsoup.parseBodyFragment(html).body().wholeText()
        .replace('\u00a0', ' ').replace(Regex("[\\t ]+"), " ").trim()

    private class ModelJsonReader(private val source: String) {
        fun readModels(): Map<Long, Model> {
            val root = Json.parseToJsonElement(source).jsonObject
            return root.mapNotNull { (id, value) ->
                val obj = value.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content?.toIntOrNull()
                val name = obj["name"]?.jsonPrimitive?.content.orEmpty()
                id.toLongOrNull()?.let { it to Model(type == 1 || name.contains("cloze", ignoreCase = true)) }
            }.toMap()
        }
    }

    private companion object {
        val CLOZE = Regex("\\{\\{c(\\d+)::(.*?)(?:::(.*?))?}}", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val SOUND = Regex("\\[sound:([^]]+)]", RegexOption.IGNORE_CASE)
    }

    private fun isZstandardFrame(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x28.toByte() && bytes[1] == 0xB5.toByte() &&
            bytes[2] == 0x2F.toByte() && bytes[3] == 0xFD.toByte()
}
