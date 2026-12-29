package com.kwanwoo.app.feature.roof

import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.obj
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*

internal enum class RoofTab(val title: String) {
    CHAT("대화"), CLOSET("옷장"), DUEL("배틀"), WATCH("관전"), CINEMA("상영회"), CLUB("공동 정원 · 집중"), RECORDS("성장 기록")
}

internal fun roofPacket(type: String, fields: JsonObjectBuilder.() -> Unit = {}) =
    buildJsonObject { put("type", type); fields() }

// A frame may contain only the lights or a batch of messages. Keep the last complete roster.
internal class RoofRoom(watch: Boolean) {
    var tab by mutableStateOf(if (watch) RoofTab.WATCH else RoofTab.CHAT)
    var self by mutableStateOf("")
    var capacity by mutableIntStateOf(0)
    var players by mutableStateOf(emptyList<JsonObject>())
    val mine get() = players.firstOrNull { it.str("id") == self }
    var map by mutableStateOf(JsonObject(emptyMap()))
    var lights by mutableStateOf(JsonObject(emptyMap()))
    var skills by mutableStateOf(JsonObject(emptyMap()))
    var progress by mutableStateOf(JsonObject(emptyMap()))
    var character by mutableStateOf("")
    var lines by mutableStateOf(emptyList<JsonObject>())
    var before by mutableStateOf("")
        private set
    var loadingHistory by mutableStateOf(false)
        private set
    var historyError by mutableStateOf("")
        private set
    var text by mutableStateOf("")
    private var sending: String? = null
    var battle by mutableStateOf<JsonObject?>(null)
    var message by mutableStateOf("")
    var offline by mutableStateOf("")
    var voice by mutableStateOf<RoofVoice?>(null)
    private var round = 0
    private var revision = -1L
    private var outbound: Channel<JsonObject>? = null

    fun joinVoice(listenOnly: Boolean = false) {
        if (self.isNotBlank() && voice == null) voice = RoofVoice(this, ++round, listenOnly)
    }

    fun emit(packet: JsonObject): Boolean {
        if (outbound?.trySend(packet)?.isSuccess == true) return true
        message = "연결 상태를 확인하고 다시 시도해 주세요."
        return false
    }

    fun send(type: String, fields: JsonObjectBuilder.() -> Unit = {}) = emit(roofPacket(type, fields))

    fun chat() {
        val draft = text
        if (draft.isNotBlank() && sending == null && send("chat") { put("text", draft.trim()) }) sending = draft
    }

    fun loadHistory() {
        if (loadingHistory || (before.isEmpty() && historyError.isEmpty())) return
        if (send("history") { if (before.isNotEmpty()) put("before", before) }) {
            historyError = ""
            loadingHistory = true
        }
    }

    fun canChallenge(id: String) = battle == null && id.isNotBlank() && id != self &&
        players.any { it.str("id") == id && !it.flag("battling") }

    fun challenge(id: String) {
        if (canChallenge(id)) send("battle") { put("action", "challenge"); put("to", id) }
    }

    fun answerInvitation(id: String, accept: Boolean) {
        if (battle?.str("id") != id || battle?.str("phase") != "incoming") return
        send("battle") {
            put("id", id)
            put("action", if (accept) "accept" else "decline")
        }
    }

    private fun append(batch: List<JsonObject>) {
        if (batch.isEmpty()) return
        lines = (batch + lines).distinctBy { it.str("id") }.sortedByDescending { it.num("id") }
    }

    private fun frame(data: JsonObject) {
        if (data.num("revision") <= revision) return
        revision = data.num("revision")
        if (data["players"] is JsonArray) {
            players = data.list("players")
            voice?.roster(players)
        }
        if (data["lights"] is JsonObject) lights = data.obj("lights")
        append(data.list("chat"))
    }

