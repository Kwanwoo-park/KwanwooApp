package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.serialization.json.*

private const val VIDEO_PAGE_SIZE = 24
private const val BYTES_PER_MB = 1024 * 1024
private val featureNames = mapOf(
    "club" to "옥상 클럽",
    "cinema" to "상영회",
    "videos" to "영상 기록·참여",
    "groups" to "그룹 할 일",
    "sharing" to "메모 공유",
)

@Composable
internal fun Studio.Ops() {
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
                Text("$release · ${build.num("latency")}ms · 오류 ${build.num("errors")}/${build.num("amount")}")
            }
        }
        Tile("API · 최근 15분") {
            data.list("routes").forEach { route ->
                val usage = "${route.str("route")} · ${route.num("calls")}건"
                Text("$usage · 평균 ${route.num("averageMs")}ms · p95 ${route.num("p95")} · p99 ${route.num("p99")}")
            }
        }
        Tile("최근 관리 작업") {
            data.list("audits").forEach { audit ->
                val actor = "${audit.str("at").shortDate()} · #${audit.num("actor")}"
                Text("$actor · ${audit.str("label")} · ${audit.num("amount")}")
            }
        }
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
private fun Studio.FeatureToggle(name: String, enabled: Boolean) {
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
            Text("연결 ${pool.num("active")}/${pool.num("max")} · 대기 ${pool.num("waiting")}")
        }
        data.list("sizes").take(12).forEach { size ->
            Text("${size.str("at").shortDate()} · ${size.num("amount") / BYTES_PER_MB} MB")
        }
        data.list("slow").forEach { query ->
            Text("${query.str("query")} · ${query.num("averageMs")}ms")
        }
    }
}

@Composable
internal fun Studio.Analytics() {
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
