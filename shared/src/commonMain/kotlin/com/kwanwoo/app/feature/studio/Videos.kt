package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.data.KwanwooApi
import kotlinx.serialization.json.*

internal fun sharedVideo(body: String): Pair<Long, Int>? {
    if (!body.startsWith("▶ ")) return null
    val match = Regex("/recommendation[?]id=([0-9]{1,9})&t=([0-9]{1,7})").matchEntire(body.substringAfterLast('\n')) ?: return null
    val id = match.groupValues[1].toLong().takeIf { it > 0 } ?: return null
    val seconds = videoSecond(match.groupValues[2], null) ?: return null
    return id to seconds
}

@Composable internal fun VideoPreview(api: KwanwooApi, id: Long, seconds: Int, open: (Long, Int) -> Unit) {
    var card by remember(id) { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(id) {
        try { card = api.studio("/videos?ids=$id").jsonArray.firstOrNull()?.jsonObject }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* The timestamp link also works without a preview. */ }
    }
    card?.str("cover")?.takeIf { it.isNotBlank() }?.let { AsyncImage(it, null, Modifier.height(100.dp)) }
    TextButton(onClick = { open(id, seconds) }) { Text("▶ " + (card?.str("title") ?: "추천 영상") + " · ${seconds}초") }
}

@Composable internal fun Studio.Videos() {
    var mode by remember { mutableStateOf("latest") }
    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var page by remember(mode, query, category) { mutableIntStateOf(0) }
    var selected by remember { mutableLongStateOf(0) }
    Strip {
        mapOf("latest" to "최신","popular" to "인기","resume" to "이어서 보기","liked" to "좋아요","history" to "기록").forEach { (key,value) ->
            FilterChip(mode == key, { mode = key }, { Text(value) })
        }
    }
    Input("영상 검색", input) { input = it.take(120) }
    Action("검색") { query = input }
    Load("/videos/categories") { result ->
        Strip {
            Action("전체") { category = "" }
            result.jsonArray.forEach { v ->
                val name = v.jsonPrimitive.content
                FilterChip(category == name, { category = name }, { Text(name) })
            }
        }
    }
    if (mode == "history") {
        var confirm by remember { mutableStateOf(false) }
        Action(if (confirm) "시청 기록 전체 삭제 확인" else "전체 삭제") {
            if (confirm) change("/videos/history", "DELETE")
            confirm = !confirm
        }
    }
    if (page > 0) Action("이전") { page-- }
    Load("/videos?mode=$mode&query=${query.encoded()}&category=${category.encoded()}&page=$page") { result ->
        result.jsonArray.forEach {
            val v = it.jsonObject
            val id = v.num("id")
            key(id) {
                Tile(v.str("title")) {
                    val cover = v.str("cover")
                    if (cover.isNotBlank()) AsyncImage(cover, "영상 미리보기", Modifier.fillMaxWidth().height(155.dp))
                    Text(v.str("category") + " · " + v.str("duration") + " · 조회 ${v.num("views")}회")
                    val total = v.num("total")
                    if (total > 0) LinearProgressIndicator({ v.num("elapsed").toFloat()/total }, Modifier.fillMaxWidth(), color = androidx.compose.ui.graphics.Color(0xffe84649))
                    Strip {
                        Action("▶ 재생") { film(id, if (v.flag("finished")) 0 else v.num("elapsed").toInt()) }
                        Action((if (v.flag("liked")) "♥ " else "♡ ") + v.num("likes")) { change("/videos/$id/like?liked=" + !v.flag("liked")) }
                        Action(if (selected == id) "닫기" else "장면 기록 · 댓글 · 공유") { selected = if (selected == id) 0 else id }
                        if (mode=="history") Action("기록 삭제") { change("/videos/history?id=$id", "DELETE") }
                    }
                    if (selected == id) {
                        val tools = actionPanel()
                        tools.VideoTools(id, v.num("total").toInt().takeIf { it > 0 }, { v.num("elapsed").toInt() }) { film(id, it) }
                    }
                }
            }
        }
        if (result.jsonArray.size == 24) Action("다음") { page++ }
    }
}

internal fun JsonObject.tracks() = getValue("tracks").jsonArray.map { it.jsonPrimitive.long }

private fun Studio.saveList(item: JsonObject, tracks: List<Long>) {
    change("/playlists","POST",buildJsonObject {
        put("id",item.num("id"));put("title",item.str("title"))
        putJsonArray("tracks") { tracks.forEach { add(it) } }
    })
}

@Composable internal fun Studio.Playlists() {
    var input by remember { mutableStateOf("") }
    var open by remember { mutableLongStateOf(0) }
    Input("새 재생목록", input) { input=it.take(60) }
    Action("목록 만들기",input.isNotBlank()) {
        change("/playlists","POST",buildJsonObject {put("title",input);putJsonArray("tracks"){} }) { input="" }
    }
    Load("/playlists") { lists ->
        lists.jsonArray.forEach { p ->
            val item = p.jsonObject
            val tracks=item.tracks()
            val id=item.num("id")
            Tile(item.str("title")) {
                Strip {
                    Action("${tracks.size}개 · 보기") { open=id }
                    ConfirmAction("목록 삭제", "이 재생목록을 삭제할까요?", !busy) { change("/playlists/$id","DELETE") }
                }
                if(open==id && tracks.isNotEmpty()) Load("/videos?ids="+tracks.joinToString(",")) { result ->
                    val names=result.jsonArray.associate { it.jsonObject.num("id") to it.jsonObject.str("title") }
                    tracks.forEachIndexed { i, track ->
                        Text(names[track]?:"삭제된 영상")
                        Strip {
                            Action("재생",track in names) { film(track,0) }
                            fun reorder(j:Int) {
                                val moved=tracks.toMutableList()
                                moved.removeAt(i)
                                moved.add(j,track)
                                saveList(item,moved)
                            }
                            Action("위",i>0) { reorder(i-1) }
                            Action("아래",i<tracks.lastIndex) { reorder(i+1) }
                            Action("빼기") { saveList(item,tracks-track) }
                        }
                    }
                }
            }
        }
    }
}
