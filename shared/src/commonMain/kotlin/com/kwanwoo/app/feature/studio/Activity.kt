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
import com.kwanwoo.app.core.network.child
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.time.Instant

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
                Action("프로필 편집") { route.tab = StudioTab.PROFILE }
            }
        }
    }
}

@Composable
internal fun ProfileHighlights(api: KwanwooApi, id: Long?, open: (String) -> Unit, unauthorized: () -> Unit) {
    if (MobileFeature.ACTIVITY.key !in api.serverFeatures.collectAsState().value) return
    var profile by remember(id) { mutableStateOf<JsonObject?>(null) }
    var error by remember(id) { mutableStateOf("") }
    var retry by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, retry) {
        try {
            profile = api.studio(if (id == null) "/profile" else "/profile/$id").jsonObject
        } catch (failure: Exception) {
            if ((failure as? ApiException)?.statusCode !in listOf(403,404))
                error = failure.requestError("프로필을 불러오지 못했어요.", unauthorized)
        }
    }
    if (error.isNotEmpty()) Action("$error · 다시 시도") { error = ""; retry++ }
    val p = profile ?: return
    ProfileContent(p,open)
}

private val profileOrder = listOf("board","project","template","challenge","achievement","activity")
private fun JsonObject.sectionOrder() = (get("order") as? JsonArray)?.map { it.jsonPrimitive.content } ?: profileOrder

@Composable
private fun ProfileContent(p: JsonObject, open: (String) -> Unit) {
    if (p.flag("hidden")) {
        Text("프로필 공개 범위에 따라 이 방문자에게는 보이지 않아요.")
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p.str("intro").isNotBlank()) Text(p.str("intro"))
        if (p.str("goal").isNotBlank()) Text("지금 목표 · "+p.str("goal"), style = MaterialTheme.typography.titleMedium)
        p.sectionOrder().forEach { kind ->
            val items = listOfNotNull(p.child(kind)) + p.list("extras").filter { it.str("kind") == kind }.mapNotNull { it.child("item") }
            items.forEach { x ->
                val name = x.str("title")
                val key = x.str("key")
                when (kind) {
                    "board" -> Action("대표 게시글 · $name") { open("/board/view?id=$key") }
                    "project" -> Tile(name) {
                        Text("프로젝트 · " + x.num("completed") + " / " + x.num("total") + " 완료")
                        if (p.flag("own")) Action("열기") { open("/studio#projects/$key") }
                    }
                    "template" -> Action((if (x.flag("paused")) "판매 일시정지 · " else if (x.num("price") > 0) "유료 템플릿 · " else "템플릿 · ") + name) {
                        open("/studio#templates/$key")
                    }
                    "challenge" -> Action("챌린지 · $name") { open("/studio#challenges/$key") }
                    "achievement" -> Text("$name · "+x.num("completed")+"일 인증")
                    "activity" -> Tile("챌린지 인증 · 최근 365일") { Heatmap(x,false) }
                }
            }
        }
        if (p.flag("own")) Action("프로필 편집") { open("/studio#profile") }
    }
}

