package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlinx.serialization.json.*
import kotlin.time.Instant

internal fun JsonObject.child(field: String) = get(field) as? JsonObject

// The dates already come from the Korean service calendar. Avoid applying the device time zone again.
internal fun activityWeeks(start: String): List<List<String>> {
    val first = Instant.parse(start+"T00:00:00Z").epochSeconds.floorDiv(86400L)
    val offset = (first + 3).mod(7)
    return List(53) { week ->
        List(7) { row ->
            val index = week * 7 + row - offset
            if (index in 0 until 365) Instant.fromEpochSeconds((first + index) * 86400).toString().take(10) else ""
        }
    }
}

@Composable
internal fun Heatmap(data: JsonObject, personal: Boolean, onDay: (String) -> Unit = {}) {
    val weeks = remember(data) { activityWeeks(data.str("start")) }
    val counts = remember(data) { data.list("days").associateBy { it.str("date") } }
    var selected by remember(data) { mutableStateOf(data.str("today")) }
    val colors = MaterialTheme.colorScheme
    val streak = data.getValue("streak").jsonObject
    Text("활동 " + data.num("activeDays") + "일 · " + data.num("total") + "회")
    Text("현재 " + streak.num("current") + "일 연속 · 최장 " + streak.num("longest") + "일 연속")
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = weeks.lastIndex)
    LazyRow(Modifier.fillMaxWidth(), state = scroll, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        items(weeks.size) { index ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val month = weeks[index].firstOrNull { it.endsWith("-01") }?.substring(5, 7)
                Text(month ?: " ", style = MaterialTheme.typography.labelSmall)
                weeks[index].forEach { day ->
                    val count = counts[day]?.num("count") ?: 0L
                    val shade = lerp(colors.surfaceVariant, colors.primary, count.coerceIn(0L,4L)/4f)
                    val shape = RoundedCornerShape(4.dp)
                    if (day.isEmpty()) Spacer(Modifier.size(19.dp))
                    else Box(Modifier.size(19.dp).background(shade, shape)
                        .then(if (selected == day) Modifier.border(2.dp, colors.onSurface, shape) else Modifier)
                        .clickable { selected = day; onDay(day) }.semantics { contentDescription = "$day · ${count}회" })
                }
            }
        }
    }
    val entry = counts[selected]
    fun count(field: String) = entry?.num(field) ?: 0L
    Text("$selected · 인증 " + count("checks") + if (personal) " · 할 일 " + count("tasks") +
        " · 글 " + count("posts") + " · 집중 " + count("focus") else "회", style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun Studio.Activity(route: FeatureRoute.Studio) {
    var filter by remember { mutableStateOf("all") }
    var day by remember(filter) { mutableStateOf("") }
    Strip {
        mapOf("all" to "전체","checks" to "인증","tasks" to "할 일","posts" to "게시글","focus" to "집중").forEach { (k,v) ->
            FilterChip(filter == k, { filter = k }, label = { Text(v) })
        }
    }
    Load("/activity?type=$filter") { result ->
        Tile("내 활동 · 최근 365일") {
            Heatmap(result.jsonObject, true) { day = it }
            if (day.isNotEmpty()) Load("/activity/$day?type=$filter",allowEmpty = true) { events ->
                if (events.jsonArray.isEmpty()) Text("활동이 없는 날이에요.")
                events.jsonArray.forEach { raw ->
                    val e = raw.jsonObject
                    val label = e.str("type")+" · "+e.str("title")
                    if (e.str("url").isNotBlank()) Action(label) { source(e.str("url")) } else Text(label)
                }
            }
            Text("한국 시간 기준으로 완료한 할 일과 집중 세션, 게시글과 챌린지 인증을 집계합니다.")
            Strip {
                Action("챌린지") { route.tab = StudioTab.CHALLENGES }
            }
        }
    }
}

@Composable
internal fun Studio.MyPostPicker(label: String, choose: (JsonObject) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Action(if (show) "검색 닫기" else label) { show = !show }
    if (!show) return
    var text by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    Input("내 게시글 검색",text) { text = it.take(80) }
    Action("검색") { page = 0; query = text.trim() }
    Load("/profile/posts?q=${query.encoded()}&page=$page",allowEmpty = true) { data ->
        if (data.jsonArray.isEmpty()) Text("게시글이 없어요.")
        data.jsonArray.forEach { row ->
            val post = row.jsonObject
            Action("#"+post.str("key")+" · "+post.str("title")) { choose(post); show = false }
        }
        PageControls(page, data.jsonArray.size == 50) { page = it }
    }
}
