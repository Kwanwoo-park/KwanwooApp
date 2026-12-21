package com.kwanwoo.app.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebLinksTest {
    @Test
    fun inlineLinksKeepTheirSourceOffsetsAndQuery() {
        val text = "📚 참고 (https://example.test/wiki/A_(B)).\nWWW.example.test/문서?q=1&x=2#here!"
        val urls = webLinks(text)
        assertEquals(listOf("https://example.test/wiki/A_(B)", "https://WWW.example.test/문서?q=1&x=2#here"), urls.map { it.url })
        assertEquals("WWW.example.test/문서?q=1&x=2#here", text.substring(urls[1].start, urls[1].endExclusive))
        assertEquals(2, webLinks("http://example.test http://example.test").size)
    }

    @Test
    fun ordinaryTextAndUnsupportedLinksAreNotActions() {
        listOf("안녕", "javascript:alert(1)", "file:///tmp/a", "ftp://www.example.test",
            "user@www.example.test", "https://user@example.test", "http://", "https:///a", "https://example.test:99999",
            "https://example.test\\fake", "https://example.test/\u202Eabc").forEach { assertTrue(webLinks(it).isEmpty(), it) }
    }
}
