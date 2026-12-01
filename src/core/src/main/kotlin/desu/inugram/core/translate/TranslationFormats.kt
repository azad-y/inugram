package desu.inugram.core.translate

import java.net.URI

object TranslationFormats {
    private val thinking = Regex("^\\s*<think>[\\s\\S]*?</think>")

    /** The code Microsoft Translator knows a language by, or null to let it detect the language */
    fun microsoftLanguage(code: String?): String? {
        if (code.isNullOrBlank()) return null
        val parts = code.trim().replace('_', '-').split('-')
        val language = parts[0].lowercase()
        val variants = parts.drop(1).map { it.lowercase() }
        return when (language) {
            "und", "auto" -> null
            "zh" -> if (variants.any { it == "hant" || it == "tw" || it == "hk" || it == "mo" }) "zh-Hant" else "zh-Hans"
            "no" -> "nb"
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            "tl" -> "fil"
            "sr" -> if ("latn" in variants) "sr-Latn" else "sr-Cyrl"
            "mn" -> "mn-Cyrl"
            "pt" -> if ("pt" in variants) "pt-PT" else "pt"
            else -> language
        }
    }

    /**
     * The chat completions url of an OpenAI-compatible service, from its base url or the full one.
     * Null unless it is https: the key travels with the request.
     */
    fun chatCompletionsUrl(address: String): String? {
        val trimmed = address.trim().trimEnd('/')
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        if (!"https".equals(uri.scheme, ignoreCase = true) || uri.host.isNullOrEmpty()) return null
        if (uri.rawQuery != null || uri.rawFragment != null || uri.rawUserInfo != null) return null
        return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
    }

    /** A model's reply without its reasoning, wearing the surrounding whitespace of [source] */
    fun cleanModelReply(source: String, reply: String): String {
        val body = reply.replaceFirst(thinking, "").trim()
        if (body.isEmpty()) return ""
        return source.takeWhile { it.isWhitespace() } + body + source.takeLastWhile { it.isWhitespace() }
    }
}
