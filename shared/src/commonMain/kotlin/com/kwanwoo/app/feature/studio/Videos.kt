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
    return match.groupValues[1].toLong() to match.groupValues[2].toInt()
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
    Input("영상 검색", input) { input = it }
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
                        Action("댓글·공유·목록") { selected = if (selected == id) 0 else id }
                        if (mode=="history") Action("기록 삭제") { change("/videos/history?id=$id", "DELETE") }
                    }
                    if (selected == id) VideoOptions(id,v.num("elapsed"))
                }
            }
        }
        if (result.jsonArray.size == 24) Action("다음") { page++ }
    }
}

@Composable private fun Studio.VideoOptions(id: Long, elapsed: Long) {
    val path = "/videos/$id"
    var seconds by remember { mutableStateOf(elapsed.toString()) }
    var body by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    Input("영상 시점 (초)",seconds) { seconds = it.filter(Char::isDigit).take(6) }
    val at = seconds.toIntOrNull() ?: 0
    Action("이 시점 재생") { film(id,at) }
    Load("/rooms") { rooms ->
        Strip {
            rooms.jsonArray.forEach { r ->
                Action(r.jsonObject.str("name")+"에 공유") {
                    change("$path/share","POST", buildJsonObject { put("at",at); put("room",r.jsonObject.str("id")) })
                }
            }
        }
    }
    Load("/playlists") { lists ->
        Strip {
            lists.jsonArray.forEach { p ->
                val playlist = p.jsonObject
                val tracks = playlist.tracks()
                Action(playlist.str("title")+"에 추가", id !in tracks) { saveList(playlist, tracks+id) }
            }
        }
    }
    Input("시점 댓글",body) { body = it }
    Action("댓글 등록",body.isNotBlank()) {
        change("$path/comments","POST",buildJsonObject { put("body",body);put("at",at) }) { body=""; page=0 }
    }
    if (page > 0) Action("이전 댓글") { page-- }
    Load("$path/comments?page=$page") { comments ->
        comments.jsonArray.forEach { item ->
            val c = item.jsonObject
            TextButton(onClick = { film(id,c.num("at").toInt()) }) { Text("${c.str("name")} · ${c.num("at")}초  ${c.str("body")}") }
            if(c.flag("removable")) Action("댓글 삭제") { change("/comments/"+c.num("id"),"DELETE") }
        }
        if(comments.jsonArray.size==30) Action("다음 댓글") { page++ }
    }
}

private fun JsonObject.tracks() = getValue("tracks").jsonArray.map { it.jsonPrimitive.long }

private fun Studio.saveList(item: JsonObject, tracks: List<Long>) {
    change("/playlists","POST",buildJsonObject {
        put("id",item.num("id"));put("title",item.str("title"))
        putJsonArray("tracks") { tracks.forEach { add(it) } }
    })
}

@Composable internal fun Studio.Playlists() {
    var input by remember { mutableStateOf("") }
    var open by remember { mutableLongStateOf(0) }
    Input("새 재생목록", input) { input=it }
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
                    Action("목록 삭제") { change("/playlists/$id","DELETE") }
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
