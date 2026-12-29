package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.network.webLinks
import io.ktor.http.Url
import kotlinx.serialization.json.*

internal fun Studio.openMessage(room: String, id: String) =
    source("/chat/chatRoom?roomId=${room.encoded()}&messageId=${id.encoded()}")

@Composable
internal fun Studio.Bookmark(id: String, original: String, moving: Boolean = false) {
    var folder by remember(id, original) { mutableStateOf(original) }
    Input("폴더 · 비워 두면 미분류", folder) { folder = it.take(40) }
    Action(if (moving) "이동" else "저장", !busy && (!moving || folder != original)) {
        change("/saved/${id.encoded()}", data = buildJsonObject { put("body", folder.trim()) })
    }
}

@Composable
internal fun Studio.Saved() {
    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    Input("폴더 또는 메시지 검색", input) { input = it.take(120) }
    Strip {
        Action("검색") { page = 0; query = input.trim() }
        Action("전체") { page = 0; query = ""; input = "" }
    }
    Load("/saved?query=${query.encoded()}&page=$page", allowEmpty = true) { result ->
        val list = result.jsonArray
        if (list.isEmpty()) Text("이 페이지에 저장한 메시지가 없어요.")
        list.forEach { item ->
            val row = item.jsonObject
            val id = row.str("id")
            key(id) {
                var editing by remember { mutableStateOf(false) }
                Tile(row.str("folder")) {
                    Text(row.str("text"))
                    Strip {
                        Action("원문 보기") { openMessage(row.str("room"), id) }
                        Action(if (editing) "접기" else "폴더 이동") { editing = !editing }
                        Action("저장 해제", !busy) {
                            change("/saved/${id.encoded()}", "DELETE") { if (list.size == 1 && page > 0) page-- }
                        }
                    }
                    if (editing) Bookmark(id, row.str("folder"), moving = true)
                }
            }
        }
        PageControls(page, list.size == 30) { page = it }
    }
}

private val fileSuffix = Regex("""\.(pdf|zip|txt|csv|docx?|xlsx?|pptx?|hwpx?|gz|7z|mp[34]|jpe?g|png|webp)$""", RegexOption.IGNORE_CASE)
internal data class RoomLink(val url: String, val file: Boolean, val message: String)

internal fun extractRoomLinks(id: String, text: String): List<RoomLink> = webLinks(text)
    .map { it.url }
    .distinct().map { RoomLink(it, fileSuffix.containsMatchIn(Url(it).encodedPath), id) }.toList()

@Composable
internal fun Studio.Resources(room: String) {
    var page by remember { mutableIntStateOf(0) }
    Load("/rooms/${room.encoded()}/resources?page=$page", allowEmpty = true) { result ->
        val list = result.jsonArray
        val links = remember(list) {
            list.flatMap { extractRoomLinks(it.jsonObject.str("id"), it.jsonObject.str("text")) }
        }
        if (links.isEmpty()) Text("이 페이지에 표시할 링크가 없어요.")
        for (file in listOf(true, false)) {
            val group = links.filter { it.file == file }
            if (group.isNotEmpty()) Tile(if (file) "파일 링크" else "웹 링크") {
                group.forEach {
                    TextButton({ external(it.url) }) { Text(it.url) }
                    Action("대화에서 보기") { openMessage(room, it.message) }
                }
            }
        }
        PageControls(page, list.size == 30) { page = it }
    }
}
