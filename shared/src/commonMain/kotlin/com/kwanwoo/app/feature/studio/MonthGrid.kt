package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.feature.organizer.Entry
import com.kwanwoo.app.feature.todo.todoPeriod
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
internal fun MonthGrid(month: String, days: Map<String, List<Entry>>, selection: String, select: (String) -> Unit) {
    val weeks = remember(month) { monthWeeks(month) }
    val periods = days[selection].orEmpty().mapNotNull { entry ->
        if (entry.startDate != null && entry.endDate != null) entry.startDate..entry.endDate else null
    }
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
                val count = days[date].orEmpty().size
                Surface(
                    selected = selection == date, onClick = { select(if (date == selection) "" else date) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "$date · 일정 ${count}건" },
                    shape = MaterialTheme.shapes.small,
                    color = when {
                        date == selection -> colors.primaryContainer
                        periods.any { date in it } -> colors.tertiaryContainer
                        date == today -> colors.secondaryContainer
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

private val recordTypes = setOf("게시글", "일기", "완료", "그룹 완료")

internal fun firstScheduleDay(month: String, today: String, entries: List<Entry>): String = when {
    today.startsWith(month) -> today
    else -> entries.firstOrNull { it.kind !in recordTypes }?.day ?: entries.firstOrNull()?.day ?: "$month-01"
}

@Composable
internal fun DayAgenda(entries: List<Entry>, all: Boolean, open: (String) -> Unit) {
    val (records, plans) = entries.partition { it.kind in recordTypes }
    var expanded by remember(all) { mutableStateOf(all) }
    @Composable fun AgendaRow(entry: Entry) {
        val text = listOfNotNull(entry.kind, entry.title, todoPeriod(entry.startDate, entry.endDate)).joinToString(" · ")
        val target = entry.link
        if (target.isNullOrBlank()) Text(text) else TextButton({ open(target) }) { Text(text) }
    }
    if (entries.isEmpty()) Text("예정된 일정이 없어요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    plans.sortedBy { it.kind != "약속" && it.kind != "모임" }.forEach { AgendaRow(it) }
    if (records.isNotEmpty()) {
        TextButton({ expanded = !expanded }) {
            Text("완료한 일과 기록 ${records.size}건 " + if (expanded) "▴" else "▾")
        }
        if (expanded) records.forEach { AgendaRow(it) }
    }
}

@Composable
internal fun MonthControls(offset: Int, move: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton({ move(offset - 1) }, enabled = offset > -1199) { Text("이전 달") }
        TextButton({ move(0) }) { Text("오늘") }
        TextButton({ move(offset + 1) }, enabled = offset < 1199) { Text("다음 달") }
    }
}

@Composable
internal fun MonthAgenda(
    month: String, today: String, entries: List<Entry>, selected: String?, select: (String) -> Unit,
    open: (String) -> Unit, add: (String) -> Unit,
) {
    val days = entries.groupBy { it.day }
    val initial = firstScheduleDay(month, today, entries)
    val day = selected ?: initial
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${month.take(4)}년 ${month.takeLast(2).toInt()}월", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        TextButton({ select(if (day.isEmpty()) initial else "") }) {
            Text(if (day.isEmpty()) "날짜별 보기" else "한 달 전체")
        }
    }
    MonthGrid(month, days, day, select)
    if (day.isBlank() && days.isEmpty()) Text("등록된 일정이 없어요.")
    val visible = if (day.isBlank()) {
        entries.filter { it.visibleInOverview("$month-01") }.groupBy { it.day }
    } else mapOf(day to days[day].orEmpty())
    visible.forEach { (date, list) ->
        key(date) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(date, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (day.isNotBlank() && date.take(4).toInt() in 1900..2100) TextButton({ add(date) }) { Text("+ 할 일") }
            }
            DayAgenda(list, day.isBlank(), open)
        }
    }
}
