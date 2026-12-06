package com.example.ankigamified.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardContentSchemaTest {
    @Test fun multipleContentKeepsAnswersInTheBackAndPreservesFieldOrder() {
        val fields = listOf(AnswerField("city", "Ville", "Paris"), AnswerField("country", "Pays", "France"))
        val front = CardContentSchema.multipleFront("Répondez", fields)
        val back = CardContentSchema.multipleBack(fields)

        assertEquals(1, front["schema_version"]?.toString()?.toInt())
        assertFalse(front.toString().contains("Paris"))
        assertFalse(front.toString().contains("France"))
        assertEquals(listOf("Ville" to "Paris", "Pays" to "France"), CardContentSchema.multipleAnswers(front, back))
        assertTrue(back.toString().contains("\"field_id\":\"city\""))
    }

    @Test fun multipleValidationRequiresTwoCompleteUniqueFieldsAndAnInstruction() {
        assertFalse(CardContentSchema.isValidMultiple("Consigne", listOf(AnswerField("a", "A", "1"))))
        assertFalse(CardContentSchema.isValidMultiple("Consigne", listOf(AnswerField("a", "A", "1"), AnswerField("b", "", "2"))))
        assertFalse(CardContentSchema.isValidMultiple("", listOf(AnswerField("a", "A", "1"), AnswerField("b", "B", "2"))))
        assertTrue(CardContentSchema.isValidMultiple("Consigne", listOf(AnswerField("a", "A", "1"), AnswerField("b", "B", "2"))))
    }

    @Test fun newTextContentStoresReferenceMediaAndVersion() {
        val content = CardContentSchema.textContent("Consigne", listOf("a".repeat(64) + ".mp3"))
        assertEquals("1", content["schema_version"]?.toString())
        assertTrue(content.toString().contains(".mp3"))
    }
}
