package com.ankigamified.parser

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale

internal data class TemplateRenderContext(
    val modelName: String,
    val templateName: String,
    val deckName: String,
    val fields: Map<String, String>,
    val tags: List<String>,
    val frontSideHtml: String = "",
    val isAnswer: Boolean = false,
    val clozeNumber: Int? = null,
)

internal data class RenderedSide(
    val content: CardContent,
    val rawHtml: String,
)

internal object AnkiTemplateRenderer {
    val CLOZE = Regex("\\{\\{c(\\d+)::(.*?)(?:::(.*?))?\\}\\}", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SOUND = Regex("\\[sound:([^]]+)]", RegexOption.IGNORE_CASE)
    private val FURIGANA = Regex("([^\\s>\\[]+)\\[([^]]+)]")
    private val KANJI = Regex("\\[([^]]+)]")
    private val CSS_URL = Regex("url\\(\\s*(['\"]?)([^'\")]+)\\1\\s*\\)", RegexOption.IGNORE_CASE)
    private val UNSAFE_TAGS = setOf("script", "iframe", "object", "embed", "form", "noscript", "base", "meta")
    private val SAFE_SCHEMES = setOf("http", "https", "mailto")

    fun render(
        templateFormat: String,
        modelCss: String,
        context: TemplateRenderContext,
        mediaByName: Map<String, ExtractedMedia>,
    ): RenderedSide {
        val state = RenderState()
        val expanded = evaluateMustache(templateFormat, context, state)
        val normalized = normalizeRenderedHtml(expanded, modelCss, mediaByName)
        val content = normalized.copy(typeAnswer = state.typeAnswer)
        return RenderedSide(content = content, rawHtml = expanded)
    }

    fun sanitizeFieldValue(raw: String): String {
        if (raw.isBlank()) return ""
        val doc = Jsoup.parseBodyFragment(raw)
        doc.outputSettings().prettyPrint(false)
        doc.select("script,style,iframe,object,embed,form,noscript,base,meta,anki-media").remove()
        stripUnsafeAttributes(doc.body())
        return doc.body().html()
    }

    fun hasCloze(fields: List<String>): Boolean = fields.any { CLOZE.containsMatchIn(it) }

    fun htmlText(html: String): String {
        if (html.isBlank()) return ""
        val doc = Jsoup.parseBodyFragment(html)
        doc.outputSettings().prettyPrint(false)
        doc.select("script,style,anki-media").remove()
        doc.select("br,hr").forEach { it.after("\n") }
        doc.select("p,div,li,tr,h1,h2,h3,h4,h5,h6,blockquote").forEach { it.after("\n") }
        return doc.body().wholeText()
            .replace('\u00a0', ' ')
            .replace(Regex("[\\t ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private class RenderState {
        var typeAnswer: String? = null
    }

    private fun evaluateMustache(
        source: String,
        context: TemplateRenderContext,
        state: RenderState,
    ): String {
        val output = StringBuilder()
        var index = 0
        while (index < source.length) {
            val open = source.indexOf("{{", index)
            if (open < 0) {
                output.append(source, index, source.length)
                break
            }
            output.append(source, index, open)
            val close = source.indexOf("}}", open + 2)
            if (close < 0) {
                output.append(source, open, source.length)
                break
            }
            val token = source.substring(open + 2, close).trim()
            index = close + 2
            when {
                token.startsWith("!") -> Unit
                token.startsWith("#") || token.startsWith("^") -> {
                    val negated = token.startsWith("^")
                    val sectionName = token.substring(1).trim()
                    val endMatch = findMatchingSectionEnd(source, index, sectionName)
                    if (endMatch == null) {
                        // Malformed unclosed section: ignore marker and keep scanning.
                        continue
                    }
                    val body = source.substring(index, endMatch.first)
                    index = endMatch.second
                    if (isSectionTruthy(sectionName, context) != negated) {
                        output.append(evaluateMustache(body, context, state))
                    }
                }
                token.startsWith("/") -> Unit
                else -> output.append(evaluateVariable(token, context, state))
            }
        }
        return output.toString()
    }

    private fun findMatchingSectionEnd(source: String, startIndex: Int, targetName: String): Pair<Int, Int>? {
        var depth = 1
        var cursor = startIndex
        while (cursor < source.length) {
            val open = source.indexOf("{{", cursor)
            if (open < 0) return null
            val close = source.indexOf("}}", open + 2)
            if (close < 0) return null
            val token = source.substring(open + 2, close).trim()
            when {
                token.startsWith("#") || token.startsWith("^") -> {
                    if (token.substring(1).trim().equals(targetName, ignoreCase = true)) depth++
                }
                token.startsWith("/") -> {
                    if (token.substring(1).trim().equals(targetName, ignoreCase = true)) {
                        depth--
                        if (depth == 0) return open to (close + 2)
                    }
                }
            }
            cursor = close + 2
        }
        return null
    }

    private fun isSectionTruthy(sectionName: String, context: TemplateRenderContext): Boolean {
        val parts = sectionName.split(':').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        val fieldName = parts.last()
        val raw = resolveField(fieldName, context)
        if (parts.any { it.equals("cloze", ignoreCase = true) || it.equals("cloze-only", ignoreCase = true) }) {
            val clozeNumber = context.clozeNumber ?: return CLOZE.containsMatchIn(raw)
            return CLOZE.findAll(raw).any { it.groupValues[1].toIntOrNull() == clozeNumber }
        }
        if (raw.isBlank()) return false
        return htmlText(raw).isNotBlank() ||
            raw.contains("<img", ignoreCase = true) ||
            raw.contains("<svg", ignoreCase = true) ||
            SOUND.containsMatchIn(raw)
    }

    private fun evaluateVariable(expression: String, context: TemplateRenderContext, state: RenderState): String {
        if (expression.startsWith("tts ", ignoreCase = true)) return ""
        val parts = expression.split(':').map { it.trim() }
        val fieldName = parts.last()
        val filters = parts.dropLast(1).map { it.lowercase(Locale.ROOT) }
        var value = resolveField(fieldName, context)

        if (filters.isEmpty()) return value

        for (filter in filters.asReversed()) {
            value = when (filter) {
                "type" -> {
                    val plain = htmlText(value)
                    if (state.typeAnswer == null && plain.isNotBlank()) state.typeAnswer = plain
                    if (context.isAnswer) {
                        val escaped = escapeHtml(plain)
                        "<div class=\"anki-type-answer\" data-expected=\"$escaped\">$escaped</div>"
                    } else {
                        ""
                    }
                }
                "text" -> escapeHtml(htmlText(value))
                "cloze" -> renderClozeFilter(value, context.clozeNumber, context.isAnswer, clozeOnly = false)
                "cloze-only" -> renderClozeFilter(value, context.clozeNumber, context.isAnswer, clozeOnly = true)
                "hint" -> if (value.isBlank()) "" else {
                    "<details class=\"anki-hint\"><summary>${escapeHtml(fieldName)}</summary><div class=\"anki-hint-body\">$value</div></details>"
                }
                "furigana" -> FURIGANA.replace(value) { "<ruby><rb>${it.groupValues[1]}</rb><rt>${it.groupValues[2]}</rt></ruby>" }
                "kana" -> FURIGANA.replace(value) { it.groupValues[2] }
                "kanji" -> KANJI.replace(value, "")
                else -> value
            }
        }
        return value
    }

    private fun renderClozeFilter(raw: String, clozeNumber: Int?, isAnswer: Boolean, clozeOnly: Boolean): String {
        if (clozeOnly && clozeNumber != null) {
            return CLOZE.findAll(raw)
                .filter { it.groupValues[1].toIntOrNull() == clozeNumber }
                .joinToString(" ") { if (isAnswer) "<span class=\"cloze\">${it.groupValues[2]}</span>" else "<span>[...]</span>" }
        }
        return CLOZE.replace(raw) { match ->
            val number = match.groupValues[1].toIntOrNull()
            val answer = match.groupValues[2]
            if (number == clozeNumber) {
                if (isAnswer) "<span class=\"cloze\">$answer</span>" else "<span>[...]</span>"
            } else {
                answer
            }
        }
    }

    private fun resolveField(name: String, context: TemplateRenderContext): String = when (name.lowercase(Locale.ROOT)) {
        "tags" -> context.tags.joinToString(" ")
        "type" -> context.modelName
        "card" -> context.templateName
        "frontside" -> context.frontSideHtml
        "deck" -> context.deckName
        "subdeck" -> context.deckName.substringAfterLast("::")
        "cardflag" -> ""
        else -> context.fields[name]
            ?: context.fields.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.orEmpty()
    }

    private fun normalizeRenderedHtml(
        source: String,
        modelCss: String,
        mediaByName: Map<String, ExtractedMedia>,
    ): CardContent {
        val mediaRefs = linkedSetOf<String>()
        val collectedCss = buildString {
            if (modelCss.isNotBlank()) append(modelCss.trim()).append('\n')
        }

        val doc = Jsoup.parseBodyFragment(source)
        doc.outputSettings().prettyPrint(false)

        val inlineStyles = doc.select("style").mapNotNull { styleEl ->
            val text = styleEl.data().ifBlank { styleEl.html() }.trim()
            styleEl.remove()
            text.takeIf { it.isNotBlank() }
        }
        doc.select(UNSAFE_TAGS.joinToString(",")).remove()
        stripUnsafeAttributes(doc.body())

        val combinedCss = rewriteCssMedia(
            (listOf(collectedCss) + inlineStyles).filter { it.isNotBlank() }.joinToString("\n"),
            mediaByName,
            mediaRefs,
        ).trim().ifBlank { null }

        doc.select("img[src]").forEach { img ->
            val media = resolveMedia(img.attr("src"), mediaByName)
            if (media == null) {
                img.remove()
            } else {
                mediaRefs += media.reference
                img.after("<anki-media src=\"${escapeHtml(media.reference)}\" kind=\"image\"></anki-media>")
                img.remove()
            }
        }

        doc.select("audio,source").forEach { el ->
            val src = el.attr("src")
            if (src.isNotBlank()) {
                val media = resolveMedia(src, mediaByName)
                if (media != null) {
                    mediaRefs += media.reference
                    el.after("<anki-media src=\"${escapeHtml(media.reference)}\" kind=\"audio\"></anki-media>")
                }
                el.remove()
            }
        }

        doc.select("[style]").forEach { el ->
            val rewritten = rewriteCssMedia(el.attr("style"), mediaByName, mediaRefs)
            el.attr("style", rewritten)
        }

        var html = doc.body().html()
        html = SOUND.replace(html) { match ->
            val media = resolveMedia(match.groupValues[1], mediaByName)
            if (media == null) "" else {
                mediaRefs += media.reference
                "<anki-media src=\"${escapeHtml(media.reference)}\" kind=\"audio\"></anki-media>"
            }
        }

        // Re-parse once to normalize self-closed tags cleanly without stripping valid custom HTML.
        val finalDoc = Jsoup.parseBodyFragment(html)
        finalDoc.outputSettings().prettyPrint(false)
        finalDoc.select(UNSAFE_TAGS.joinToString(",")).remove()
        stripUnsafeAttributes(finalDoc.body())
        finalDoc.select("anki-media[src]").forEach { el ->
            val ref = el.attr("src").trim()
            if (ref.isNotBlank()) mediaRefs += ref
        }
        val finalHtml = finalDoc.body().html().trim()
        val finalText = htmlText(finalHtml)
        return CardContent(
            text = finalText,
            html = finalHtml,
            media = mediaRefs.toList(),
            css = combinedCss,
        )
    }

    private fun rewriteCssMedia(
        css: String,
        mediaByName: Map<String, ExtractedMedia>,
        mediaRefs: MutableSet<String>,
    ): String {
        if (css.isBlank()) return css
        return CSS_URL.replace(css) { match ->
            val rawUrl = match.groupValues[2].trim()
            if (rawUrl.startsWith("data:", ignoreCase = true) || rawUrl.startsWith("http", ignoreCase = true)) {
                match.value
            } else {
                val media = resolveMedia(rawUrl, mediaByName)
                if (media == null) match.value else {
                    mediaRefs += media.reference
                    "url(\"https://appassets.androidplatform.net/media/${media.reference}\")"
                }
            }
        }
    }

    private fun stripUnsafeAttributes(root: Element) {
        root.select("*").forEach { element ->
            val attrs = element.attributes().asList()
            for (attr in attrs) {
                val key = attr.key.lowercase(Locale.ROOT)
                val value = attr.value.trim()
                when {
                    key.startsWith("on") -> element.removeAttr(attr.key)
                    key == "href" || key == "src" || key == "xlink:href" || key == "action" -> {
                        val lower = value.lowercase(Locale.ROOT)
                        val colon = lower.indexOf(':')
                        if (colon > 0) {
                            val scheme = lower.substring(0, colon)
                            val isDataImage = lower.startsWith("data:image/")
                            if (scheme !in SAFE_SCHEMES && !isDataImage) {
                                element.removeAttr(attr.key)
                            }
                        }
                    }
                }
            }
        }
    }

    fun normalizeMediaName(raw: String): String {
        val decoded = runCatching { URLDecoder.decode(raw.trim(), Charsets.UTF_8.name()) }.getOrDefault(raw.trim())
        val noQuery = decoded.substringBefore('?').substringBefore('#')
        val normalized = Normalizer.normalize(noQuery.replace('\\', '/'), Normalizer.Form.NFC)
        return normalized.substringAfterLast('/')
    }

    private fun resolveMedia(raw: String, mediaByName: Map<String, ExtractedMedia>): ExtractedMedia? {
        val key = normalizeMediaName(raw)
        if (key.isBlank()) return null
        return mediaByName[key] ?: mediaByName[key.lowercase(Locale.ROOT)]
    }

    private fun escapeHtml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
