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
            assertEquals("Salut", basic[0].back.text)
            assertEquals("Même hash SHA-256", basic[1].back.text)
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
            assertEquals(listOf(audio), first.back.media)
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
    fun `reads a real package with a zstandard compressed empty media manifest`() {
        val japaneseFixture = fixture.resolveSibling("Japonais.apkg")
        assertTrue("Japonais.apkg fixture not found", japaneseFixture.isFile)

        AnkiPackageParser().parse(japaneseFixture).use { deck ->
            assertTrue(deck.cards.isNotEmpty())
            assertTrue(deck.media.isEmpty())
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
