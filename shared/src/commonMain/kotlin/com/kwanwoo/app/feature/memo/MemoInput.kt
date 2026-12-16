package com.kwanwoo.app.feature.memo

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLength

private const val MEMO_LIMIT = 20_000

internal data class MemoInputState(
    val title: String, val content: String, val dirty: Boolean, val composing: Boolean, val foreground: Boolean,
)

internal class MemoAutosave {
    private var firstChange: Long? = null

    fun reset() {
        firstChange = null
    }

    fun delayMillis(input: MemoInputState, now: Long): Long {
        if (!input.dirty) {
            reset()
            return 0L
        }
        val start = firstChange ?: now.also { firstChange = it }
        // Let the IME finish a syllable before saving, even if the deadline has passed.
        if (input.composing || !input.foreground) return 0L
        return (5_000L - (now - start)).coerceIn(0L, 1_000L)
    }
}

private val numberedLine = Regex("""^([ \t]*)([0-9]{1,9})\.(?![0-9])([ \t]*)""")

internal val memoInput = InputTransformation {
    // Only a single newline at the end of a line continues the list.
    val caret = originalSelection.start
    if (!originalSelection.collapsed || !selection.collapsed || selection.start != caret + 1) return@InputTransformation
    if (length != originalText.length + 1 || asCharSequence()[caret] != '\n') return@InputTransformation
    if (caret < originalText.length && originalText[caret] != '\n') return@InputTransformation

    val start = originalText.lastIndexOf('\n', caret - 1) + 1
    val line = originalText.substring(start, caret)
    val match = numberedLine.find(line) ?: return@InputTransformation
    val (indent, number, gap) = match.destructured
    if (line == match.value) {
        val marker = start + indent.length
        replace(marker, caret + 1, "")
        placeCursorBeforeCharAt(marker)
    } else {
        val next = (number.toInt() + 1).toString().padStart(number.length, '0')
        val prefix = "$indent$next.$gap"
        if (length + prefix.length > MEMO_LIMIT) return@InputTransformation
        replace(caret + 1, caret + 1, prefix)
        placeCursorBeforeCharAt(caret + 1 + prefix.length)
    }
}.maxLength(MEMO_LIMIT)
