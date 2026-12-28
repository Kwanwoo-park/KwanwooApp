package com.kwanwoo.app.feature.hub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.feature.studio.monthWeeks
import com.kwanwoo.app.ui.requestError
import io.ktor.client.call.body
import kotlinx.serialization.Serializable

internal enum class ActivityRange(val label: String) {
    HOUR("최근 1시간"), TODAY("오늘"), WEEK("7일"), PERSONAL("내 추천"), PEOPLE("팔로우 추천"),
    MONTH("이번 달"), THIS_WEEK("이번 주"), DAYS("활동 달력"),
}

@Serializable
private data class Person(val id: Long, val name: String, val mutual: Long)

internal sealed interface ActivityResult {
    data class Links(val items: List<HubItem>) : ActivityResult
    data class Counts(val values: Map<String, Long>) : ActivityResult

    @Serializable
    data class Days(val month: String, val days: Set<Int>) : ActivityResult
}

internal suspend fun KwanwooApi.loadActivity(range: ActivityRange): ActivityResult = when (range) {
    ActivityRange.PEOPLE -> ActivityResult.Links(
        authorizedGet("/api/activity/people").body<List<Person>>().map {
            HubItem("MEMBER", it.id.toString(), it.name, "공통 팔로우 ${it.mutual}명")
        },
    )
    ActivityRange.MONTH, ActivityRange.THIS_WEEK -> {
        val params = mapOf("week" to (range == ActivityRange.THIS_WEEK).toString())
        ActivityResult.Counts(authorizedGet("/api/activity/me", params).body())
    }
    ActivityRange.DAYS -> authorizedGet("/api/activity/days").body<ActivityResult.Days>()
    ActivityRange.HOUR, ActivityRange.TODAY, ActivityRange.WEEK, ActivityRange.PERSONAL -> ActivityResult.Links(
        authorizedGet("/api/activity/posts", mapOf("range" to range.name)).body<List<ActivityPost>>().map {
            HubItem("BOARD", it.boardId.toString(), it.author, it.text.ifBlank { "사진 게시글" })
        },
    )
}

private val discovery = listOf(ActivityRange.HOUR, ActivityRange.TODAY, ActivityRange.WEEK,
    ActivityRange.PERSONAL, ActivityRange.PEOPLE)
private val personal = listOf(ActivityRange.MONTH, ActivityRange.THIS_WEEK, ActivityRange.DAYS)

@Composable
internal fun FeedActivity(
    api: KwanwooApi, revision: Int, showPersonal: Boolean, expired: () -> Unit, open: suspend (HubItem) -> Unit,
) {
    val choices = if (showPersonal) personal else discovery
    var selected by rememberSaveable(showPersonal) { mutableStateOf(choices.first().name) }
    val range = choices.firstOrNull { it.name == selected } ?: choices.first()
    var attempt by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { option ->
                FilterChip(range == option, { selected = option.name }, label = { Text(option.label) })
            }
        }
        key(api, revision, range, attempt) {
            var result by remember { mutableStateOf<ActivityResult?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                try {
                    result = api.loadActivity(range)
                } catch (e: Exception) {
                    error = if ((e as? ApiException)?.statusCode == 404) "이 서버에서는 아직 지원하지 않는 기능입니다."
                    else e.requestError("활동 정보를 불러오지 못했습니다", expired)
                }
            }
            when (val value = result) {
                null -> if (error != null) FeatureError(error) { attempt++ }
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                is ActivityResult.Links -> if (value.items.isEmpty()) {
                    Text(if (range == ActivityRange.PEOPLE) "공통으로 팔로우하는 회원이 없습니다." else "표시할 게시글이 없습니다.")
                } else {
                    HubSections(listOf(HubSection("", value.items)), expired, open)
                }
                is ActivityResult.Counts -> ActivityCounts(value.values)
                is ActivityResult.Days -> ActivityCalendar(value)
            }
        }
    }
}

private val activityLabels = mapOf(
    "BOARD" to "게시글", "COMMENT" to "댓글", "TALK" to "텍스트 채팅", "IMAGE" to "이미지 채팅",
    "TODO" to "할 일 완료", "DIARY" to "일기", "MEMO" to "메모", "LIKE" to "반응",
    "SAVE" to "북마크", "SHARE" to "공유", "VIEW" to "게시글 조회",
)

@Composable
private fun ActivityCounts(values: Map<String, Long>) {
    activityLabels.forEach { (name, label) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, Modifier.weight(1f))
            Text("${values[name] ?: 0}건", style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ActivityCalendar(data: ActivityResult.Days) {
    val colors = MaterialTheme.colorScheme
    val weeks = remember(data.month) { monthWeeks(data.month) }
    Text("${data.month} · 활동한 날 ${data.days.size}일", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth()) {
        for (day in "일월화수목금토") Text(day.toString(), Modifier.weight(1f), textAlign = TextAlign.Center)
    }
    weeks.forEach { week ->
        Row(Modifier.fillMaxWidth()) {
            for (date in week) {
                val day = date.takeLast(2).toIntOrNull()
                if (day == null) {
                    Spacer(Modifier.weight(1f))
                    continue
                }
                val active = day in data.days
                Surface(
                    Modifier.weight(1f).padding(horizontal = 1.dp).semantics {
                        contentDescription = "$day" + if (active) "일 활동함" else "일"
                    },
                    color = if (active) colors.primary else colors.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(day.toString(), Modifier.padding(vertical = 6.dp), textAlign = TextAlign.Center)
                }
            }
        }
    }
}
