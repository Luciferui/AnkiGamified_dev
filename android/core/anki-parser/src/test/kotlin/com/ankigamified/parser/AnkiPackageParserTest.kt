package com.ankigamified.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import com.github.luben.zstd.Zstd

class AnkiPackageParserTest {
    private val fixture get() = File(requireNotNull(System.getProperty("sample.deck.path")))

    @Test
    fun `imports basic cards and keeps useful formatting while removing active html`() {
        AnkiPackageParser().parse(fixture).use { deck ->
            val basic = deck.cards.filter { it.type == AnkiCardType.BASIC }
            assertEquals(2, basic.size)
            assertEquals("guid_basic_1", basic[0].noteGuid)
            assertEquals("Bonjour monde", basic[0].front.text)
            assertTrue(basic[0].front.html.contains("<b>Bonjour</b>"))
            assertTrue(basic[0].front.html.contains("<i>monde</i>"))
            assertFalse(basic[0].front.html.contains("<script"))
            assertFalse(basic[0].front.html.contains("onclick"))
            assertEquals(listOf("vocabulaire", "salut"), basic[0].tags)
            assertTrue(basic[0].back.text.contains("Bonjour monde"))
            assertTrue(basic[0].back.text.endsWith("Salut"))
            assertTrue(basic[1].back.text.contains("Image doublon"))
            assertTrue(basic[1].back.text.endsWith("Même hash SHA-256"))
        }
    }

    @Test
    fun `creates one structured card per cloze number`() {
        AnkiPackageParser().parse(fixture).use { deck ->
            val cloze = deck.cards.filter { it.type == AnkiCardType.CLOZE }
            assertEquals(2, cloze.size)
            assertEquals(1, cloze[0].front.cloze?.number)
            assertEquals("Japon", cloze[0].front.cloze?.answer)
            assertEquals("Pays", cloze[0].front.cloze?.hint)
            assertEquals("La capitale du [...] est Tokyo.", cloze[0].front.text)
            assertEquals(2, cloze[1].front.cloze?.number)
            assertEquals("Tokyo", cloze[1].front.cloze?.answer)
            assertTrue(cloze[1].front.html.contains("<b><span>[...]</span></b>"))
            assertTrue(cloze[0].back.text.contains("Japon"))
            assertTrue(cloze[0].back.text.contains("Asie de l'Est"))
            assertTrue(cloze[0].front.toJson().contains("\"cloze\":{\"number\":1"))
        }
    }

    @Test
    fun `resolves images and audio to deduplicated sha256 media references`() {
        AnkiPackageParser().parse(fixture).use { deck ->
            val first = deck.cards.single { it.noteGuid == "guid_basic_1" }
            val duplicate = deck.cards.single { it.noteGuid == "guid_basic_2" }
            val image = "070ce94179ebe926f7408fc847f6f4c64f78c2cdc8181019f3438712ea6de128.png"
            val audio = "3e7fdae75bde9c5c2b3548e36db4f94ffd2ec5788013b3b379a9415e6c609d71.mp3"
            assertEquals(listOf(image), first.front.media)
            assertEquals(listOf(image, audio), first.back.media)
            assertEquals(listOf(image), duplicate.front.media)
            assertTrue(first.front.html.contains("kind=\"image\""))
            assertTrue(first.back.html.contains("kind=\"audio\""))
            assertEquals(2, deck.media.size)
            deck.media.forEach { media ->
                assertEquals(media.sha256, sha256(media.path.toFile()))
                assertTrue(media.path.fileName.toString().startsWith(media.sha256))
                assertTrue(media.path.toFile().isFile)
            }
        }
    }

    @Test
    fun `closes and removes its isolated extraction directory`() {
        val deck = AnkiPackageParser().parse(fixture)
        val extractedMedia = deck.media.firstOrNull()?.path?.parent?.parent
        assertNotNull(extractedMedia)
        assertTrue(extractedMedia!!.toFile().exists())
        deck.close()
        assertFalse(extractedMedia.toFile().exists())
    }

