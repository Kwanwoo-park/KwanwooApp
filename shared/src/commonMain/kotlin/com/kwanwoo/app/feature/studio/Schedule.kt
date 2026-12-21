package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.organizer.Entry
import com.kwanwoo.app.ui.requestError
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

// The server groups calendar entries and weekly totals by Korean dates, including while travelling.
internal fun serviceDay(now: Instant = Clock.System.now()) = (now + 9.hours).toString().take(10)

internal fun serviceWeek(now: Instant, offset: Int): List<String> {
    val day = (now + 9.hours).epochSeconds.floorDiv(86400L)
    val monday = day - (day + 3).mod(7) + offset * 7L
    return List(7) { Instant.fromEpochSeconds((monday + it) * 86400).toString().take(10) }
}

internal fun JsonObject.calendarEntry() = Entry(str("day"), str("kind"), str("title"), str("link"))

@Composable
internal fun Studio.Schedule(route: FeatureRoute.Studio, todayOnly: Boolean) {
    val now = Clock.System.now()
    var selected by remember { mutableStateOf(route.calendarDay ?: serviceDay(now)) }
    val anchor = Instant.parse("${selected}T00:00:00Z")
    val days = if (todayOnly) listOf(serviceDay(now)) else serviceWeek(anchor, 0)
    if (todayOnly) {
        Strip {
            Action("할 일 추가") { navigate(FeatureRoute.QuickTodo(days.first())) }
            Action("메모 쓰기") { navigate(FeatureRoute.LocalMemo()) }
            Action("모임 열기") { navigate(FeatureRoute.Studio(StudioTab.ROOMS)) }
        }
        Load("/focus") { result ->
            val stats = result.jsonObject
            Tile("오늘 집중 ${stats.num("today")}분") {
                Action(if (stats.num("remaining") > 0) "타이머 보기" else "집중 시작") {
                    navigate(FeatureRoute.Studio(StudioTab.FOCUS))
                }
            }
        }
    } else {
        val thisMonday = Instant.parse("${serviceWeek(now, 0).first()}T00:00:00Z")
        val weeksAgo = (thisMonday - Instant.parse("${days.first()}T00:00:00Z")).inWholeDays.toInt() / 7
        fun move(weeks: Int) {
            selected = if (weeks == 0) serviceDay(now) else serviceDay(anchor + (weeks * 7).days)
            route.calendarDay = selected
        }
        Strip {
            Action("지난주") { move(-1) }
            Action("이번 주") { move(0) }
            Action("다음 주") { move(1) }
            if (weeksAgo in 0..52) Action("주간 회고") {
                navigate(FeatureRoute.Week().apply { this.offset = weeksAgo })
            }
        }
    }
    days.groupBy { it.take(7) }.forEach { (month, dates) ->
        key(month) {
            Load("/month/$month") { result ->
                val byDate = result.jsonObject.list("entries").groupBy { it.str("day") }
                dates.forEach { date ->
                    val label = if (todayOnly) "오늘" else "${"월화수목금토일"[days.indexOf(date)]}요일"
                    val entries = byDate[date].orEmpty().map { it.calendarEntry() }
                    if (!todayOnly && entries.isEmpty()) {
                        Text("$date · $label", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider()
                    } else key(date) {
                        Tile("$date · $label") { DayAgenda(entries, false, source) }
                    }
                }
            }
        }
    }
}

internal fun focusPath(minutes: Int, kind: String, id: Long): String {
    require(minutes in 5..90 && kind in setOf("TODO", "TASK") && id > 0)
    return "/focus/target?minutes=$minutes&kind=$kind&id=$id"
}

@Composable
internal fun Studio.MyTasks() {
    Load("/focus/targets") { list ->
        val targets = list.jsonArray.map { it.jsonObject }
        for (kind in listOf("TODO", "TASK")) {
            Tile(if (kind == "TODO") "개인 할 일" else "담당 그룹 할 일") {
                val rows = targets.filter { it.str("kind") == kind }
                if (rows.isEmpty()) Text("진행할 일이 없어요.")
                rows.forEach { row ->
                    val id = row.num("id")
                    TextButton({
                        if (kind == "TODO") navigate(FeatureRoute.SelectedTodo(id))
                        else navigate(FeatureRoute.Studio(StudioTab.ROOMS, row.str("room"), "TASK/$id"))
                    }) { Text(row.str("title")) }
                    Text("이번 주 ${row.num("minutes")}분")
                    Action("25분 집중", !busy) {
                        change(focusPath(25, kind, id), "POST") { navigate(FeatureRoute.Studio(StudioTab.FOCUS)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Studio.FocusStart(minutes: Int?) {
    var target by remember { mutableStateOf<JsonObject?>(null) }
    var choosing by remember { mutableStateOf(false) }
    Action(target?.str("title") ?: "자유 집중 · 할 일 선택") { choosing = !choosing }
    if (choosing) {
        TextButton({ target = null; choosing = false }) { Text("자유 집중") }
        Load("/focus/targets") { list ->
            list.jsonArray.forEach {
                val item = it.jsonObject
                val kind = if (item.str("kind") == "TASK") "그룹" else "개인"
                TextButton({ target = item; choosing = false }) { Text("$kind · " + item.str("title")) }
            }
        }
    }
    Action("집중 시작", !busy && minutes != null && minutes in 5..90) {
        val path = target?.let { focusPath(requireNotNull(minutes), it.str("kind"), it.num("id")) } ?: "/focus?minutes=$minutes"
        change(path, "POST")
    }
}

@Composable
internal fun FocusBreakdown(api: KwanwooApi, offset: Int, unauthorized: () -> Unit) {
    val supported by api.serverFeatures.collectAsState()
    if (MobileFeature.STUDIO.key !in supported) return
    var rows by remember(offset) { mutableStateOf<List<JsonObject>?>(null) }
    var error by remember(offset) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(offset, retry) {
        try {
            error = null
            rows = api.studio("/focus/week?weeksAgo=$offset").jsonArray.map { it.jsonObject }
        } catch (failure: Exception) {
            error = failure.requestError("집중 내역을 불러오지 못했습니다", unauthorized)
        }
    }
    if (error != null) TextButton({ retry++ }) { Text("$error · 다시 시도") }
    else if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    rows?.let { items ->
        Text("집중 합계 ${items.sumOf { it.num("minutes") }}분", style = MaterialTheme.typography.titleMedium)
        items.forEach {
            val label = when (it.str("kind")) {
                "TODO" -> "개인"
                "TASK" -> "그룹"
                else -> "자유 집중"
            }
            Text(listOf(label, it.str("title"), "${it.num("minutes")}분").filter(String::isNotBlank).joinToString(" · "))
        }
        HorizontalDivider()
    }
}
