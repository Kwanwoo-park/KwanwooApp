package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

// These are calendar labels, independent of the device time zone. Epoch day zero was a Thursday.
internal fun monthWeeks(month: String): List<List<String>> {
    val first = runCatching { Instant.parse("$month-01T00:00:00Z") }.getOrNull() ?: return emptyList()
    val offset = (first.epochSeconds.floorDiv(86400L) + 4).mod(7)
    val dates = List(31) { (first + it.days).toString().take(10) }.takeWhile { it.startsWith(month) }
    val trailing = (7 - (offset + dates.size) % 7) % 7
    return (List(offset) { "" } + dates + List(trailing) { "" }).chunked(7)
}

@Composable
internal fun MonthGrid(month: String, counts: Map<String, Int>, selection: String, select: (String) -> Unit) {
    val weeks = remember(month) { monthWeeks(month) }
    val today = serviceDay()
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row {
            for (day in "일월화수목금토") Text(day.toString(), Modifier.weight(1f), textAlign = TextAlign.Center)
        }
        for (week in weeks) Row {
            for (date in week) {
                if (date.isBlank()) {
                    Spacer(Modifier.weight(1f))
                    continue
                }
                val count = counts[date] ?: 0
                Surface(
                    selected = selection == date, onClick = { select(if (date == selection) "" else date) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "$date · 일정 ${count}건" },
                    shape = MaterialTheme.shapes.small,
                    color = when (date) {
                        selection -> colors.primaryContainer
                        today -> colors.secondaryContainer
                        else -> colors.surface
                    },
                ) {
                    Column(Modifier.heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(date.takeLast(2).trimStart('0'))
                        if (count > 0) Text("${count}건", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