    @Test
    fun `reads zstandard compressed collection anki21b`() {
        val compressedFixture = createCompressedFixture()
        try {
            AnkiPackageParser().parse(compressedFixture).use { deck ->
                assertEquals(4, deck.cards.size)
                assertEquals(2, deck.cards.count { it.type == AnkiCardType.CLOZE })
                assertEquals("guid_basic_1", deck.cards.first().noteGuid)
            }
        } finally {
            compressedFixture.delete()
        }
    }

    @Test
    fun `reads the modern collection and type answer template from a real Japanese package`() {
        val japaneseFixture = fixture.resolveSibling("Japonais.apkg")
        assertTrue("Japonais.apkg fixture not found", japaneseFixture.isFile)

        AnkiPackageParser().parse(japaneseFixture).use { deck ->
            assertEquals(178, deck.cards.size)
            assertFalse(deck.cards.first().front.text.contains("Merci de mettre à jour"))
            assertTrue(deck.cards.first().front.text.contains("毎日"))
            assertEquals("まいにち", deck.cards.first().front.typeAnswer)
            assertTrue(deck.cards.first().back.text.contains("まいにち"))
            assertTrue(deck.cards.first().front.css?.contains(".card") == true)
            assertTrue(deck.media.isEmpty())
        }
    }

