package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class LineGroup(val side: Int, val text: String)
internal data class DocumentComparison(val groups: List<LineGroup>, val merged: String)

// Match the web editor's line alignment. For large inputs only match common edges.
internal fun compareLines(first: String, second: String): DocumentComparison {
    val a = if (first.isEmpty()) emptyList() else first.lines()
    val b = if (second.isEmpty()) emptyList() else second.lines()
    var i = 0
    var j = 0
    var m = a.size
    var n = b.size
    val groups = mutableListOf<LineGroup>()
    val merged = mutableListOf<String>()
    fun emit(side: Int, lines: List<String>) {
        if (lines.isEmpty()) return
        groups.add(LineGroup(side, lines.joinToString("\n")))
        merged.addAll(lines)
    }
    while (i < m && j < n && a[i] == b[j]) { i++; j++ }
    emit(0, a.take(i))
    while (m > i && n > j && a[m-1] == b[n-1]) { m--; n-- }
    val width = n-j+1
    val size = (m-i+1)*width
    val offset = i*width+j
    fun at(x: Int, y: Int) = x*width+y-offset
    val cells = if (size in 1..250000) IntArray(size) else null
    if (cells != null) for (x in m-1 downTo i) for (y in n-1 downTo j) {
        cells[at(x,y)] = if (a[x] == b[y]) 1+cells[at(x+1,y+1)]
            else maxOf(cells[at(x+1,y)], cells[at(x,y+1)])
    }
    while (i < m || j < n) {
        val start = i
        val other = j
        while (i < m && j < n && a[i] == b[j]) { i++; j++ }
        if (i > start) {
            emit(0, a.subList(start,i))
            continue
        }
        while ((i < m || j < n) && !(i < m && j < n && a[i] == b[j])) {
            if (j == n || i < m && (cells == null || cells[at(i+1,j)] >= cells[at(i,j+1)])) i++ else j++
        }
        emit(-1, a.subList(start,i))
        if (i > start && j > other) merged.add("")
        emit(1, b.subList(other,j))
    }
    emit(0, a.drop(m))
    return DocumentComparison(groups, merged.joinToString("\n"))
}

@Composable
internal fun Differences(diff: DocumentComparison, left: String, right: String) {
    if (diff.groups.all { it.side == 0 }) {
        Text("본문이 같아요.")
        return
    }
    val colors = MaterialTheme.colorScheme
    diff.groups.forEach { part ->
        if (part.side == 0) Text(part.text)
        else {
            val first = part.side < 0
            val ink = if (first) colors.onSurfaceVariant else colors.onPrimaryContainer
            Column(Modifier.fillMaxWidth().background(if (first) colors.surfaceVariant else colors.primaryContainer).padding(8.dp)) {
                Text(if (first) left else right, color = ink, style = MaterialTheme.typography.labelMedium)
                Text(part.text, color = ink)
            }
        }
    }
}
