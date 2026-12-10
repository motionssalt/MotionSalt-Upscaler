package com.motionsalt.core

import java.net.URI
import org.json.JSONObject

sealed interface NavDecision {
    data object Allow : NavDecision
    data class InterceptPairing(val rawUri: String) : NavDecision
    data class OpenExternal(val uri: String, val host: String) : NavDecision
    data class Block(val host: String, val reason: String) : NavDecision
}

/**
 * Strict navigation allow-list for the embedded Colab Host browser.
 * Permits only Google Colab, Google Sign-In/Account domains, and Colab static/iframe/API CDNs.
 * Never logs or exposes query strings, tokens, or credentials.
 */
class ColabHostAllowList(
    private val extraAllowedOrigins: Set<String> = emptySet(),
) {
    private val normalizedExtraOrigins: Set<String> = extraAllowedOrigins
        .mapNotNull { normalizeOrigin(it) }
        .toSet()

    fun evaluate(rawUrl: String, isMainFrame: Boolean, hasUserGesture: Boolean): NavDecision {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return NavDecision.Block("", "empty_url")

        val lower = trimmed.lowercase()
        if (lower.startsWith("motionsalt-upscaler://connect") || lower.startsWith("intent://connect")) {
            return NavDecision.InterceptPairing(trimmed)
        }

        if (lower == "about:blank") return NavDecision.Allow
        if (lower.startsWith("blob:") || lower.startsWith("data:")) {
            return if (!isMainFrame) NavDecision.Allow else NavDecision.Block("inline", "top_level_inline_blocked")
        }

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return NavDecision.Block("", "malformed_uri")
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase()?.trimEnd('.').orEmpty()

        if (scheme == "http" || scheme == "https") {
            val origin = buildOrigin(scheme, host, uri.port)
            if (origin != null && origin in normalizedExtraOrigins) {
                return NavDecision.Allow
            }
        }

        if (scheme != "https") {
            return NavDecision.Block(host.ifEmpty { scheme }, "non_https_scheme")
        }
        if (host.isEmpty()) return NavDecision.Block("", "missing_host")

        if (isAllowedHost(host)) return NavDecision.Allow

        return if (isMainFrame && hasUserGesture) {
            NavDecision.OpenExternal(trimmed, host)
        } else {
            NavDecision.Block(host, "host_not_allowed")
        }
    }

    fun isObserverAllowedOrigin(rawOrigin: String): Boolean {
        val origin = normalizeOrigin(rawOrigin) ?: return false
        if (origin in normalizedExtraOrigins) return true
        val uri = runCatching { URI(origin) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() != "https") return false
        val host = uri.host?.lowercase()?.trimEnd('.').orEmpty()
        return host == "colab.research.google.com" ||
            host == "colab.google" ||
            host.endsWith(".colab.research.google.com") ||
            host.endsWith(".googleusercontent.com")
    }

    companion object {
        private val EXACT_HOSTS = setOf(
            "colab.research.google.com",
            "colab.google",
            "colab.sandbox.google.com",
            "accounts.google.com",
            "accounts.youtube.com",
            "myaccount.google.com",
            "gds.google.com",
            "consent.google.com",
            "consent.youtube.com",
            "ogs.google.com",
            "apis.google.com",
            "oauth2.googleapis.com",
            "content.googleapis.com",
            "www.googleapis.com",
            "fonts.googleapis.com",
            "clients6.google.com",
            "ssl.gstatic.com",
            "www.gstatic.com",
            "fonts.gstatic.com",
            "drive.google.com",
            "docs.google.com",
        )

        private val ALLOWED_SUFFIXES = listOf(
            ".colab.research.google.com",
            ".googleusercontent.com",
            ".clients6.google.com",
            ".gstatic.com",
            ".googleapis.com",
        )

        fun isAllowedHost(rawHost: String): Boolean {
            val host = rawHost.lowercase().trimEnd('.')
            if (host.isEmpty()) return false
            if (host in EXACT_HOSTS) return true
            return ALLOWED_SUFFIXES.any { suffix ->
                host.endsWith(suffix) && host.length > suffix.length
            }
        }

        private fun normalizeOrigin(raw: String): String? {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
            return buildOrigin(scheme, host, uri.port)
        }

        private fun buildOrigin(scheme: String, host: String, port: Int): String? {
            if (host.isEmpty()) return null
            val defaultPort = when (scheme) {
                "http" -> 80
                "https" -> 443
                else -> -1
            }
            return if (port > 0 && port != defaultPort) "$scheme://$host:$port" else "$scheme://$host"
        }
    }
}

sealed interface ColabPageSignal {
    data class PairingDetected(val code: String, val pairing: Pairing) : ColabPageSignal
    data class GpuUnavailable(val snippet: String) : ColabPageSignal
    data class RuntimeDisconnected(val snippet: String) : ColabPageSignal
    data object CardStopped : ColabPageSignal
}