    fun receive(packet: JsonObject) {
        val data = packet.obj("data")
        when (val type = packet.str("type")) {
            "welcome" -> {
                self = data.str("self")
                capacity = data.num("capacity").toInt()
                map = data.obj("map")
                skills = data.obj("skills")
                character = data.str("characterName")
                revision = -1
                lines = emptyList()
                players = emptyList()
                progress = JsonObject(emptyMap())
                lights = JsonObject(emptyMap())
                before = ""
                loadingHistory = true
                historyError = ""
                battle = null
                offline = ""
                frame(data.obj("state"))
            }
            "frame" -> frame(data)
            "history" -> {
                append(data.list("lines"))
                before = data.str("nextBefore")
                loadingHistory = false
                historyError = ""
            }
            "historyError" -> {
                loadingHistory = false
                historyError = packet.str("data").ifBlank { "이전 대화를 불러오지 못했습니다." }
            }
            "sent" -> { if (text == sending) text = ""; sending = null }
            "reported" -> message = "신고가 접수됐습니다."
            "avatarSaved", "saved" -> {
                if (type == "avatarSaved") character = data.str("characterName")
                message = "옷차림을 저장했습니다."
            }
            "presetSaved", "progress" -> {
                progress = data
                if (type == "presetSaved") message = "옷차림을 보관했습니다."
            }
            "battle" -> {
                val invite = battle?.takeIf { it.str("phase") == "incoming" && it.str("id") == data.str("id") }
                val phase = data.str("phase")
                // Leaving Cinema stops playback for everyone when this member hosts.
                if (tab == RoofTab.CINEMA && phase == "finished" && invite != null) {
                    battle = null
                } else {
                    battle = data
                    if (tab != RoofTab.CINEMA || (phase == "playing" && invite != null)) tab = RoofTab.DUEL
                }
            }
            "voiceSignal", "voiceRetry", "voiceError" -> voice?.signal(type, data)
            "error", "battleError", "progressError" -> {
                if (type == "error") sending = null
                message = packet.str("data")
            }
        }
    }

    suspend fun run(api: KwanwooApi, unauthorized: () -> Unit) {
        var attempts = 0
        while (currentCoroutineContext().isActive) {
            var reason = 0
            try {
                if (attempts > 0) api.me()
                api.withRoofSocket {
                    val queue = Channel<JsonObject>(48)
                    outbound = queue
                    val writer = launch {
                        // All actions share the server's sliding limit of ten messages per second.
                        for (packet in queue) {
                            send(Frame.Text(packet.toString()))
                            delay(120)
                        }
                    }
                    val heartbeat = launch {
                        while (isActive) { delay(18_000); queue.send(roofPacket("ping")) }
                    }
                    try {
                        for (frame in incoming) if (frame is Frame.Text) {
                            receive(Json.parseToJsonElement(frame.readText()).jsonObject)
                            if (self.isNotBlank()) attempts = 0
                        }
                        reason = closeReason.await()?.code?.toInt() ?: 0
                    } finally {
                        queue.close()
                        writer.cancel()
                        heartbeat.cancel()
                    }
                }
            } catch (e: CancellationException) {
                // A cancelled socket can still have a live screen waiting to reconnect.
                currentCoroutineContext().ensureActive()
            } catch (e: Exception) {
                if (e is ApiException && e.statusCode == 401) reason = 4003
            } finally {
                outbound = null
                voice?.leave()
                self = ""
                sending = null
            }
            offline = when (reason) {
                4003 -> { unauthorized(); return }
                4004 -> "이 네트워크에서 입장할 수 없습니다."
                4008 -> "옥상에 자리가 없습니다."
                4009 -> "다른 기기에서 이미 입장했습니다."
                4010 -> "잠시 후 다시 입장해 주세요."
                else -> if (++attempts > 4) "옥상에 연결하지 못했습니다." else "다시 연결하고 있습니다…"
            }
            if (reason in 4000..4999 || attempts > 4) return
            delay(1000L shl attempts.coerceAtMost(3))
        }
    }
}
