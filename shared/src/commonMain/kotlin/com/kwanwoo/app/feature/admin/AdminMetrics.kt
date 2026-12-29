package com.kwanwoo.app.feature.admin

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.ui.RemotePanel
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.math.roundToLong

private fun percent(value: Long, total: Long): String {
    if (total == 0L) return "집계 전"
    val ratio = (value * 1000.0 / total).roundToLong()
    return "${ratio / 10}.${ratio % 10}%"
}

private val cacheNames = mapOf(
    "unread" to "안 읽은 알림", "groups" to "알림 그룹", "active" to "활동",
    "chat" to "채팅", "people" to "팔로우 추천", "interests" to "관심 게시글",
)

@Composable
internal fun CacheStats(data: JsonObject) {
    Text("서비스 Redis · 기능별 캐시 통계")
    val rows = data.filterValues { it is JsonObject }
    if (rows.isEmpty()) Text("아직 캐시 조회가 없습니다.")
    rows.forEach { (name, entry) ->
        val stats = entry.jsonObject
        val hits = stats.num("hits")
        val misses = stats.num("misses")
        Tile(cacheNames[name] ?: name) {
            Text("적중률 ${percent(hits, hits + misses)}")
            Text("적중 $hits · 미적중 $misses · 오류 ${stats.num("failures")}")
            Text("표본 크기 " + (stats["sampleBytes"]?.jsonPrimitive?.longOrNull?.let { "$it B" } ?: "미측정"))
        }
    }
}

private val activityNames = mapOf(
    "LOGIN" to "로그인", "SIGNUP" to "가입", "BOARD" to "게시글", "EDIT" to "게시글 변경", "VIEW" to "게시글 조회",
    "LIKE" to "반응", "UNLIKE" to "반응 취소", "COMMENT" to "댓글", "REMOVE_COMMENT" to "댓글 삭제",
    "SAVE" to "북마크", "UNSAVE" to "북마크 취소", "SHARE" to "공유", "TALK" to "텍스트 채팅",
    "IMAGE" to "이미지 채팅", "TODO" to "할 일 완료", "DIARY" to "일기", "MEMO" to "메모", "REPORT" to "신고",
    "CLOSE_REPORT" to "신고 종료", "TRANSFER" to "이체·결제", "REVERSE" to "거래 취소", "NOTIFICATION" to "알림 발행 요청",
)

@Composable
internal fun ActivityStats(
    data: JsonObject, panel: RemotePanel, go: (AdminQuery) -> Unit, confirm: (Confirmation) -> Unit,
) {
    val summary = data.getValue("summary").jsonObject
    val job = data.getValue("replay").jsonObject
    Tile("활동 통계 · 수집 시작 이후") {
        Text("오늘 ${summary.num("daily")}명 · 7일 ${summary.num("weekly")}명 · 30일 ${summary.num("monthly")}명")
        Text("전날 대비 재방문율 ${percent(summary.num("returning"), summary.num("yesterday"))}")
        Text("30일 가입 후 글 작성률 ${percent(summary.num("published"), summary.num("signedUp"))}")
        Text("오늘 알림 발행 요청 ${summary.num("notifications")}건")
    }
    val running = job.str("state") == "RUNNING"
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(running, lifecycle) {
        if (running && lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
            while (true) {
                delay(5_000)
                if (!panel.busy) panel.reload()
            }
        }
    }
    val label = when (job.str("state")) {
        "IDLE" -> "대기"
        "RUNNING" -> "복구 중"
        "DONE" -> "완료"
        "PARTIAL" -> "일부 실패"
        "FAILED" -> "실패"
        else -> "확인 필요"
    }
    Tile("활동 복구 · $label") {
        Text("읽음 ${job.num("scanned")} · 복원 ${job.num("restored")} · 게시글 ${job.num("indexed")} · 오류 ${job.num("failed")}")
        Action("보관된 활동 다시 읽기", !running && !panel.busy) {
            confirm(Confirmation("Kafka의 보관된 활동을 다시 읽고 공개 게시글 검색어를 재생성할까요?") {
                replayActivity()
            })
        }
    }
    (data["estimates"] as? JsonObject)?.let { stats ->
        Tile("Redis 추정 활동자") {
            Text("오늘 ${stats.num("daily")}명 · 7일 ${stats.num("weekly")}명 · 30일 ${stats.num("monthly")}명")
            Text("실시간 급증 신호 · 신고 ${stats.num("reportSignals")}건 · 이체 ${stats.num("transferSignals")}건")
        }
    }
    Tile("검토할 활동") {
        val alerts = summary.list("alerts")
        if (alerts.isEmpty()) Text("기준을 넘은 항목이 없습니다.")
        alerts.forEach { alert ->
            val id = alert.num("reference")
            Text("${alert.str("label")} · ${alert.num("total")}건")
            if (alert.str("link").startsWith("/admin/report?") && id > 0) {
                Action("신고 #$id") { go(AdminQuery(Section.REPORT, mapOf("reportId" to id.toString()))) }
            } else Text("거래 #$id")
        }
    }
    val chat = summary.getValue("chat").jsonObject
    Tile("채팅 활동") {
        Text("채팅방 ${chat.num("rooms")}개 · 작성자 ${chat.num("authors")}명")
        Text("텍스트 ${chat.num("texts")}건 · 이미지 ${chat.num("images")}건 · 최근 1분 ${chat.num("lastMinute")}건")
        val hours = chat["hourly"]?.jsonArray.orEmpty()
        var expanded by remember { mutableStateOf(false) }
        if (hours.isNotEmpty()) Action(if (expanded) "접기" else "시간별 메시지") { expanded = !expanded }
        if (expanded) hours.asReversed().forEachIndexed { i, count ->
            Text("${i + 1}시간 전부터 1시간 · ${count.jsonPrimitive.long}건")
        }
    }
    Tile("오늘의 기능별 활동") {
        val features = summary.getValue("features").jsonObject
        if (features.isEmpty()) Text("아직 집계된 활동이 없습니다.")
        features.forEach { (name, count) -> Text("${activityNames[name] ?: name} · ${count.jsonPrimitive.long}건") }
    }
}
