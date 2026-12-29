package com.kwanwoo.app.feature.studio

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.feature.chat.callOutcomeLabel
import com.kwanwoo.app.feature.chat.callQualityLabel
import com.kwanwoo.app.feature.chat.chatIssueLabels
import kotlinx.serialization.json.JsonObject

// JDBC column labels can be upper-case on a different database.
private fun JsonObject.columns() = JsonObject(mapKeys { it.key.lowercase() })
private fun JsonObject.clientName() = str("platform") + " " + str("app_version")

internal fun JsonObject.callSummary(): List<String> {
    val row = columns()
    return buildList {
        add("${callOutcomeLabel(row.str("outcome"))} · 참여 ${row.num("participants")}건")
        add("복구 ${row.num("recoveries")}회 · 이어받기 ${row.num("transfers")}회")
        val quality = callQualityLabel(row.str("mean_rtt").toDoubleOrNull(), row.str("mean_loss").toDoubleOrNull())
        add(if (quality != null) "평균 $quality" else "품질 미측정")
    }
}

@Composable
internal fun ChatOperations(data: JsonObject?) {
    if (data == null) {
        Text("현재 서버에서 채팅 통계를 제공하지 않습니다.")
        return
    }
    (data["files"] as? JsonObject)?.columns()?.let { files ->
        Tile("현재 보관 중인 파일") {
            val bytes = files.num("retained_bytes")
            Text("${files.num("files")}개 · " + if (bytes < 1024) "$bytes B" else "${bytes / 1024} KiB")
        }
    }
    Tile("통화 참여 기록 · 최근 24시간") {
        val calls = data.list("calls")
        if (calls.isEmpty()) Text("통화 기록이 없습니다.")
        calls.forEachIndexed { index, call ->
            if (index > 0) HorizontalDivider()
            call.callSummary().forEach { Text(it) }
        }
    }
    Tile("활성 기기 · 최근 24시간") {
        val clients = data.list("clients")
        if (clients.isEmpty()) Text("접속한 기기가 없습니다.")
        clients.forEach {
            val client = it.columns()
            Text("${client.clientName()} · ${client.num("clients")}대")
        }
    }
    Tile("오류 보고 · 최근 24시간") {
        val issues = data.list("issues")
        if (issues.isEmpty()) Text("접수된 오류가 없습니다.")
        issues.forEach {
            val issue = it.columns()
            val category = issue.str("category")
            Text("${chatIssueLabels[category] ?: category} · ${issue.clientName()} · ${issue.num("reports")}건")
        }
    }
}
