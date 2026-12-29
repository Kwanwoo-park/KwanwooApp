package com.kwanwoo.app.feature.roof

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.number
import com.kwanwoo.app.core.network.obj
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.*
import com.kwanwoo.app.ui.*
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
    var sample by remember { mutableStateOf<Playback?>(null) }
    var hostTarget by remember { mutableStateOf<PlaybackTarget?>(null) }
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
            val next = if (old == null || (action.isBlank() && !old.flag("host"))) api.studio(PATH).jsonObject
            else {
                val observed = sample
                val at = position ?: observed?.elapsed?.toFloat() ?: old.number("position")
                val command = when {
                    action.isNotBlank() -> action
                    old.flag("playing") && observed?.playing != true -> "pause"
                    !old.flag("playing") && observed?.playing == true -> "play"
                    else -> "sync"
                }
                call(old, command, id, at)
            }
            // Only explicit commands drive the host player. Polls publish its actual state.
            if (old?.num("revision") != next.num("revision") || action in setOf("sync", "play", "pause")) {
                sample = null
                hostTarget = if (next.flag("host")) PlaybackTarget(next.number("position").toInt(), next.flag("playing"), host = true) else null
            } else if (action.isBlank() && sample != null) hostTarget = null
            current = next
            error = ""
        } catch (e: Exception) {
            error = e.requestError("상영 상태를 갱신하지 못했습니다.", unauthorized)
            current = null
        } finally { busy = false }
    }

    fun command(action: String, id: Long = 0, at: Float? = null) {
        scope.launch { refresh(action, id, at) }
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
        val host = state.flag("host")
        val at = if (host) sample?.elapsed?.toFloat() ?: state.number("position") else state.number("position")
        val playing = if (host) sample?.playing ?: state.flag("playing") else state.flag("playing")
        val target = if (host) hostTarget else PlaybackTarget(at.toInt(), playing)
        fun report(value: Playback) {
            if (!host) return
            sample = value
            val goal = hostTarget
            if (goal != null && value.playing == goal.playing && kotlin.math.abs(value.elapsed - goal.seconds) <= 1)
                hostTarget = null
        }
        if (id > 0) {
            Text(film.str("name"), style = MaterialTheme.typography.titleLarge)
            Text("${at.toInt()/60}분 ${at.toInt()%60}초 · " + if (playing) "재생 중" else "일시 정지")
            key(id) {
                val file = VideoLink(film.str("file"), film.str("provider"), "").playback(0)
                var failed by remember { mutableStateOf(false) }
                if (file != null && !failed) NativePlayer(file, at.toInt(), ::report, { failed = true }, target)
                else panel.Load(id, { catalog(0, false, id.toInt(), false).first.selected?.link ?: error("video") }) { link ->
                    val url = link.playback(at.toInt())
                    if (url != null && !failed && link.provider != "동영상 파일") {
                        EmbeddedPlayer(link, at.toInt(), ::report, { failed = true }, target)
                        Text("재생이 시작되지 않으면 영상의 재생 버튼을 눌러 주세요.")
                    } else {
                        Text("외부 플레이어에서는 재생 시점이 자동 동기화되지 않습니다.")
                        Action("${link.provider}에서 열기", url != null) { url?.let(external) }
                    }
                }
            }
            val votes = state.list("votes")
            if (state.flag("host")) {
                Text("방장 · 탭에서 나가면 상영이 종료됩니다.")
                var seek by remember(id) { mutableStateOf("") }
                Row {
                    OutlinedTextField(seek, { seek = it.filter(Char::isDigit).take(6) }, Modifier.weight(1f),
                        singleLine = true, label = { Text("이동할 시점 (초)") })
                    val seconds = seek.toIntOrNull()
                    val end = sample?.duration?.takeIf { it > 0 }?.coerceAtMost(604800) ?: 604800
                    Action("이동", !busy && seconds != null && seconds in 0..end) {
                        command("sync", at = seconds?.toFloat())
                        seek = ""
                    }
                }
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
