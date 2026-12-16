package com.kwanwoo.app.feature.memo

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import kotlin.test.Test
import kotlin.test.assertEquals

class MemoInputTest {
    private fun type(text: String, input: String = "\n", selection: TextRange = TextRange(text.length)): TextFieldState {
        val state = TextFieldState(text, selection)
        state.edit {
            replace(selection.min, selection.max, input)
            placeCursorBeforeCharAt(selection.min + input.length)
            with(memoInput) { transformInput() }
        }
        return state
    }

    @Test
    fun continuesAndExitsOnAnEmptyItem() {
        val first = type("1.메모")
        assertEquals("1.메모\n2.", first.text.toString())
        assertEquals(TextRange(first.text.length), first.selection)
        val next = type(first.text.toString() + "두 번째")
        assertEquals("1.메모\n2.두 번째\n3.", next.text.toString())
        val done = type(next.text.toString())
        assertEquals("1.메모\n2.두 번째\n", done.text.toString())
        assertEquals(TextRange(done.text.length), done.selection)
    }

    @Test
    fun keepsIndentationSpacingAndFollowingLines() {
        val line = "  009. 사진 📷"
        val next = type(line + "\n끝", selection = TextRange(line.length))
        assertEquals("$line\n  010. \n끝", next.text.toString())
        assertEquals(TextRange("$line\n  010. ".length), next.selection)
        val done = type(next.text.toString(), selection = next.selection)
        assertEquals("$line\n  \n끝", done.text.toString())
        assertEquals(TextRange("$line\n  ".length), done.selection)
        assertEquals("9. 아홉\n10. ", type("9. 아홉").text.toString())
    }

    @Test
    fun ordinaryEditingAndPasteStayUnchanged() {
        for (line in listOf("일반 문장", "오늘 1. 메모", "3.14", "2026.12.14")) {
            assertEquals("$line\n", type(line).text.toString())
        }
        assertEquals("1. 글\n중간", type("1. 글중간", selection = TextRange(4)).text.toString())
        assertEquals("1. 글\n", type("1. 글수정", selection = TextRange(4, 6)).text.toString())
        assertEquals("1. 글\n내용\n", type("1. 글", "\n내용\n").text.toString())
    }

    @Test
    fun keepsTheNewlineWhenTheNumberWouldExceedTheLimit() {
        val text = "1. " + "가".repeat(19_996)
        assertEquals(text + "\n", type(text).text.toString())
        assertEquals(text + "\n", type(text + "\n", "x").text.toString())
    }
}
