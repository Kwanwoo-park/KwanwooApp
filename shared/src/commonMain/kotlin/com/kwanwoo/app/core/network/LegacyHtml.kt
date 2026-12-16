package com.kwanwoo.app.core.network

internal val htmlOptions = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

internal fun Regex.textFrom(html: String): String = find(html)?.groupValues?.get(1)?.trim()?.decodeHtml().orEmpty()

private val htmlEntity = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""")

internal fun String.decodeHtml(): String = htmlEntity.replace(this) { match ->
    val value = match.groupValues[1]
    when (value) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> "\u00a0"
        else -> {
            val code = (if (value.startsWith("#x")) value.drop(2).toIntOrNull(16) else value.drop(1).toIntOrNull())
                ?: return@replace match.value
            when (code) {
                in 0..0xffff -> code.toChar().toString()
                in 0x10000..0x10ffff -> {
                    val offset = code - 0x10000
                    charArrayOf((0xd800 + (offset shr 10)).toChar(), (0xdc00 + (offset and 0x3ff)).toChar()).concatToString()
                }
                else -> match.value
            }
        }
    }
}