@Composable
internal fun Studio.EditProfile() {
    var saved by remember { mutableIntStateOf(0) }
    key(saved) {
        Load("/profile") { data ->
            Load("/profile/options") { options ->
                ProfileFields(data.jsonObject, options.jsonObject) { saved++ }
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

private val slots = mapOf("board" to "대표 게시글", "project" to "개인 프로젝트",
    "template" to "공유 중인 템플릿", "challenge" to "링크 초대 챌린지")

@Composable
private fun Studio.ProfileFields(profile: JsonObject, options: JsonObject, onSaved: () -> Unit) {
    val original = remember { profile }
    var intro by remember { mutableStateOf(profile.str("intro")) }
    var goal by remember { mutableStateOf(profile.str("goal")) }
    var show by remember { mutableStateOf(profile.flag("showActivity")) }
    val initial = remember(original) { slots.keys.associateWith { original.child(it)?.str("key").orEmpty() } }
    var picks by remember { mutableStateOf(initial) }
    var privateChecks by remember { mutableStateOf(original.flag("includePrivate")) }
    var roomChecks by remember { mutableStateOf(original.flag("includeRoom")) }
    var order by remember { mutableStateOf(original.sectionOrder()) }
    var extras by remember { mutableStateOf(original.list("extras")) }
    var added by remember { mutableStateOf<JsonObject?>(null) }
    var arrange by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Boolean?>(null) }
    fun primary(slot: String, key: String) {
        picks = picks + (slot to key)
        extras = extras.filterNot { it.str("kind") == slot && it.child("item")?.str("key") == key }
    }
    val labels = slots + mapOf("achievement" to "챌린지 기록", "activity" to "활동")
    val changed = privateChecks != original.flag("includePrivate") || roomChecks != original.flag("includeRoom") ||
        extras != original.list("extras") || order != original.sectionOrder() || intro != original.str("intro") || goal != original.str("goal") || show != original.flag("showActivity") || picks != initial
    SideEffect { dirtyNote = changed }
    DisposableEffect(Unit) { onDispose { dirtyNote = false } }
    val current = profile.num("revision") == original.num("revision")
    Tile("프로필 편집") {
        Text("프로필을 볼 수 있는 회원에게 선택한 항목을 보여줘요.")
        Input("소개", intro, true) { intro = it.take(200) }
        Input("지금 목표", goal) { goal = it.take(100) }
        slots.forEach { (slot, title) ->
            val choices = (options.list(slot+"s") + listOfNotNull(original.child(slot), added.takeIf { slot == "board" })).distinctBy { it.str("key") }
            var visible by remember { mutableStateOf(false) }
            Box {
                val selected = choices.find { it.str("key") == picks[slot] }
                Action(title+" · "+(selected?.str("title") ?: "표시 안 함")) { visible = true }
                DropdownMenu(visible, { visible = false }) {
                    DropdownMenuItem(text = { Text("표시 안 함") }, onClick = {
                        primary(slot, ""); visible = false
                    })
                    choices.forEach { item ->
                        DropdownMenuItem(text = { Text(item.str("title")) }, onClick = {
                            primary(slot, item.str("key")); visible = false
                        })
                    }
                }
            }
        }
        Text("프로젝트는 이름과 진행률만 표시됩니다. 템플릿과 챌린지 링크도 선택하면 공개돼요.")
        MyPostPicker("대표 게시글 검색") { post -> added=post; primary("board",post.str("key")) }
        Action("추가 고정 · 종류별 최대 3개") { more = !more }
        if (more) {
            extras.forEach { x ->
                Action("해제 · "+x.child("item")?.str("title")) { extras=extras-x }
            }
            labels.filterKeys { it != "activity" }.forEach { (kind,label) ->
                val chosen = extras.filter { it.str("kind")==kind }.map { it.child("item")?.str("key") }
                fun add(item: JsonObject) {
                    if (item.str("key") in chosen || item.str("key")==picks[kind]) {
                        message = "이미 고정한 항목이에요."
                        return
                    }
                    extras=extras+buildJsonObject { put("kind",kind); put("item",item) }
                }
                if (chosen.size < (if (kind=="achievement") 3 else 2)) {
                    if (kind == "board") MyPostPicker("＋ $label") { add(it) }
                    else {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            Action("＋ $label") { menu = !menu }
                            DropdownMenu(menu,{menu=false}) {
                                val list=options.list(kind+"s")
                                if(list.isEmpty()) Text("선택할 항목이 없어요.")
                                list.forEach { item -> DropdownMenuItem(
                                    text = { Text(item.str("title")) },onClick = { add(item); menu=false }) }
                            }
                        }
                    }
                }
            }
        }
        Action("표시 순서") { arrange=!arrange }
        if (arrange) order.forEachIndexed { i,kind ->
            Strip {
                Text(labels[kind].orEmpty())
                fun move(to: Int) { order=order.toMutableList().apply { add(to,removeAt(i)) } }
                if (i>0) Action("위") { move(i-1) }
                if (i<order.lastIndex) Action("아래") { move(i+1) }
            }
        }
        Text("링크 초대 챌린지 인증 횟수 공개")
        Switch(show, { show = it })
        if (show) {
            Strip { Text("개인 인증 포함"); Switch(privateChecks,{privateChecks=it}) }
            Strip { Text("채팅방 인증 포함"); Switch(roomChecks,{roomChecks=it}) }
        }
        val payload = buildJsonObject {
            put("intro", intro)
            put("goal", goal)
            put("showActivity", show)
            put("includePrivate", privateChecks)
            put("includeRoom", roomChecks)
            put("order",buildJsonArray { order.forEach { add(it) } })
            put("extras",buildJsonArray {
                extras.forEach { x -> add(buildJsonObject {
                    put("kind",x.str("kind"))
                    put("key",x.child("item")?.str("key"))
                }) }
            })
            put("boardId", picks["board"]?.toLongOrNull())
            put("projectId", picks["project"]?.toLongOrNull())
            put("templateKey", picks["template"]?.takeIf { it.isNotBlank() })
            put("challengeKey", picks["challenge"]?.takeIf { it.isNotBlank() })
            put("revision", original.num("revision"))
        }
        Strip {
            Action("비팔로워 미리보기") { preview=false }
            Action("팔로워 미리보기") { preview=true }
            if (preview != null) Action("미리보기 닫기") { preview=null }
        }
        preview?.let { follower ->
            var result by remember(payload,follower) { mutableStateOf<JsonObject?>(null) }
            var error by remember(payload,follower) { mutableStateOf<String?>(null) }
            LaunchedEffect(payload,follower) {
                delay(400)
                try {
                    result = api.studio("/profile/preview?follower=$follower","POST",payload).jsonObject
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.requestError("미리보기를 불러오지 못했어요.",unauthorized)
                }
            }
            Tile((if (follower) "팔로워" else "비팔로워")+" · 비구매자 기준") {
                val data = result
                if (data == null) Text(error ?: "미리보기를 불러오는 중…")
                else if (!data.flag("hidden") && data.str("intro").isBlank() && data.str("goal").isBlank() &&
                    data.list("extras").isEmpty() && profileOrder.none { data.child(it) != null }) Text("표시할 항목이 없어요.")
                else ProfileContent(data,source)
            }
        }
        if (!current) Text("다른 화면에서 수정했어요. 작성한 내용을 복사한 후 다시 열어 주세요.")
        Action("저장", changed && current && !busy) {
            change("/profile", data = payload) {
                dirtyNote = false
                onSaved()
                message = "프로필을 저장했어요."
            }
        }
    }
}
