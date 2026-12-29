package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.navigation.traceFormat
import kotlinx.serialization.json.*
import kotlin.time.Instant

private const val VIDEO_PAGE_SIZE = 24
private const val BYTES_PER_MB = 1024 * 1024
private val featureNames = mapOf(
    "club" to "옥상 클럽",
    "cinema" to "상영회",
    "videos" to "영상 기록·참여",
    "groups" to "그룹 할 일",
    "sharing" to "메모 공유",
)

private enum class OpsSection(val label: String) {
    OVERVIEW("현황"), AUDITS("관리 이력"), PERFORMANCE("API 성능"),
    CHAT("채팅 · 통화"), MAINTENANCE("점검 예약"), REVIEW("대기 · 오류"), RESOURCES("자원"), JOBS("예약 작업"), TRACES("요청 추적"), ANALYTICS("시청 통계")
}

@Composable
internal fun StudioPanel.Ops(trace: String) {
    var section by remember(trace) {
        mutableStateOf(if (traceFormat.matches(trace)) OpsSection.TRACES else OpsSection.OVERVIEW)
    }
    Strip {
        OpsSection.entries.forEach { FilterChip(it == section, { section = it }, { Text(it.label) }, enabled = !busy) }
    }
    when (section) {
        OpsSection.MAINTENANCE -> Load("/admin/ops") { MaintenanceEditor(it.jsonObject["maintenance"] as? JsonObject) }
        OpsSection.REVIEW -> WorkReview()
        OpsSection.RESOURCES -> ResourceHistory()
        OpsSection.JOBS -> Jobs()
        OpsSection.TRACES -> Traces(trace)
        OpsSection.OVERVIEW -> Overview { section = it }
        OpsSection.AUDITS -> AuditSearch()
        OpsSection.PERFORMANCE -> RoutePerformance()
        OpsSection.ANALYTICS -> Analytics()
        OpsSection.CHAT -> Load("/admin/ops") { ChatOperations(it.jsonObject["chatClients"] as? JsonObject) }
    }
}

@Composable
private fun StudioPanel.Overview(open: (OpsSection) -> Unit) {
    Load("/admin/ops/overview") { Health(it.jsonObject) }
    Load("/admin/ops") { result ->
        val data = result.jsonObject
        Audience(data)
        Tile("기능 관리") {
            data.getValue("flags").jsonObject.forEach { (name, value) ->
                FeatureToggle(name, value.jsonPrimitive.boolean)
            }
        }
        Storage(data)
        Tile("배포별 비교") {
            data.list("builds").forEach { build ->
                val release = "${build.str("label")} · ${build.str("at").shortDate()}"
                val percent = (10000L * build.num("errors") / build.num("amount").coerceAtLeast(1))
                val heap = build.num("peakHeap").takeIf { it > 0 }?.let { "${it / BYTES_PER_MB} MB" } ?: "미측정"
                Text("$release · ${build.num("latency")}ms · 5xx ${build.num("errors")}/${build.num("amount")}")
                Text("실패율 ${percent / 100}.${(percent % 100).toString().padStart(2, '0')}% · 최대 힙 $heap")
            }
        }
        Tile("검색 범위별 처리 시간") {
            data.list("search").forEach { timing ->
                Text("${timing.str("scope")} · ${timing.num("calls")}건 · 평균 ${timing.str("averageMs")}ms")
            }
        }
        Tile("API · 최근 15분") {
            Action("경로 검색 · 정렬") { open(OpsSection.PERFORMANCE) }
            data.list("routes").take(5).forEach { route ->
                val usage = "${route.str("route")} · ${route.num("calls")}건"
                Text("$usage · 평균 ${route.num("averageMs")}ms · p95 ${route.num("p95")} · p99 ${route.num("p99")}")
                Text("5xx ${route.num("failed")}건 · 429 ${route.num("limited")}건")
            }
        }
        Tile("최근 관리 작업") {
            Action("전체 이력 검색") { open(OpsSection.AUDITS) }
            data.list("audits").take(5).forEach { audit ->
                val actor = "${audit.str("at").shortDate()} · #${audit.num("actor")}"
                Text("$actor · ${audit.str("label")} · ${audit.num("amount")}")
            }
        }
    }
}

