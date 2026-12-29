package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.data.KwanwooApi
import kotlinx.serialization.json.*

private val scopes = mapOf("PRIVATE" to "개인", "ROOM" to "채팅방", "LINK" to "링크 초대")

@Composable
internal fun Studio.Challenges(route: FeatureRoute.Studio) {
    val code = route.challengeKey
    if (code.isNotEmpty()) {
        Action("← 챌린지 목록", !busy) { leave { route.challengeKey = "" } }
        val path = "/challenges/$code"
        var page by remember(code) { mutableIntStateOf(0) }
        Load(if (page == 0) path else "$path?page=$page") { result ->
            ChallengeDetails(route, path, result.jsonObject)
            val total = result.jsonObject.num("peopleCount")
            if (total > 20 || page > 0) PageControls(page, total > (page+1)*20) { page = it }
        }
        return
    }
    var adding by remember { mutableStateOf(false) }
    Strip {
        Action(if (adding) "닫기" else "새 챌린지", !busy) { adding = !adding }
        Action("활동 히트맵") { route.tab = StudioTab.ACTIVITY }
    }
    if (adding) {
        CreateChallenge(route)
        return
    }
    Load("/challenges", allowEmpty = true) { list ->
        if (list.jsonArray.isEmpty()) Text("매일 이어갈 목표를 정하거나 함께할 사람을 초대해 보세요.")
        list.jsonArray.forEach { item ->
            val c = item.jsonObject
            Tile(c.str("title")) {
                Text(scopes[c.str("scope")]+" · "+c.str("starts")+" ~ "+c.str("ends"))
                Text(c.str("goal"))
                val state = when {
                    c.flag("ended") -> "종료 · 기록 보기"
                    !c.flag("joined") -> "참여하기"
                    c.flag("today") -> "오늘 인증 완료"
                    c.flag("canCheck") -> "오늘 인증하기"
                    c.str("starts") > serviceDay() -> "시작 예정"
                    else -> "오늘은 쉬는 날"
                }
                Action(state) { route.challengeKey = c.str("code") }
            }
        }
    }
}

