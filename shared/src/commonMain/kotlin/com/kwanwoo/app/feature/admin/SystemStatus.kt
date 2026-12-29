package com.kwanwoo.app.feature.admin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.koreanClockTime
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.ui.requestError
import io.ktor.client.call.body
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.math.round
import kotlin.time.TimeSource

private val metrics = mapOf(
    "cpuPercent" to "CPU", "memoryPercent" to "메모리", "diskPercent" to "디스크",
    "heapPercent" to "JVM 힙", "usedBytes" to "Redis",
)

internal fun mergeReadings(previous: JsonObject?, response: JsonObject): JsonObject {
    if (previous == null || "resourceHistory" in response) return response
    val series = if (response.num("since") != previous.num("sampledAt") || "since" !in response) {
        // No matching sample after a restart or a long pause. The response is the full recent series.
        response.list("recentHistory")
    } else {
        previous.list("recentHistory").filter { it.num("sampledAt") >= response.num("sampledAt") - 60_000L } +
            response.list("recentHistory")
    }
    return JsonObject((previous + response - "since") + ("recentHistory" to JsonArray(series)))
}

@Composable
internal fun SystemStatus(api: KwanwooApi, revision: Int, unauthorized: () -> Unit) {
    var metric by remember { mutableStateOf("cpuPercent") }
    var shortRange by remember { mutableStateOf(true) }
    val live = shortRange && metric != "usedBytes"
    var paused by remember { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var snapshot by remember(api) { mutableStateOf<JsonObject?>(null) }
    var loaded by remember(api) { mutableIntStateOf(-1) }
    var failure by remember { mutableStateOf<String?>(null) }
    val expired by rememberUpdatedState(unauthorized)

    LaunchedEffect(api, revision, lifecycle, live, paused) {
        if (!lifecycle.isAtLeast(Lifecycle.State.RESUMED) || (paused && loaded == revision)) return@LaunchedEffect
        var summaryAt: kotlin.time.TimeMark? = null
        do {
            val start = TimeSource.Monotonic.markNow()
            val summary = !live || summaryAt == null || summaryAt.elapsedNow().inWholeMilliseconds >= 30_000L
            val period = if (live) 1_000L else 30_000L
            try {
                val response = if (summary) api.authorizedGet(Section.STATUS.path)
                    else api.authorizedGet("/api/admin/system/performance", mapOf("since" to requireNotNull(snapshot).str("sampledAt")))
                val readings = response.body<JsonObject>()
                check(readings.num("result") == 1L && readings.num("sampledAt") > 0)
                snapshot = mergeReadings(snapshot, readings)
                if (summary) summaryAt = start
                loaded = revision
                failure = null
                if (!paused) delay((period - start.elapsedNow().inWholeMilliseconds).coerceAtLeast(0))
            } catch (e: Exception) {
                failure = e.requestError("서버 상태를 조회하지 못했습니다.", expired)
                if ((e as? ApiException)?.statusCode in setOf(401, 403)) {
                    snapshot = null
                    return@LaunchedEffect
                }
                if (!paused) delay(e.retryDelayMillis(5_000L))
            }
        } while (!paused)
    }

    FeatureForm {
        Strip {
            metrics.forEach { (key, label) -> FilterChip(metric == key, { metric = key }, { Text(label) }) }
        }
        Strip {
            FilterChip(live, { shortRange = true }, { Text("60초") }, enabled = metric != "usedBytes")
            FilterChip(!live, { shortRange = false }, { Text("30분") })
            Action(if (paused) "갱신 재개" else "일시 정지") { paused = !paused }
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (snapshot == null && failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        snapshot?.let { data ->
            Tile("${metrics[metric]} · ${if (live) "1초" else "30초"} 간격") { SystemChart(data, metric, live) }
            val details = remember(data) {
                val fields = (data - setOf("recentHistory", "resourceHistory", "since", "result", "sampledAt")).toMutableMap()
                (data["redis"] as? JsonObject)?.let { fields["redis"] = JsonObject(it - "history") }
                JsonObject(fields)
            }
            Tile("시스템 현황") { Details(details, Section.STATUS) }
        }
    }
}

private fun formatReading(value: Double?, bytes: Boolean): String {
    if (value == null) return "미측정"
    if (!bytes) return "${round(value * 10) / 10}%"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var n = value
    var i = 0
    while (n >= 1024.0 && i < units.lastIndex) {
        n /= 1024
        i++
    }
    return "${round(n * 10) / 10} ${units[i]}"
}

@Composable
private fun SystemChart(data: JsonObject, metric: String, live: Boolean) {
    val redis = data["redis"] as? JsonObject
    val bytes = metric == "usedBytes"
    val rows = when {
        bytes -> redis?.takeIf { it.flag("available") }?.list("history").orEmpty()
        live -> data.list("recentHistory")
        else -> data.list("resourceHistory")
    }
    val end = rows.lastOrNull()?.num("sampledAt") ?: 0
    val interval = if (live) 1_000L else 30_000L
    val start = end - interval * 60
    val points = rows.filter { it.num("sampledAt") in start..end }
    fun JsonObject.reading(key: String) = str(key).toDoubleOrNull()?.takeIf {
        it.isFinite() && it >= 0 && (bytes || it <= 100)
    }
    val values = points.mapNotNull { it.reading(metric) }
    if (values.isEmpty()) {
        Text("측정된 값이 없습니다.")
        return
    }
    val peak = values.max()
    val maximum = if (bytes) peak.coerceAtLeast(1.0) else 100.0
    val label = metrics.getValue(metric)
    val latest = formatReading(points.last().reading(metric), bytes)
    val primary = MaterialTheme.colorScheme.primary
    val process = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Text("$label $latest", color = primary)
    if (metric == "cpuPercent") Text("앱 프로세스 ${formatReading(points.last().reading("processPercent"), false)}", color = process)
    Text("평균 ${formatReading(values.average(), bytes)} · 최대 ${formatReading(peak, bytes)}")
    Canvas(Modifier.fillMaxWidth().height(148.dp).semantics { contentDescription = "$label 시간별 추이" }) {
        val height = size.height - 8.dp.toPx()
        for (part in 0..4) {
            val y = 4.dp.toPx() + height * part / 4
            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        fun plot(field: String, color: Color) {
            var last: Offset? = null
            var lastTime = 0L
            for (point in points) {
                val value = point.reading(field)
                if (value == null) {
                    last = null
                    continue
                }
                val at = point.num("sampledAt")
                val x = (at - start).toFloat() / (end - start) * size.width
                val pos = Offset(x, 4.dp.toPx() + (1 - value / maximum).toFloat() * height)
                if (at - lastTime <= interval * 1.8) last?.let { drawLine(color, it, pos, 2.dp.toPx()) }
                drawCircle(color, 1.5.dp.toPx(), pos)
                last = pos
                lastTime = at
            }
        }
        plot(metric, primary)
        if (metric == "cpuPercent") plot("processPercent", process)
    }
    Text("${koreanClockTime(start)} ~ ${koreanClockTime(end)} (한국) · 상한 ${formatReading(maximum, bytes)}",
        style = MaterialTheme.typography.bodySmall)
}
