package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.koreanTime
import kotlinx.serialization.json.*
import kotlin.math.round
import kotlin.math.roundToLong
import kotlin.time.Clock
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile

private val metrics = mapOf("usedBytes" to "서버 메모리", "rssBytes" to "JVM RSS", "heapBytes" to "힙",
    "nonHeapBytes" to "비힙", "swapBytes" to "스왑", "redisBytes" to "Redis", "kafkaBytes" to "Kafka RSS",
    "cpu" to "CPU", "sockets" to "STOMP 연결")

internal fun weightedAverage(rows: List<JsonObject>, metric: String): Double? {
    var sum = 0.0
    var count = 0L
    for (point in rows) {
        val value = point.str(metric).toDoubleOrNull() ?: continue
        val samples = point.num("samples")
        sum += value * samples
        count += samples
    }
    return if (count > 0) sum / count else null
}

private fun display(metric: String, value: Double?) = when {
    value == null -> "미측정"
    metric.endsWith("Bytes") -> "${round(value * 10 / 1048576) / 10} MB"
    metric == "cpu" -> "${round(value * 10) / 10}%"
    else -> value.roundToLong().toString()
}

@Composable
internal fun StudioPanel.ResourceHistory() {
    var days by remember { mutableIntStateOf(1) }
    var metric by remember { mutableStateOf("usedBytes") }
    Strip {
        for (span in listOf(1, 7, 30)) FilterChip(days == span, { days = span }, { Text(if (span == 1) "24시간" else "${span}일") })
    }
    Strip {
        metrics.forEach { (key, label) -> FilterChip(metric == key, { metric = key }, { Text(label) }) }
    }
    Load("/admin/resources?days=$days") { result ->
        val rows = remember(result) { result.jsonArray.map { it.jsonObject } }
        Tile("${metrics[metric]} 추이") { ResourceChart(rows, days, metric) }
        Text("배포별 평균 · 최근 하루는 5분 간격, 이전은 시간별 평균")
        rows.groupBy { it.str("deployment") }.forEach { (name, points) ->
            Tile(name) {
                metrics.forEach { (key, label) -> Text("$label · " + display(key, weightedAverage(points, key))) }
                Text("GC 합계 ${points.sumOf { it.num("gcCount") }}회 · ${points.sumOf { it.num("gcMillis") }}ms")
            }
        }
    }
}

@Composable
private fun ResourceChart(rows: List<JsonObject>, days: Int, metric: String) {
    val data = rows.mapNotNull { it.str(metric).toDoubleOrNull() }
    if (data.isEmpty()) {
        Text("측정된 값이 없습니다.")
        return
    }
    val peak = data.max()
    val end = remember(rows) { Clock.System.now().toEpochMilliseconds() }
    val width = days * 86_400_000L
    val start = end - width
    val color = MaterialTheme.colorScheme.primary
    val boundary = MaterialTheme.colorScheme.tertiary
    Text("최근 ${display(metric, data.first())} · 평균 ${display(metric, weightedAverage(rows, metric))} · 최대 ${display(metric, peak)}")
    Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = "${metrics[metric]} 시간별 추이" }) {
        var previous: Offset? = null
        var last: JsonObject? = null
        for (point in rows.asReversed()) {
            val value = point.str(metric).toDoubleOrNull()
            if (value == null) {
                previous = null
                continue
            }
            val at = point.num("sampledAt")
            val x = ((at - start).toDouble() / width).toFloat().coerceIn(0f, 1f) * size.width
            val y = 4f + (1 - value / peak.coerceAtLeast(1.0)).toFloat() * (size.height - 8f)
            val pos = Offset(x, y)
            val prior = last
            if (previous != null && prior != null) {
                val gapLimit = if (prior.flag("hourly")) 7_500_000L else 690_000L
                if (point.str("deployment") != prior.str("deployment")) {
                    drawLine(boundary, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                } else if (at - prior.num("sampledAt") < gapLimit) drawLine(color, previous, pos, 1.5.dp.toPx())
            }
            drawCircle(color, 1.5.dp.toPx(), pos)
            previous = pos
            last = point
        }
    }
    Text("${koreanTime(start)} ~ ${koreanTime(end)} (한국) · 세로선은 배포 변경")
}
