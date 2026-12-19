package com.kwanwoo.app.feature.roof

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import com.kwanwoo.app.feature.studio.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import com.kwanwoo.app.feature.video.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val PATH = "/roof/cinema"

@Composable
internal fun Cinema(api: KwanwooApi, unauthorized: () -> Unit, external: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf<JsonObject?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val panel = rememberPanel(api, unauthorized)

    suspend fun call(state: JsonObject, action: String, id: Long, at: Float) =
        api.studio(PATH, "POST", buildJsonObject {
            put("action", action)
            put("revision", state.num("revision"))
            put("video", id)
            put("position", at.coerceIn(0f, 604800f))
        }).jsonObject

    suspend fun refresh(action: String = "", id: Long = 0, position: Float? = null) {
        if (busy) return
        busy = true
        try {
            val old = current
            current = if (old == null || (action.isBlank() && !old.flag("host"))) api.studio(PATH).jsonObject
            else {
                val at = position ?: old.number("position") + if (old.flag("playing")) 2.5f else 0f
                call(old, action.ifBlank { "sync" }, id, at)
            }
            error = ""
        } catch (e: Exception) {
            error = e.requestError("상영 상태를 갱신하지 못했습니다.", unauthorized)
            current = null
        } finally { busy = false }
    }

    fun command(action: String, id: Long = 0, at: Float? = null) {
        scope.launch { refresh(action, id, at ?: current?.number("position")) }
    }

    LaunchedEffect(api) {
        try {
            while (true) { refresh(); delay(2500) }
        } finally {
            val last = current
            if (last != null && last.flag("host")) withContext(NonCancellable) {
                withTimeoutOrNull(1500) { runCatching { call(last, "stop", 0, 0f) } }
            }
        }
    }

    FeatureForm {
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        val state = current
        if (state == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@FeatureForm }
        val film = state.obj("film")
        val id = film.num("id")
        val at = state.number("position")
        val playing = state.flag("playing")
        if (id > 0) {
            Text(film.str("name"), style = MaterialTheme.typography.titleLarge)
            Text("${at.toInt()/60}분 ${at.toInt()%60}초 · " + if (playing) "재생 중" else "일시 정지")
            key(id) {
                val file = VideoLink(film.str("file"), film.str("provider"), "").playback(0)
                var failed by remember { mutableStateOf(false) }
                if (file != null && !failed) NativePlayer(file, at.toInt(), {
                    if (it.finished && current?.flag("host") == true && current?.flag("playing") == true)
                        command("pause", at = it.duration.toFloat())
                }, { failed = true }, PlaybackTarget(at.toInt(), playing))
                else panel.Load(id, { catalog(0, false, id.toInt(), false).first.selected?.link ?: error("video") }) { link ->
                    val url = link.playback(at.toInt())
                    Text("외부 플레이어는 상영 시점부터 열립니다. 자동 동기화는 지원하지 않습니다.")
                    Action("${link.provider}에서 열기", url != null) { url?.let(external) }
                }
            }
            val votes = state.list("votes")
            if (state.flag("host")) {
                Text("방장 · 탭에서 나가면 상영이 종료됩니다.")
                Strip {
                    Action("−10초", !busy) { command("sync", at = at - 10) }
                    Action(if (playing) "일시 정지" else "재생", !busy) { command(if (playing) "pause" else "play") }
                    Action("+10초", !busy) { command("sync", at = at + 10) }
                    Action("투표 1위 상영", votes.isNotEmpty() && !busy) { command("next") }
                    Action("상영 종료", !busy) { command("stop") }
                }
            }
            votes.forEach { Text("${it.num("count")}표 · ${it.str("name")}") }
        } else Text("함께 볼 추천 영상을 고르세요.")
        Row {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, label = { Text("추천 영상 검색") })
            Action("검색") { search = query.trim() }
        }
        panel.Load(search, { studio("/videos?query=" + search.encoded()).jsonArray }) { items ->
            for (item in items) {
                val movie = item.jsonObject
                val video = movie.num("id")
                if (video != id) {
                    val label = when {
                        id == 0L -> "상영"
                        state.num("choice") == video -> "투표함"
                        else -> "다음 영상 투표"
                    }
                    Action("$label · ${movie.str("title")}", !busy && state.num("choice") != video) {
                        command(if (id == 0L) "select" else "vote", video)
                    }
                }
            }
        }
    }
}
