package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.kwanwoo.app.core.network.MobileFeature
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.feature.board.PostImage
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.absoluteServerUrl
import kotlinx.serialization.json.*

@Composable internal fun Studio.Posts() {
    Text("글 작성 화면에서 사진을 선택하고 서버에 임시저장할 수 있어요. 삭제한 글은 30일 동안 복구할 수 있어요.")
    Load("/posts") { list ->
        list.jsonArray.forEach { item ->
            val p = item.jsonObject
            key(p.str("id")) { Post(p) }
        }
    }
}

@Composable private fun Studio.Post(p: JsonObject) {
    val path = "/posts/" + p.str("id")
    val trash = p.str("status") == "TRASH"
    val time = p.str("at").shortDate()
    val state = when (p.str("status")) {
        "SCHEDULED" -> "예약 · $time"
        "TRASH" -> "휴지통 · $time 만료"
        else -> "임시저장"
    }
    var content by remember(p) { mutableStateOf(p.str("content")) }
    var at by remember(p) { mutableStateOf(time) }
    var public by remember(p) { mutableStateOf(p.str("visibility") == "PUBLIC") }
    var confirm by remember { mutableStateOf(false) }
    fun save(live: Boolean, scheduled: Boolean = false) {
        val data = buildJsonObject {
            put("content", content)
            put("visibility", if (public) "PUBLIC" else "PRIVATE")
            put("publish", live)
            if (scheduled) put("at", at.trim().replace(" ", "T"))
        }
        change(path, data = data)
    }
    Tile(state) {
        val price = p.str("price").toLongOrNull() ?: 0L
        if (price > 0) Text("유료 글 · ${price.groupedDigits()}원 · ${p.str("preview")}")
        Strip {
            p["photos"]?.jsonArray?.forEach {
                PostImage(api, p.str("id").toLongOrNull() ?: 0L, price > 0, it.jsonPrimitive.content.absoluteServerUrl(),
                    "게시글 사진", Modifier.size(90.dp))
            }
        }
        if (trash) {
            Text(content)
            Action("복원") { change("$path/restore", "POST") }
        } else {
            BlockInput("본문", content, api, post = true, unauthorized = unauthorized,
                showTools = MobileFeature.PROJECTS.key in api.serverFeatures.collectAsState().value) { content = it }
            Text(if (public) "공개" else "비공개")
            Switch(public, { public = it })
            Input("예약 시각 · 한국 시간 YYYY-MM-DD HH:mm", at) { at = it }
            Strip {
                Action("저장") { save(false) }
                Action("예약", at.isNotBlank()) { save(false, true) }
                Action("지금 발행") { save(true) }
            }
        }
        Action("영구 삭제") { confirm = true }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("글과 사진을 영구 삭제할까요?") },
            confirmButton = { TextButton({ confirm = false; change(path,"DELETE") }) { Text("삭제") } },
            dismissButton = { TextButton({ confirm = false }) { Text("취소") } })
    }
}

@Composable internal fun Studio.Muted() {
    Load("/muted") { list ->
        list.jsonArray.forEach {
            val member = it.jsonObject
            Action(member.str("name") + " · 피드에 다시 표시") { change("/mute/${member.str("id")}?mute=false") }
        }
    }
}

@Composable internal fun Studio.Reactions(route: FeatureRoute.Studio) {
    val path = "/reactions/" + route.target
    Load(path) {
        val reactions = it.jsonObject
        val counts = reactions.getValue("counts").jsonObject
        Tile("반응 · 같은 이모지를 다시 누르면 취소돼요") {
            for (icons in listOf("👍","❤️","😂","😮","😢","👏").chunked(3)) Strip {
                icons.forEach { icon ->
                    val mine = reactions.str("mine") == icon
                    FilterChip(mine, { change("$path?emoji=" + if (mine) "" else icon.encoded()) },
                        { Text("$icon ${counts.num(icon)}") })
                }
            }
        }
        if (route.author > 0) Action("팔로우 유지하고 작성자 숨기기") { change("/mute/${route.author}?mute=true") }
    }
    if (route.target.startsWith("chat/")) {
        val id = route.target.substringAfter("/")
        Action("채팅방에 고정") { change("/pins/" + id.encoded() + "?pinned=true") }
        Tile("나만 저장") {
            Bookmark(id, "")
            Action("저장 메시지 보기") { navigate(FeatureRoute.Studio(StudioTab.SAVED)) }
        }
    }
}
