package com.example.ankigamified.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal object CardHtmlDocumentBuilder {
    private const val MEDIA_HOST = "appassets.androidplatform.net"
    private const val MEDIA_PREFIX = "https://$MEDIA_HOST/media/"
    private val SAFE_MEDIA_REF = Regex("^[a-f0-9]{64}\\.[a-z0-9]{1,10}$")
    private val ANKI_MEDIA_TAG = Regex("<anki-media\\b([^>]*)>(?:</anki-media>)?", RegexOption.IGNORE_CASE)
    private val ATTR_SRC = Regex("\\bsrc\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val ATTR_KIND = Regex("\\bkind\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val TYPE_SLOT = Regex("<div\\s+class=\"anki-type-answer\"[^>]*>.*?</div>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val CLOZE_SPAN_PLACEHOLDER = Regex("<span>(\\[\\.\\.\\.])</span>")

    fun buildDocument(
        rawHtml: String,
        customCss: String?,
        isDark: Boolean,
        isBack: Boolean,
        textColorHex: String,
        mutedColorHex: String,
        accentColorHex: String,
        typeAnswerExpected: String? = null,
        typedAnswer: String = "",
        isClozeCard: Boolean = false,
    ): String {
        var bodyHtml = rawHtml
        if (isClozeCard || bodyHtml.contains("<span>[...]</span>")) {
            bodyHtml = CLOZE_SPAN_PLACEHOLDER.replace(bodyHtml) { "<span class=\"cloze\">${it.groupValues[1]}</span>" }
        }
        bodyHtml = ANKI_MEDIA_TAG.replace(bodyHtml) { match ->
            val attrs = match.groupValues[1]
            val src = ATTR_SRC.find(attrs)?.groupValues?.get(1)?.trim().orEmpty()
            val kind = ATTR_KIND.find(attrs)?.groupValues?.get(1)?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (!SAFE_MEDIA_REF.matches(src)) {
                ""
            } else if (kind == "audio") {
                "<a class=\"anki-audio-btn\" href=\"anki-audio://$src\">&#9654; Écouter</a>"
            } else {
                "<a class=\"anki-img-link\" href=\"anki-zoom://$src\"><img class=\"anki-img\" src=\"$MEDIA_PREFIX$src\" alt=\"\" /></a>"
            }
        }

        if (isBack && typeAnswerExpected != null) {
            val diffHtml = buildTypeAnswerDiffHtml(typedAnswer, typeAnswerExpected)
            bodyHtml = if (TYPE_SLOT.containsMatchIn(bodyHtml)) {
                TYPE_SLOT.replace(bodyHtml, Regex.escapeReplacement(diffHtml))
            } else {
                "$bodyHtml<div class=\"anki-type-slot-extra\">$diffHtml</div>"
            }
        }

        val nightClass = if (isDark) "nightMode" else ""
        val sanitizedCss = customCss.orEmpty()
            .replace("</style", "&lt;/style", ignoreCase = true)

        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0" />
              <style>
                :root {
                  color-scheme: ${if (isDark) "dark" else "light"};
                }
                html, body {
                  margin: 0;
                  padding: 0;
                  background: transparent;
                  color: $textColorHex;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  font-size: 19px;
                  line-height: 1.45;
                  word-wrap: break-word;
                  overflow-wrap: break-word;
                }
                body {
                  display: flex;
                  flex-direction: column;
                  align-items: stretch;
                  min-height: 100vh;
                  padding: 4px;
                  box-sizing: border-box;
                }
                .card {
                  width: 100%;
                  margin: auto 0;
                  text-align: center;
                  box-sizing: border-box;
                  padding: 12px 10px;
                  border-radius: 16px;
                  color: $textColorHex;
                  background-color: transparent;
                }
                img, svg {
                  max-width: 100%;
                  height: auto;
                  border-radius: 10px;
                }
                hr {
                  border: 0;
                  border-top: 1px solid ${mutedColorHex}44;
                  margin: 14px 0;
                }
                .cloze {
                  font-weight: 700;
                  color: $accentColorHex;
                }
                details.anki-hint {
                  margin: 10px auto;
                  padding: 8px 12px;
                  border-radius: 12px;
                  border: 1px solid ${mutedColorHex}44;
                  text-align: left;
                }
                details.anki-hint summary {
                  cursor: pointer;
                  font-weight: 600;
                  color: $accentColorHex;
                }
                .anki-hint-body {
                  margin-top: 8px;
                }
                .anki-audio-btn {
                  display: inline-block;
                  margin: 6px 4px;
                  padding: 8px 14px;
                  border-radius: 999px;
                  background: ${accentColorHex}22;
                  color: $accentColorHex;
                  text-decoration: none;
                  font-size: 15px;
                  font-weight: 600;
                }
                .anki-img-link {
                  display: inline-block;
                  text-decoration: none;
                }
                .anki-type-diff {
                  margin: 10px auto;
                  padding: 10px 12px;
                  border-radius: 12px;
                  background: ${mutedColorHex}18;
                  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
                  font-size: 18px;
                  line-height: 1.5;
                  display: inline-block;
                  max-width: 100%;
                }
                .typeGood { background: #2e7d3233; color: #1b5e20; border-radius: 4px; padding: 0 2px; }
                .typeBad { background: #c6282833; color: #b71c1c; text-decoration: line-through; border-radius: 4px; padding: 0 2px; }
                .typeMissed { background: #61616133; color: $mutedColorHex; border-radius: 4px; padding: 0 2px; }
                .nightMode .typeGood { color: #81c784; }
                .nightMode .typeBad { color: #ef9a9a; }
                table { margin: 8px auto; border-collapse: collapse; max-width: 100%; }
                td, th { border: 1px solid ${mutedColorHex}44; padding: 6px 8px; }
                ruby rt { font-size: 0.6em; color: $mutedColorHex; }
                $sanitizedCss
              </style>
            </head>
            <body class="$nightClass">
              <div class="card">$bodyHtml</div>
            </body>
            </html>
        """.trimIndent()
    }

    fun buildTypeAnswerDiffHtml(typedRaw: String, expectedRaw: String): String {
        val typed = Normalizer.normalize(typedRaw, Normalizer.Form.NFKC).trim().replace(Regex("\\s+"), " ")
        val expected = Normalizer.normalize(expectedRaw, Normalizer.Form.NFKC).trim().replace(Regex("\\s+"), " ")
        if (typed.isBlank()) {
            return "<div class=\"anki-type-diff\"><span class=\"typePrompt\">${escapeHtml(expected)}</span></div>"
        }
        if (typed.equals(expected, ignoreCase = true)) {
            return "<div class=\"anki-type-diff\"><span class=\"typeGood\">✓ ${escapeHtml(expected)}</span></div>"
        }
        val n = typed.length
        val m = expected.length
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (typed[i].lowercaseChar() == expected[j].lowercaseChar()) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val typedLine = StringBuilder()
        val expectedLine = StringBuilder()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            if (typed[i].lowercaseChar() == expected[j].lowercaseChar()) {
                typedLine.append("<span class=\"typeGood\">").append(escapeHtml(typed[i].toString())).append("</span>")
                expectedLine.append("<span class=\"typeGood\">").append(escapeHtml(expected[j].toString())).append("</span>")
                i++; j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                typedLine.append("<span class=\"typeBad\">").append(escapeHtml(typed[i].toString())).append("</span>")
                i++
            } else {
                expectedLine.append("<span class=\"typeMissed\">").append(escapeHtml(expected[j].toString())).append("</span>")
                j++
            }
        }
        while (i < n) {
            typedLine.append("<span class=\"typeBad\">").append(escapeHtml(typed[i].toString())).append("</span>")
            i++
        }
        while (j < m) {
            expectedLine.append("<span class=\"typeMissed\">").append(escapeHtml(expected[j].toString())).append("</span>")
            j++
        }
        return "<div class=\"anki-type-diff\"><div>$typedLine</div><div>↓</div><div>$expectedLine</div></div>"
    }

    fun resolveLocalMediaFile(context: Context, reference: String): File? {
        if (!SAFE_MEDIA_REF.matches(reference)) return null
        val filesCandidate = File(context.filesDir, "card-media/$reference")
        if (filesCandidate.isFile) return filesCandidate
        val cacheCandidate = File(context.cacheDir, "card-media/$reference")
        if (cacheCandidate.isFile) return cacheCandidate
        return null
    }

    fun embeddedMediaReferences(html: String): Set<String> =
        ANKI_MEDIA_TAG.findAll(html).mapNotNull { match ->
            ATTR_SRC.find(match.groupValues[1])?.groupValues?.get(1)?.trim()?.takeIf { SAFE_MEDIA_REF.matches(it) }
        }.toSet()

    fun mimeTypeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "m4a", "aac" -> "audio/mp4"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        else -> "application/octet-stream"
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

internal class SandboxedCardWebViewClient(
    private val context: Context,
    private val onPlayAudio: (String) -> Unit,
    private val onZoomImage: (String) -> Unit,
) : WebViewClient() {
    private val sequence = AtomicLong(0L)
    private val documents = ConcurrentHashMap<String, String>()

    fun registerDocument(html: String): String {
        val id = sequence.incrementAndGet()
        val path = "/card/$id"
        documents[path] = html
        // Keep only the most recent documents in memory.
        documents.keys.filter { it != path && (it.removePrefix("/card/").toLongOrNull() ?: 0L) < id - 2 }
            .forEach(documents::remove)
        return "https://$SANDBOX_HOST$path"
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url ?: return true
        return handleUri(url, onPlayAudio, onZoomImage)
    }

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
        val url = request?.url ?: return blockedResponse()
        return interceptUrl(url)
    }

    internal fun interceptUrl(url: Uri): WebResourceResponse {
        if (url.scheme == "https" && url.host == SANDBOX_HOST) {
            val path = url.path.orEmpty()
            if (path.startsWith("/card/")) {
                val html = documents[path] ?: return blockedResponse()
                return WebResourceResponse(
                    "text/html",
                    "UTF-8",
                    200,
                    "OK",
                    mapOf("Cache-Control" to "no-store"),
                    ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)),
                )
            }
            if (path.startsWith("/media/")) {
                val ref = path.removePrefix("/media/")
                val file = CardHtmlDocumentBuilder.resolveLocalMediaFile(context, ref) ?: return blockedResponse()
                val mime = CardHtmlDocumentBuilder.mimeTypeFor(file.name)
                return WebResourceResponse(
                    mime,
                    null,
                    200,
                    "OK",
                    mapOf("Cache-Control" to "no-store"),
                    FileInputStream(file),
                )
            }
        }
        return blockedResponse()
    }

    private companion object {
        const val SANDBOX_HOST = "appassets.androidplatform.net"
    }
}

internal fun isRobolectricEnvironment(): Boolean =
    Build.FINGERPRINT.contains("robolectric", ignoreCase = true) ||
        runCatching { Class.forName("org.robolectric.RuntimeEnvironment") }.isSuccess

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SandboxedCardWebView(
    rawHtml: String,
    plainTextFallback: String,
    customCss: String?,
    isBack: Boolean,
    typeAnswerExpected: String?,
    typedAnswer: String,
    onPlayAudio: (String) -> Unit,
    onZoomImage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val textColor = MaterialTheme.colorScheme.onSurface.toHexCss()
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.toHexCss()
    val accentColor = MaterialTheme.colorScheme.primary.toHexCss()

    val document = remember(rawHtml, customCss, isDark, isBack, textColor, mutedColor, accentColor, typeAnswerExpected, typedAnswer) {
        CardHtmlDocumentBuilder.buildDocument(
            rawHtml = rawHtml,
            customCss = customCss,
            isDark = isDark,
            isBack = isBack,
            textColorHex = textColor,
            mutedColorHex = mutedColor,
            accentColorHex = accentColor,
            typeAnswerExpected = typeAnswerExpected,
            typedAnswer = typedAnswer,
        )
    }

    val client = remember(context, onPlayAudio, onZoomImage) {
        SandboxedCardWebViewClient(context, onPlayAudio, onZoomImage)
    }
    var lastLoaded by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = plainTextFallback },
        factory = { ctx ->
            WebView(ctx).apply {
                webViewRef = this
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    domStorageEnabled = false
                    loadsImagesAutomatically = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    builtInZoomControls = false
                    displayZoomControls = false
                }
                webViewClient = client
            }
        },
        update = { webView ->
            if (lastLoaded != document) {
                lastLoaded = document
                val cardUrl = client.registerDocument(document)
                webView.loadUrl(cardUrl)
            }
        },
    )
}

private fun handleUri(
    url: Uri,
    onPlayAudio: (String) -> Unit,
    onZoomImage: (String) -> Unit,
): Boolean {
    when (url.scheme?.lowercase(Locale.ROOT)) {
        "anki-audio" -> url.host?.takeIf { it.isNotBlank() }?.let(onPlayAudio)
        "anki-zoom" -> url.host?.takeIf { it.isNotBlank() }?.let(onZoomImage)
    }
    return true
}

private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

private fun Color.toHexCss(): String {
    val argb = toArgb()
    return String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)
}

internal fun playLocalAudio(context: Context, reference: String) {
    val file = CardHtmlDocumentBuilder.resolveLocalMediaFile(context, reference) ?: return
    runCatching {
        MediaPlayer().apply {
            setDataSource(file.path)
            setOnCompletionListener { it.release() }
            setOnErrorListener { mp, _, _ -> mp.release(); true }
            setOnPreparedListener { it.start() }
            prepareAsync()
        }
    }
}