@Composable
private fun Health(data: JsonObject) {
    val sample = data["sample"] as? JsonObject
    val checked = sample?.str("checkedAt").orEmpty()
    fun epoch(time: String) = Instant.parse(time + "+09:00").toEpochMilliseconds()
    val elapsed = runCatching { epoch(data.str("at")) - epoch(checked) }.getOrNull()
    val stale = elapsed != null && elapsed > 60_000
    val status = when {
        checked.isBlank() -> "첫 점검 대기"
        elapsed == null -> "점검 시각 확인 불가"
        stale -> "점검 지연"
        (sample?.get("alerts") as? JsonArray)?.isNotEmpty() == true -> "경보 발생"
        else -> "경보 없음"
    }
    val stopped = (data["flags"] as? JsonObject)?.values?.count { it.jsonPrimitive.booleanOrNull == false } ?: 0
    Tile("운영 현황 · $status") {
        if (checked.isNotBlank()) Text("마지막 경보 점검 ${checked.shortDate()} · 한국 시간")
        if (stale) Text("1분 넘게 점검 결과가 없습니다. 예약 작업에서 OpsMonitor.check를 확인하세요.",
            color = MaterialTheme.colorScheme.error)
        Text("미확인 장애 ${data.num("unacknowledged")}건 · 최근 1분 5xx ${data.num("recentFailures")}건")
        Text("직전 실행 실패 ${data.num("failedJobs")}개 · 중지한 기능 ${stopped}개")
    }
}

@Composable
private fun Audience(data: JsonObject) {
    val audience = data.getValue("audience").jsonObject
    Tile("경보 및 이용 현황") {
        data["alerts"]?.jsonArray?.forEach { alert ->
            Text(alert.jsonPrimitive.content, color = MaterialTheme.colorScheme.error)
        }
        Text("오늘 ${audience.num("dau")}명 · 7일 ${audience.num("wau")}명 · 30일 ${audience.num("mau")}명")
        Text("전일 대비 재방문 ${audience.num("returning")}%")
        audience["usage"]?.jsonObject?.forEach { (name, percent) -> Text("$name $percent%") }
    }
}

@Composable
private fun StudioPanel.FeatureToggle(name: String, enabled: Boolean) {
    val label = featureNames[name] ?: name
    val status = if (enabled) "사용 중" else "중지됨"
    var confirm by remember(name, enabled) { mutableStateOf(false) }
    Action("$label · $status", enabled = !busy) { confirm = true }
    if (!confirm) return

    AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("$label 설정을 바꿀까요?") },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                change("/admin/flags/${name.encoded()}?enabled=${!enabled}")
            }) { Text("변경") }
        },
        dismissButton = {
            TextButton(onClick = { confirm = false }) { Text("취소") }
        },
    )
}

@Composable
private fun Storage(data: JsonObject) {
    Tile("연결과 저장 용량") {
        (data["pool"] as? JsonObject)?.let { pool ->
            Text("연결 ${pool.num("active")}/${pool.num("max")} · 유휴 ${pool.num("idle")} · 대기 ${pool.num("waiting")}")
        }
        val sizes = data.list("sizes")
        var expanded by remember { mutableStateOf(false) }
        if (sizes.size > 12) Action(if (expanded) "최근 12개만 보기" else "용량 표본 ${sizes.size}개 전체 보기") {
            expanded = !expanded
        }
        (if (expanded) sizes else sizes.take(12)).forEach { size ->
            Text("${size.str("at").shortDate()} · ${size.num("amount") / BYTES_PER_MB} MB")
        }
        val slow = data.list("slow")
        if (data["slow"] !is JsonArray) Text("MySQL 성능 통계를 읽을 수 없습니다.")
        else Text("평균 100ms 이상 쿼리 ${slow.size}개")
        slow.forEach { query ->
            Text("${query.str("query")} · ${query.num("calls")}회 · 평균 ${query.str("averageMs")}ms")
        }
    }
}

@Composable
internal fun StudioPanel.Analytics() {
    var page by remember { mutableIntStateOf(0) }
    if (page > 0) Action("이전") { page-- }
    Load("/admin/video-stats?page=$page") { result ->
        val videos = result.jsonArray
        videos.forEach { item ->
            val video = item.jsonObject
            Tile(video.str("title")) {
                val viewers = video.num("viewers")
                val seconds = video.num("averageSeconds")
                Text("시청자 ${viewers}명 · 평균 ${seconds}초 · 완주 ${video.num("completion")}%")
            }
        }
        if (videos.size == VIDEO_PAGE_SIZE) Action("다음") { page++ }
    }
}
