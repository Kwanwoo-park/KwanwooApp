package com.kwanwoo.app.feature.admin

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.ui.RemotePanel
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

@Composable
internal fun RefreshAfter(page: AdminPage, seconds: Int, panel: RemotePanel) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    // Each successful response starts its own delay, so slow requests cannot overlap.
    LaunchedEffect(page, lifecycle, seconds) {
        if (lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
            delay(seconds * 1_000L)
            panel.reload()
        }
    }
}

internal class KafkaSearch {
    var groups by mutableStateOf(false)
    var topic by mutableStateOf("")
    var group by mutableStateOf("")
}

internal fun LazyListScope.kafkaResults(search: KafkaSearch, data: JsonObject) {
    val groups = search.groups
    val field = if (groups) "groupId" else "topic"
    val label = if (groups) "소비자 그룹" else "토픽"
    val input = if (groups) search.group else search.topic
    val rows = data.list(if (groups) "consumerGroups" else "topics")
    val matches = rows.filter { it.str(field).contains(input.trim(), ignoreCase = true) }
    item {
        Tile("Kafka 탐색") {
            Strip {
                FilterChip(!groups, { search.groups = false }, { Text("토픽") })
                FilterChip(groups, { search.groups = true }, { Text("소비자 그룹") })
            }
            Field(input, "$label 검색") { if (groups) search.group = it else search.topic = it }
            Text("전체 ${rows.size}개 중 ${matches.size}개 일치")
        }
    }
    items(matches, key = { field + it.str(field) }) { row ->
        Tile(row.str(field)) { Details(row, row.str(field)) }
    }
}

@Composable
internal fun PreviousBlock(row: JsonObject) {
    val rule = if (row.str("rule") == "LOGIN_FAILURES") "로그인 실패" else "반복 4xx"
    Tile(row.str("ipAddress") + " · 현재 미적용") {
        Text("$rule · ${row.str("blockedAt").take(19).replace('T', ' ')}")
        if (row.str("firstErrorStatus").isNotBlank()) {
            Text("${row.str("firstErrorStatus")} ${row.str("firstErrorPath")} → ${row.str("httpStatus")} ${row.str("requestPath")}")
        }
    }
}

internal fun JsonObject.selectableWord() = num("id") > 0 && str("status") in setOf("PROPOSAL", "EXAMINE")

@Composable
internal fun WordActions(ids: List<Long>, label: String, confirm: (Confirmation) -> Unit, enabled: Boolean) {
    mapOf("examine" to "검토", "approval" to "승인").forEach { (code, title) ->
        Action(if (ids.size > 1) "${ids.size}건 $title" else title, enabled) {
            confirm(Confirmation("$label\n$title 작업을 실행할까요?") {
                val result = authorizedRequest("/api/admin/forbidden/word/change/$code", HttpMethod.Patch) {
                    setBody(mapOf("idList" to ids))
                }.body<JsonObject>()
                if (result.num("result") <= 0) throw ApiException("변경한 항목이 없습니다. 목록을 새로고침해 주세요.")
            })
        }
    }
}