    @Test
    fun `reads protobuf media manifest zstd media custom html css and ignores unused index field`() {
        val packageFile = kotlin.io.path.createTempFile("anki-modern-custom-", ".apkg").toFile()
        val sqliteFile = kotlin.io.path.createTempFile("anki-modern-db-", ".sqlite").toFile()
        try {
            val driver = androidx.sqlite.driver.bundled.BundledSQLiteDriver()
            val db = driver.open(sqliteFile.absolutePath)
            try {
                fun exec(sql: String) = db.prepare(sql).use { it.step() }
                exec("CREATE TABLE notetypes (id INTEGER PRIMARY KEY, name TEXT, config BLOB)")
                exec("CREATE TABLE fields (ntid INTEGER, ord INTEGER, name TEXT)")
                exec("CREATE TABLE templates (ntid INTEGER, ord INTEGER, name TEXT, config BLOB)")
                exec("CREATE TABLE decks (id INTEGER PRIMARY KEY, name TEXT)")
                exec("CREATE TABLE notes (id INTEGER PRIMARY KEY, guid TEXT, mid INTEGER, tags TEXT, flds TEXT)")
                exec("CREATE TABLE cards (nid INTEGER, ord INTEGER, did INTEGER)")

                fun pbBytes(fieldNum: Int, payload: ByteArray): ByteArray {
                    val out = java.io.ByteArrayOutputStream()
                    fun writeVarint(v: Int) {
                        var value = v
                        while (true) {
                            val b = value and 0x7f
                            value = value ushr 7
                            if (value == 0) { out.write(b); break } else out.write(b or 0x80)
                        }
                    }
                    writeVarint((fieldNum shl 3) or 2)
                    writeVarint(payload.size)
                    out.write(payload)
                    return out.toByteArray()
                }

                db.prepare("INSERT INTO notetypes VALUES (500, 'CustomJP', ?)").use {
                    it.bindBlob(1, pbBytes(3, ".card { font-size: 24px; } .kanji-box { color: #c62828; }".toByteArray()))
                    it.step()
                }
                listOf("Index", "Word", "Reading", "Meaning", "Notes").forEachIndexed { idx, name ->
                    exec("INSERT INTO fields VALUES (500, $idx, '$name')")
                }
                val qfmt1 = "<div class=\"kanji-box\">{{furigana:Word}}</div>{{#Notes}}{{hint:Notes}}{{/Notes}}<img src=\"kanji.png\">"
                val afmt1 = "{{FrontSide}}<hr id=\"answer\"><div class=\"meaning\">{{Meaning}}</div>{{type:Reading}}<div class=\"deck-tag\">{{Subdeck}}</div>"
                val qfmt2 = "<div class=\"meaning\">{{Meaning}}</div>"
                val afmt2 = "{{FrontSide}}<hr id=\"answer\">{{Word}}"
                db.prepare("INSERT INTO templates VALUES (500, 0, 'Card 1', ?)").use {
                    it.bindBlob(1, pbBytes(1, qfmt1.toByteArray()) + pbBytes(2, afmt1.toByteArray()))
                    it.step()
                }
                db.prepare("INSERT INTO templates VALUES (500, 1, 'Card 2', ?)").use {
                    it.bindBlob(1, pbBytes(1, qfmt2.toByteArray()) + pbBytes(2, afmt2.toByteArray()))
                    it.step()
                }
                exec("INSERT INTO decks VALUES (10, 'Japonais\u001fVocabulaire')")
                exec("INSERT INTO notes VALUES (1, 'guid_custom_1', 500, ' jlpt ', '42\u001f日本語[にほんご]\u001fにほんご\u001fJaponais\u001fIndice utile')")
                exec("INSERT INTO cards VALUES (1, 0, 10)")
                exec("INSERT INTO cards VALUES (1, 1, 10)")
            } finally {
                db.close()
            }

            fun pbEntry(name: String): ByteArray {
                val inner = name.toByteArray()
                val entry = byteArrayOf(0x0a, inner.size.toByte()) + inner
                return byteArrayOf(0x0a, entry.size.toByte()) + entry
            }

            ZipOutputStream(packageFile.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("collection.anki21b"))
                zip.write(Zstd.compress(sqliteFile.readBytes()))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("media"))
                zip.write(Zstd.compress(pbEntry("kanji.png")))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("0"))
                zip.write(Zstd.compress("fake-png-bytes".toByteArray()))
                zip.closeEntry()
            }

            AnkiPackageParser().parse(packageFile).use { deck ->
                assertEquals(2, deck.cards.size)
                val c1 = deck.cards[0]
                val c2 = deck.cards[1]
                assertEquals("guid_custom_1", c1.importGuid)
                assertEquals("guid_custom_1#card2", c2.importGuid)
                assertFalse(c1.front.text.contains("42"))
                assertTrue(c1.front.html.contains("<div class=\"kanji-box\"><ruby><rb>日本語</rb><rt>にほんご</rt></ruby></div>"))
                assertTrue(c1.front.html.contains("<details class=\"anki-hint\">"))
                assertTrue(c1.front.html.contains("kind=\"image\""))
                assertEquals(1, c1.front.media.size)
                assertTrue(c1.front.css?.contains(".kanji-box") == true)
                assertEquals("にほんご", c1.back.typeAnswer)
                assertTrue(c1.back.text.contains("Vocabulaire"))
                assertEquals("Japonais", c2.front.text)
                assertTrue(c2.back.text.contains("日本語"))
            }
        } finally {
            packageFile.delete()
            sqliteFile.delete()
        }
    }

    private fun createCompressedFixture(): File {
        val output = kotlin.io.path.createTempFile("anki-zstd-test-", ".apkg").toFile()
        ZipFile(fixture).use { input ->
            ZipOutputStream(output.outputStream().buffered()).use { zip ->
                input.entries().asSequence().forEach { entry ->
                    val name = if (entry.name == "collection.anki2") "collection.anki21b" else entry.name
                    zip.putNextEntry(ZipEntry(name))
                    val bytes = input.getInputStream(entry).use { it.readBytes() }
                    zip.write(if (entry.name == "collection.anki2") Zstd.compress(bytes) else bytes)
                    zip.closeEntry()
                }
            }
        }
        return output
    }

    private fun sha256(file: File): String = MessageDigest.getInstance("SHA-256")
        .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}
