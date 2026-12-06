package com.example.ankigamified.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.example.ankigamified.domain.fsrs.MemoryState
import com.example.ankigamified.domain.fsrs.ReviewRating
import com.example.ankigamified.data.AnswerField
import com.example.ankigamified.ui.screens.CardEditorScreen
import com.example.ankigamified.ui.screens.CardHtmlDocumentBuilder
import com.example.ankigamified.ui.screens.ReviewScreen
import com.example.ankigamified.ui.viewmodel.CardEditorUiEvent
import com.example.ankigamified.ui.viewmodel.CardEditorUiState
import com.example.ankigamified.ui.viewmodel.ReviewCardUi
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReviewAndEditorUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun noDueCardsOffersAdvanceReviewWhenTheDeckHasCards() {
        val state = ReviewUiState(deckId = "deck", totalCards = 0, availableCards = 3)
        var startedEarly = false
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { if (it == ReviewUiEvent.ReviewEarly) startedEarly = true })
            }
        }

        compose.onNodeWithText("Aucune carte n'est due aujourd'hui").assertIsDisplayed()
        compose.onNodeWithText("Réviser en avance").assertIsDisplayed().performClick()
        assertTrue(startedEarly)
    }

    @Test fun emptyDeckExplainsThatThereAreNoCardsToReview() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(ReviewUiState(deckId = "deck"), onEvent = {})
            }
        }

        compose.onNodeWithText("Ce paquet est vide").assertIsDisplayed()
        compose.onNodeWithText("Réviser en avance").assertDoesNotExist()
        assertFalse(ReviewUiState(deckId = "deck").earlyReviewMode)
    }

    @Test fun reviewFlipGoodIncrementsComboAndXpThenShowsNextCard() {
        val first = sampleCard("one", "Question one", "Answer one")
        val second = sampleCard("two", "Question two", "Answer two")
        var state by mutableStateOf(
            ReviewUiState(
                deckId = "deck", cards = listOf(first, second), totalCards = 2,
                intervalLabels = mapOf(ReviewRating.GOOD to "4 j", ReviewRating.AGAIN to "10 min", ReviewRating.HARD to "1 j", ReviewRating.EASY to "12 j"),
            ),
        )
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { event ->
                    state = when (event) {
                        ReviewUiEvent.Flip -> state.copy(showingAnswer = true)
                        is ReviewUiEvent.Rate -> state.copy(cards = state.cards.drop(1), combo = state.combo + 1, xp = state.xp + 25, showingAnswer = false, intervalLabels = emptyMap())
                        else -> state
                    }
                })
            }
        }
        compose.onNodeWithText("Afficher la réponse").assertIsDisplayed()
        compose.onNodeWithText("Afficher la réponse").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertTrue(state.showingAnswer)
        compose.onNodeWithText("Bien", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Bien", substring = true).performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()

        assertEquals(1, state.combo)
        assertEquals(25, state.xp)
        compose.onNodeWithText("⚡ 25 XP").assertIsDisplayed()
        assertEquals("Question two", state.cards.first().frontText)
    }

    @Test fun typedAnswerCardAcceptsPlainTextAndShowsExactMatchOnReveal() {
        val card = sampleCard("typed", "毎日", "毎日\nまいにち").copy(typeAnswer = "まいにち")
        var state by mutableStateOf(ReviewUiState(deckId = "deck", cards = listOf(card), totalCards = 1))
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { if (it == ReviewUiEvent.Flip) state = state.copy(showingAnswer = true) })
            }
        }

        compose.onNodeWithText("Votre réponse en texte plein").assertIsDisplayed().performTextInput("まいにち")
        compose.onNodeWithText("Afficher la réponse").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()

        compose.onNodeWithText("Réponse exacte").assertIsDisplayed()
    }

    @Test fun collaborativeEditorEmitsSavedCardAfterFormSubmission() {
        var state by mutableStateOf(CardEditorUiState(deckId = "deck"))
        var createdFront = ""
        var createdBack = ""
        var savedCount = 0
        compose.setContent {
            MaterialTheme {
                CardEditorScreen(state, onEvent = { event ->
                    state = when (event) {
                        is CardEditorUiEvent.FrontChanged -> state.copy(front = event.value)
                        is CardEditorUiEvent.BackChanged -> state.copy(back = event.value)
                        is CardEditorUiEvent.TagsChanged -> state.copy(tags = event.value)
                        is CardEditorUiEvent.TypeChanged -> state.copy(type = event.value)
                        CardEditorUiEvent.Save -> state.copy(saved = true)
                        else -> state
                    }
                    if (event == CardEditorUiEvent.Save) {
                        createdFront = state.front
                        createdBack = state.back
                    }
                }, onSaved = { savedCount++ })
            }
        }

        compose.onNodeWithText("Recto").performTextInput("Question collaborative")
        compose.onNodeWithText("Ajouter une carte").performTouchInput { swipeUp() }
        compose.onNodeWithText("Verso / explication").performTextInput("Answer collaborative")
        compose.onNodeWithText("Enregistrer la carte").performClick()
        compose.waitForIdle()

        assertEquals("Question collaborative", createdFront)
        assertEquals("Answer collaborative", createdBack)
        assertEquals(1, savedCount)
    }

    @Test fun editorShowsNewModelsMultipleFieldsAndSideBySidePreviewContent() {
        var state by mutableStateOf(CardEditorUiState(deckId = "deck", type = "multiple", front = "Associez les capitales"))
        compose.setContent {
            MaterialTheme {
                CardEditorScreen(state, onEvent = { event -> state = when (event) {
                    is CardEditorUiEvent.FieldLabelChanged -> state.copy(answerFields = state.answerFields.map { if (it.id == event.id) it.copy(label = event.value) else it })
                    is CardEditorUiEvent.FieldAnswerChanged -> state.copy(answerFields = state.answerFields.map { if (it.id == event.id) it.copy(answer = event.value) else it })
                    is CardEditorUiEvent.TypeChanged -> state.copy(type = event.value)
                    else -> state
                } }, onSaved = {})
            }
        }
        compose.onNodeWithText("Réponses multiples").assertIsDisplayed()
        compose.onNodeWithText("Associez les capitales").assertIsDisplayed()
        compose.onNodeWithText("Réponse audio").performClick()
        assertEquals("audio", state.type)
    }

    @Test fun multipleReviewRendersAllInputsAndRevealsAnswersByLabel() {
        val card = sampleCard("multiple", "Associez", "").copy(
            cardType = "multiple", frontText = "Associez les capitales",
            multipleFields = listOf("fr" to "France", "it" to "Italie"),
            multipleAnswers = listOf("France" to "Paris", "Italie" to "Rome"),
        )
        var state by mutableStateOf(ReviewUiState(deckId = "deck", cards = listOf(card), totalCards = 1))
        compose.setContent { MaterialTheme { ReviewScreen(state, onEvent = { if (it == ReviewUiEvent.Flip) state = state.copy(showingAnswer = true) }) } }
        compose.onNodeWithText("France").assertIsDisplayed()
        compose.onNodeWithText("Italie").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Afficher la réponse").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("France : Paris").assertIsDisplayed()
        compose.onNodeWithText("Italie : Rome").assertIsDisplayed()
    }

    @Test fun audioAndDrawingReviewExposeTemporaryCaptureControls() {
        val audio = sampleCard("audio", "Répétez", "bonjour").copy(cardType = "audio", frontText = "Répétez bonjour")
        var state by mutableStateOf(ReviewUiState(deckId = "deck", cards = listOf(audio), totalCards = 1))
        compose.setContent { MaterialTheme { ReviewScreen(state, onEvent = {}) } }
        compose.onNodeWithText("Enregistrez votre réponse vocale. Elle reste temporaire sur cet appareil.").assertIsDisplayed()
        compose.onNodeWithText("Enregistrer").performScrollTo().assertIsDisplayed()
        val drawing = sampleCard("drawing", "Dessinez", "modèle").copy(cardType = "drawing", frontText = "Dessinez un triangle")
        state = ReviewUiState(deckId = "deck", cards = listOf(drawing), totalCards = 1)
        compose.waitForIdle()
        compose.onNodeWithText("Annuler").assertIsDisplayed()
        compose.onNodeWithText("Effacer").assertIsDisplayed()
    }

    @Test fun htmlCardRendersFormattedContentAndNeverDisplaysRawHtmlCode() {
        val card = sampleCard(
            "html-card",
            "<div class=\"kanji\"><b>毎日</b> <i>(Tous les jours)</i></div>",
            "<div class=\"kanji\"><b>毎日</b></div><hr><div class=\"anki-type-answer\" data-expected=\"まいにち\">まいにち</div>",
        ).copy(
            frontText = "毎日 (Tous les jours)",
            backText = "毎日\nまいにち",
            frontCss = ".card { font-size: 22px; } .kanji { color: #1565c0; }",
            backCss = ".card { font-size: 22px; } .kanji { color: #1565c0; }",
            typeAnswer = "まいにち",
        )
        var state by mutableStateOf(ReviewUiState(deckId = "deck", cards = listOf(card), totalCards = 1))
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { if (it == ReviewUiEvent.Flip) state = state.copy(showingAnswer = true) })
            }
        }

        compose.waitForIdle()
        compose.onNodeWithText("毎日 (Tous les jours)").assertIsDisplayed()
        compose.onNodeWithText("<div", substring = true).assertDoesNotExist()
        compose.onNodeWithText("<b>", substring = true).assertDoesNotExist()

        compose.onNodeWithText("Afficher la réponse").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("まいにち", substring = true).assertIsDisplayed()
        compose.onNodeWithText("<hr", substring = true).assertDoesNotExist()
    }

    @Test fun standardNonCustomCardDisplaysFrontAndBackProperly() {
        val card = sampleCard("std-card", "Bonjour<br>monde", "Hello world")
            .copy(frontText = "Bonjour\nmonde", backText = "Hello world")
        var state by mutableStateOf(ReviewUiState(deckId = "deck", cards = listOf(card), totalCards = 1))
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { if (it == ReviewUiEvent.Flip) state = state.copy(showingAnswer = true) })
            }
        }

        compose.onNodeWithText("Bonjour\nmonde").assertIsDisplayed()
        compose.onNodeWithText("<br>", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Afficher la réponse").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("Hello world").assertIsDisplayed()
    }

    @Test fun cardHtmlDocumentBuilderSupportsStandardCustomHtmlMediaAndTypeAnswerDiff() {
        val nonCustomDoc = CardHtmlDocumentBuilder.buildDocument(
            rawHtml = "Bonjour<br>monde",
            customCss = null,
            isDark = false,
            isBack = false,
            textColorHex = "#111111",
            mutedColorHex = "#666666",
            accentColorHex = "#1976D2",
        )
        assertTrue(nonCustomDoc.contains("<div class=\"card\">Bonjour<br>monde</div>"))
        assertTrue(nonCustomDoc.contains("color: #111111;"))

        val ref = "a".repeat(64) + ".png"
        val audioRef = "b".repeat(64) + ".mp3"
        val customDoc = CardHtmlDocumentBuilder.buildDocument(
            rawHtml = "<div class=\"jp\"><ruby><rb>毎日</rb><rt>まいにち</rt></ruby></div><anki-media src=\"$ref\" kind=\"image\"></anki-media><anki-media src=\"$audioRef\" kind=\"audio\"></anki-media><div class=\"anki-type-answer\" data-expected=\"まいにち\">まいにち</div>",
            customCss = ".jp { color: #c62828; }",
            isDark = true,
            isBack = true,
            textColorHex = "#EEEEEE",
            mutedColorHex = "#AAAAAA",
            accentColorHex = "#90CAF9",
            typeAnswerExpected = "まいにち",
            typedAnswer = "まいにし",
        )
        assertTrue(customDoc.contains("class=\"nightMode\""))
        assertTrue(customDoc.contains(".jp { color: #c62828; }"))
        assertTrue(customDoc.contains("https://appassets.androidplatform.net/media/$ref"))
        assertTrue(customDoc.contains("anki-audio://$audioRef"))
        assertTrue(customDoc.contains("typeGood"))
        assertTrue(customDoc.contains("typeBad"))
        assertTrue(customDoc.contains("typeMissed"))
    }

    @Test fun sandboxedWebViewClientServesRegisteredCardAndLocalMediaWhileBlockingExternalAndDataUrls() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val ref = "c".repeat(64) + ".png"
        val mediaDir = java.io.File(context.cacheDir, "card-media").apply { mkdirs() }
        val mediaFile = java.io.File(mediaDir, ref).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            val client = com.example.ankigamified.ui.screens.SandboxedCardWebViewClient(context, {}, {})
            val cardUrl = client.registerDocument("<html><body><div class=\"card\">毎日</div></body></html>")

            val cardResp = client.interceptUrl(android.net.Uri.parse(cardUrl))
            assertEquals(200, cardResp.statusCode)
            assertEquals("text/html", cardResp.mimeType)
            assertTrue(cardResp.data.bufferedReader().readText().contains("毎日"))

            val mediaResp = client.interceptUrl(android.net.Uri.parse("https://appassets.androidplatform.net/media/$ref"))
            assertEquals(200, mediaResp.statusCode)
            assertEquals("image/png", mediaResp.mimeType)

            val externalResp = client.interceptUrl(android.net.Uri.parse("https://evil.example/steal"))
            assertEquals(403, externalResp.statusCode)

            val dataResp = client.interceptUrl(android.net.Uri.parse("data:text/html,<h1>x</h1>"))
            assertEquals(403, dataResp.statusCode)
        } finally {
            mediaFile.delete()
        }
    }

    private fun sampleCard(id: String, front: String, back: String) = ReviewCardUi(
        id = id, frontHtml = front, backHtml = back, frontText = front, backText = back,
        media = emptyList(), typeAnswer = null, globalDifficulty = 8.4, memory = MemoryState(), lastReviewedAt = null,
    )
}