@Composable
private fun Studio.CreateChallenge(route: FeatureRoute.Studio) {
    var title by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var start by remember { mutableStateOf<String?>(serviceDay()) }
    var weekdays by remember { mutableStateOf("1234567") }
    var days by remember { mutableStateOf("30") }
    var scope by remember { mutableStateOf("PRIVATE") }
    Tile("새 챌린지") {
        Input("이름", title) { title = it.take(80) }
        Input("매일 실천할 일과 인증 방법", goal, true) { goal = it.take(240) }
        DateChoice("시작일", start, busy) { start = it ?: serviceDay() }
        Input("기간 · 1~365일", days) { days = it.filter { c -> c in '0'..'9' }.take(3) }
        Text("인증 요일")
        Strip {
            "월화수목금토일".forEachIndexed { i, day ->
                val n = (i+1).toString()
                FilterChip(n in weekdays, {
                    weekdays = if (n in weekdays) weekdays.replace(n,"") else (weekdays+n).toList().sorted().joinToString("")
                }, label = { Text(day.toString()) })
            }
        }
        Load("/rooms", allowEmpty = true) { rooms ->
            Strip {
                FilterChip(scope == "PRIVATE", { scope = "PRIVATE" }, label = { Text("나만 보기") })
                FilterChip(scope == "LINK", { scope = "LINK" }, label = { Text("링크 초대") })
                rooms.jsonArray.forEach { item ->
                    val r = item.jsonObject
                    val key = "room/"+r.str("id")
                    FilterChip(scope == key, { scope = key }, label = { Text("채팅방 · "+r.str("name")) })
                }
            }
        }
        if (scope != "PRIVATE") Text("참여자는 서로의 이름과 진행 상황, 오늘의 인증을 볼 수 있어요.")
        Action("만들기", !busy && weekdays.isNotEmpty() && title.isNotBlank() && goal.isNotBlank() && (days.toIntOrNull() ?: 0) in 1..365) {
            val request = buildJsonObject {
                put("title", title)
                put("goal", goal)
                put("start", start)
                put("days", days.toInt())
                put("weekdays", weekdays)
                put("linkOpen", scope == "LINK")
                if (scope.startsWith("room/")) put("room", scope.removePrefix("room/"))
            }
            perform {
                route.challengeKey = studio("/challenges", "POST", request).jsonObject.str("code")
                "챌린지를 만들었어요."
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun Studio.ChallengeDetails(route: FeatureRoute.Studio, path: String, detail: JsonObject) {
    val c = detail.getValue("challenge").jsonObject
    val history = detail.list("history")
    val streak = detail.getValue("streak").jsonObject
    val people = detail.list("people")
    val room = detail.str("room")
    val joined = c.flag("joined")
    val ended = c.flag("ended")
    val shared = c.str("scope") != "PRIVATE"
    val clipboard = LocalClipboardManager.current
    val days = c.num("days").coerceAtLeast(1)
    fun rate(count: Long) = ((count * 100 + days / 2) / days).toString() + "%"
    Tile(c.str("title")) {
        val period = if (c.str("ends") < c.str("starts")) "시작 전 종료" else c.str("starts")+" ~ "+c.str("ends")
        Text(scopes[c.str("scope")]+" · "+period)
        Text(c.str("goal"))
        val dayNames = c.str("weekdays").mapNotNull { "월화수목금토일".getOrNull(it - '1') }.joinToString(" ")
        if (dayNames.isNotBlank()) Text("인증 요일 · $dayNames")
        if (ended && joined) Text("최종 달성률 " + rate(history.size.toLong()))
        if (ended) Text("종료된 챌린지예요.")
        if (room.isNotBlank()) Action("채팅방 열기") { source("/chat/chatRoom?roomId="+room.encoded()) }
        if (c.str("scope") == "LINK" && !ended) Action("초대 링크 복사") {
            clipboard.setText(AnnotatedString(KwanwooApi.BASE_URL+"/studio#challenges/"+c.str("code")))
            message = "초대 링크를 복사했어요."
        }
        if (joined) {
            Text("나의 인증 " + history.size + " / " + c.num("days") + "일")
            LinearProgressIndicator(progress = { history.size.toFloat()/c.num("days").coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            Text((if (ended) "최종 " else "현재 ") + streak.num("current") + "일 연속 · 최장 " + streak.num("longest") + "일 연속")
        } else if (!ended) ConfirmButton("참여하기", "이름과 달성 일수, 오늘의 인증을 참여자들과 공유할까요?", !busy) {
            change("$path/participation", data = buildJsonObject { put("join", true) })
        }
    }
    if ((c.flag("canClose") || c.flag("owner")) && !ended)
        ConfirmButton("챌린지 종료", "기록을 남기고 모든 참여자의 인증을 종료할까요?", !busy) {
            change("$path/close")
        }
    if (c.flag("owner") && c.str("scope") == "LINK" && !ended)
        ConfirmButton("초대 링크 재발급", "기존 링크와 게시글의 초대를 만료할까요? 참여 기록은 유지돼요.", !busy) {
            perform {
                route.challengeKey = studio("$path/invite","PUT").jsonObject.str("code")
                "새 초대 링크를 만들었어요."
            }
        }
    if (!joined) return
    if (!ended) {
        var time by remember(detail.str("remindTime")) { mutableStateOf(detail.str("remindTime")) }
        Input("미인증 알림 · 한국 시간 HH:mm",time) { time = it.take(5) }
        Strip {
            Action("알림 저장", !busy && time.isNotBlank()) {
                change("$path/reminder", data = buildJsonObject { put("time",time) })
            }
            if (detail.str("remindTime").isNotEmpty()) Action("알림 끄기", !busy) {
                change("$path/reminder",data = buildJsonObject { put("time",JsonNull) })
            }
        }
    }
    if (c.flag("canCheck")) {
        val today = history.firstOrNull { it.str("day") == detail.str("today") }
        var note by remember(today) { mutableStateOf(today?.str("note").orEmpty()) }
        var board by remember(today) { mutableStateOf(today?.str("boardId").orEmpty()) }
        Tile(if (today == null) "오늘의 인증" else "인증 완료") {
            Input("오늘의 한 줄 · 선택", note) { note = it.take(160) }
            Input("내 게시글 번호 · 선택", board) { board = it.filter { c -> c in '0'..'9' }.take(18) }
            MyPostPicker("내 글에서 선택") { board = it.str("key") }
            if (shared) Text("참여자에게 오늘의 한 줄을 보여줘요. 게시글은 기존 열람 권한이 적용돼요.")
            Strip {
                Action(if (today == null) "인증하기" else "인증 수정", !busy) {
                    change("$path/today", data = buildJsonObject {
                        put("done", true)
                        put("note", note)
                        put("boardId", board.toLongOrNull())
                    })
                }
                if (today != null) Action("인증 취소", !busy) {
                    change("$path/today", data = buildJsonObject { put("done", false) })
                }
            }
        }
    }
    val leaders = detail.list("leaders").take(5)
    if (shared && leaders.isNotEmpty()) Tile("인증 순위") {
        leaders.forEachIndexed { index, leader ->
            Text("${index + 1}위 · " + leader.str("name") + " · " + leader.num("count") + "회")
        }
    }
    if (shared) Tile((if (ended) "최종 결과 · " else "함께하는 사람 · ") + detail.num("peopleCount")) {
        people.forEach { p ->
            Text(p.str("name")+" · "+(if (ended) rate(p.num("count"))+" · " else "")+
                p.num("count")+"회 · "+p.num("streak")+"일 연속"+if (!ended && p.flag("today")) " · 오늘 완료" else "")
            if (p.str("note").isNotBlank()) Text(p.str("note"))
            if (p.num("boardId") > 0) Action("인증 글") { source("/board/view?id="+p.str("boardId")) }
        }
    }
    Tile("내 인증 기록") {
        if (history.isEmpty()) Text("첫 인증을 기다리고 있어요.")
        history.forEach { x ->
            Text(x.str("day")+" · "+x.str("note").ifBlank { "완료" })
            if (x.num("boardId") > 0) Action("게시글 열기") { source("/board/view?id="+x.str("boardId")) }
        }
    }
    if (!c.flag("owner")) ConfirmButton("나가기", "참여자 목록에서 나갈까요?", !busy) {
        change("$path/participation", data = buildJsonObject { put("join", false) }) { route.challengeKey = "" }
    }
}
