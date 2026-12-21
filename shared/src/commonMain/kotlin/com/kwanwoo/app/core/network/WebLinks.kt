package com.kwanwoo.app.core.network

internal data class WebLink(val start: Int, val endExclusive: Int, val url: String)

private val candidate = Regex("""(?:https?://|www\.)[^\s<>"'“”‘’「」『』【】]+""", RegexOption.IGNORE_CASE)
private val closing = mapOf(')' to '(', ']' to '[', '}' to '{')
private const val punctuation = ".,;:!?…。！？，、"

internal fun webLinks(text: String): List<WebLink> = candidate.findAll(text).mapNotNull { hit ->
    val start = hit.range.first
    if (start > 0 && !text[start - 1].isWhitespace() && text[start - 1] !in "([{<\"'“‘「『【") return@mapNotNull null
    if (hit.value.any { it == '\\' || it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) {
        return@mapNotNull null
    }
    var label = hit.value.trimEnd { it in punctuation }
    while (label.isNotEmpty()) {
        val last = label.last()
        val open = closing[last] ?: break
        if (label.count { it == last } <= label.count { it == open }) break
        label = label.dropLast(1).trimEnd { it in punctuation }
    }
    val url = if (label.startsWith("www.", ignoreCase = true)) "https://$label" else label
    val authority = url.substringAfter("://", "").takeWhile { it !in "/?#" }
    if (authority.isEmpty() || '@' in authority) return@mapNotNull null
    if (':' in authority.substringAfterLast(']') && (authority.substringAfterLast(':').toIntOrNull() ?: -1) !in 0..65535) {
        return@mapNotNull null
    }
    val safe = safeHttpLink(url) ?: return@mapNotNull null
    WebLink(start, start + label.length, safe)
}.toList()
