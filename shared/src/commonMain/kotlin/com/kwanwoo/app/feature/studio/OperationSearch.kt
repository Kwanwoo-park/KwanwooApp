package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import kotlinx.serialization.json.*
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile

internal data class AuditFilter(
    val days: Int = 7, val result: String = "all", val actor: String = "", val path: String = "",
) {
    val error get() = when {
        actor.isNotEmpty() && (!actor.matches(Regex("[1-9][0-9]{0,18}")) || actor.toLongOrNull() == null) ->
            "관리자 ID는 1 이상의 유효한 숫자로 입력하세요."
        path.length > 100 || path.any { it.isWhitespace() || it in "?#" } ->
            "경로는 공백, ?, # 없이 100자까지 입력하세요."
        else -> null
    }

    fun request(cursor: String?) = buildString {
        append("/admin/audits?days=$days&result=$result")
        if (actor.isNotEmpty()) append("&actor=$actor")
        if (path.isNotEmpty()) append("&path=${path.encoded()}")
        if (!cursor.isNullOrEmpty()) append("&cursor=${cursor.encoded()}")
    }
}

@Composable
internal fun StudioPanel.AuditSearch() {
    var applied by remember { mutableStateOf(AuditFilter()) }
    var draft by remember { mutableStateOf(applied) }
    var cursors by remember { mutableStateOf(emptyList<String>()) }
    val dirty = applied != draft
    fun search(filter: AuditFilter) {
        if (filter == applied && cursors.isEmpty()) refresh()
        draft = filter
        applied = filter
        cursors = emptyList()
    }
    Tile("관리 이력") {
        Text("관리자 변경 요청을 한국 시간 기준 최신순으로 30건씩 표시합니다.")
        Strip {
            listOf(1, 7, 30).forEach { day ->
                FilterChip(draft.days == day, { draft = draft.copy(days = day) }, { Text("최근 ${day}일") })
            }
        }
        SearchOptions(draft.result, mapOf("all" to "결과 전체", "success" to "성공", "failed" to "실패")) {
            draft = draft.copy(result = it)
        }
        OutlinedTextField(draft.actor, { draft = draft.copy(actor = it.trim()) },
            label = { Text("관리자 ID") }, singleLine = true)
        OutlinedTextField(draft.path, { draft = draft.copy(path = it.trim()) },
            label = { Text("요청 경로 검색") }, singleLine = true)
        draft.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Strip {
            Action("조회", draft.error == null) { search(draft) }
            Action("초기화") { search(AuditFilter()) }
            if (dirty) Action("수정 취소") { draft = applied }
        }
        if (dirty) Text("변경한 조건을 적용하려면 조회를 눌러 주세요.")
    }
    Load(applied.request(cursors.lastOrNull())) { response ->
        val page = response.jsonObject
        val rows = page.list("items")
        val next = page.str("nextCursor")
        @Composable fun pager() {
            Strip {
                Action("이전", !dirty && cursors.isNotEmpty()) { cursors = cursors.dropLast(1) }
                Text("${cursors.size + 1}쪽 · ${rows.size}건")
                Action("다음", !dirty && next.isNotEmpty()) { cursors = cursors + next }
            }
        }
        pager()
        if (rows.isEmpty()) Text("조건에 맞는 이력이 없습니다.")
        rows.forEach { row ->
            val actor = row.str("actor").let { if (it.isBlank()) "관리자 미기록" else "관리자 #$it" }
            Tile("${row.str("at").take(19).replace('T', ' ')} · $actor") {
                Text(row.str("label"))
                Text("HTTP ${row.num("status")}", color = if (row.num("status") >= 400)
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
        if (rows.size > 6) pager()
    }
}

@Composable
private fun SearchOptions(current: String, choices: Map<String, String>, select: (String) -> Unit) {
    Strip {
        choices.forEach { (value, label) ->
            FilterChip(current == value, { select(value) }, { Text(label) })
        }
    }
}

internal fun matchingRoutes(routes: List<JsonObject>, search: String, filter: String, order: String): List<JsonObject> =
    routes.filter { it.str("route").contains(search.trim(), ignoreCase = true) && (filter.isEmpty() || it.num(filter) > 0) }
        .sortedWith(compareByDescending<JsonObject> { it.str(order).toDoubleOrNull() ?: 0.0 }.thenByDescending { it.num("calls") })

@Composable
internal fun StudioPanel.RoutePerformance() {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var order by remember { mutableStateOf("calls") }
    var count by remember(search, filter, order) { mutableIntStateOf(20) }
    Tile("API 성능 · 최근 15분") {
        OutlinedTextField(search, { search = it }, label = { Text("경로 또는 요청 방식 검색") }, singleLine = true)
        SearchOptions(filter, mapOf("" to "전체 응답", "failed" to "5xx 발생", "limited" to "429 발생")) { filter = it }
        SearchOptions(order, mapOf("calls" to "호출 많은 순", "p95" to "p95 높은 순", "p99" to "p99 높은 순",
            "averageMs" to "평균 응답 느린 순", "failed" to "5xx 많은 순", "limited" to "429 많은 순")) { order = it }
    }
    Load("/admin/ops/performance") { result ->
        val routes = remember(result) { result.jsonObject.list("routes") }
        val rows = remember(routes, search, filter, order) { matchingRoutes(routes, search, filter, order) }
        Text("전체 ${routes.size}개 경로 중 ${rows.size}개 일치")
        rows.take(count).forEach { route ->
            Tile(route.str("route")) {
                Text("${route.num("calls")}건 · 평균 ${route.str("averageMs")}ms")
                Text("p95 ${route.num("p95")}ms · p99 ${route.num("p99")}ms")
                Text("5xx ${route.num("failed")}건 · 429 ${route.num("limited")}건")
            }
        }
        if (rows.size > count) Action("더 보기 (${rows.size - count})") { count += 20 }
    }
}
