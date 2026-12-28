package com.kwanwoo.app.feature.admin

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.feature.studio.*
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