/**
 * Defensive parser for the MotionSalt connection card and known Colab status messages.
 * Never logs or persists user credentials, cookies, or account details.
 */
object ColabCardAndStatusDetector {
    private val CODE_REGEX = Regex("MSU1\\.[A-Za-z0-9_-]{8,}")
    private val CONNECTED_SECTION_REGEX = Regex(
        """<section\b[^>]*class\s*=\s*["'][^"']*msu-card[^"']*["'][^>]*data-state\s*=\s*["']connected["'][^>]*>([\s\S]*?)</section>""",
        RegexOption.IGNORE_CASE,
    )
    private val STOPPED_SECTION_REGEX = Regex(
        """<section\b[^>]*class\s*=\s*["'][^"']*msu-card[^"']*["'][^>]*data-state\s*=\s*["']stopped["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    private val GPU_UNAVAILABLE_PATTERNS = listOf(
        "cannot connect to gpu backend",
        "cannot connect to a gpu backend",
        "cannot currently connect to a gpu",
        "due to usage limits in colab",
        "exceeded your usage limits",
        "gpu usage limit",
        "gpu backends are currently unavailable",
        "no gpu available",
        "unable to assign you a gpu",
        "not enough gpu",
    )

    private val DISCONNECT_PATTERNS = listOf(
        "runtime disconnected",
        "runtime was disconnected",
        "your session crashed",
        "session crashed for an unknown reason",
        "disconnected due to inactivity",
        "deleted due to inactivity",
        "colab session ended",
    )

    fun extractPairingCode(rawTextOrUri: String): Pairing? {
        if (rawTextOrUri.isBlank()) return null
        return runCatching { Protocol.parse(rawTextOrUri) }.getOrNull()
    }

    fun extractFromHtml(html: String): Pairing? {
        if (html.isBlank()) return null
        val sectionMatch = CONNECTED_SECTION_REGEX.find(html)
        val scope = sectionMatch?.value ?: html
        val codeMatch = CODE_REGEX.find(scope) ?: return null
        return extractPairingCode(codeMatch.value)
    }

    fun detectSignalsFromHtml(html: String, isColabHost: Boolean = true): List<ColabPageSignal> {
        val signals = ArrayList<ColabPageSignal>()
        extractFromHtml(html)?.let { p ->
            signals += ColabPageSignal.PairingDetected(Protocol.encode(p), p)
        }
        if (STOPPED_SECTION_REGEX.containsMatchIn(html)) {
            signals += ColabPageSignal.CardStopped
        }
        if (isColabHost) {
            val plain = html
                .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<[^>]+>"), " ")
            signals += detectSignalsFromText(plain)
        }
        return signals
    }

    fun detectSignalsFromText(rawText: String, reconnectButtonVisible: Boolean = false): List<ColabPageSignal> {
        val cleaned = rawText.replace(Regex("\\s+"), " ").trim()
        val lower = cleaned.lowercase()
        val out = ArrayList<ColabPageSignal>()

        for (pattern in GPU_UNAVAILABLE_PATTERNS) {
            val idx = lower.indexOf(pattern)
            if (idx >= 0) {
                out += ColabPageSignal.GpuUnavailable(excerptAround(cleaned, idx, pattern.length))
                break
            }
        }

        var foundDisconnect = false
        for (pattern in DISCONNECT_PATTERNS) {
            val idx = lower.indexOf(pattern)
            if (idx >= 0) {
                out += ColabPageSignal.RuntimeDisconnected(excerptAround(cleaned, idx, pattern.length))
                foundDisconnect = true
                break
            }
        }
        if (!foundDisconnect && reconnectButtonVisible) {
            out += ColabPageSignal.RuntimeDisconnected("Colab runtime shows Reconnect")
        }

        return out
    }

    fun parseObserverMessage(jsonText: String): List<ColabPageSignal> {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        val type = obj.optString("type")
        val out = ArrayList<ColabPageSignal>()
        when (type) {
            "pairing" -> {
                val raw = obj.optString("code").ifBlank { obj.optString("href") }
                extractPairingCode(raw)?.let { p ->
                    out += ColabPageSignal.PairingDetected(Protocol.encode(p), p)
                }
            }
            "stopped" -> {
                out += ColabPageSignal.CardStopped
            }
            "status" -> {
                val text = obj.optString("text")
                val reconnectBtn = obj.optBoolean("reconnectVisible", false)
                out += detectSignalsFromText(text, reconnectBtn)
            }
        }
        return out
    }

    private fun excerptAround(text: String, matchStart: Int, matchLen: Int): String {
        val start = (matchStart - 40).coerceAtLeast(0)
        val end = (matchStart + matchLen + 80).coerceAtMost(text.length)
        return text.substring(start, end).take(160).trim()
    }
}
