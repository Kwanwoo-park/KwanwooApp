package com.kwanwoo.app.feature.roof

import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.chat.*
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun validRoofDescription(sdp: String): Boolean {
    if (sdp.length > 24 * 1024 || !sdp.startsWith("v=0")) return false
    return sdp.lineSequence().filter { it.startsWith("m=") }.singleOrNull()?.startsWith("m=audio ") == true &&
        sdp.lineSequence().any { it.startsWith("a=candidate:") }
}

internal class RoofVoice(
    private val room: RoofRoom, private val round: Int, private val requestedListenOnly: Boolean = false,
    private val publish: (JsonObject) -> Boolean = room::emit,
) {
    private val address = "${room.self}.$round"
    private val join = roofPacket("voiceJoin") { put("round", round) }
    private val peers = mutableSetOf<String>()
    private val early = mutableMapOf<String, JsonObject>()
    private val received = mutableSetOf<String>()
    private val published = mutableMapOf<String, JsonObject>()
    private val jobs = mutableMapOf<String, Job>()
    private var scope: CoroutineScope? = null
    private var media: CallMedia? = null
    private var announced = false
    var joined by mutableStateOf(false)
        private set
    val listenOnly get() = requestedListenOnly || media?.listenOnly == true
    val outputMedia get() = media?.takeIf { joined && !it.systemOutputOnly }
    var muted by mutableStateOf(false)
        private set
    var speaker by mutableStateOf(false)
        private set
    var connected by mutableStateOf(setOf<String>())
        private set

    suspend fun start(engine: CallMedia, api: KwanwooApi, unauthorized: () -> Unit) = coroutineScope {
        scope = this
        media = engine
        try {
            engine.prepare(false, false, api.callIceServers(), requestedListenOnly) { event ->
                launch {
                    if (room.voice !== this@RoofVoice) return@launch
                    when (event) {
                        is CallEvent.Connection -> if (event.peer in peers) {
                            connected = if (event.connected) connected + event.peer else connected - event.peer
                        }
                        is CallEvent.Failure -> leave(event.message)
                        is CallEvent.Warning -> room.message = event.message
                        is CallEvent.SystemMute -> muted = listenOnly || event.muted
                        is CallEvent.Output -> speaker = event.speaker
                        else -> Unit
                    }
                }
            }
            ensureActive()
            if (room.voice !== this@RoofVoice) return@coroutineScope
            announced = publish(join)
            if (!announced) leave() else awaitCancellation()
        } catch (e: Exception) {
            leave(e.requestError("음성 채팅을 시작할 수 없습니다.", unauthorized))
        } finally {
            leave()
        }
    }

    fun mute() {
        if (listenOnly) return
        muted = !muted
        media?.microphone(!muted)
    }
    fun selectOutput(id: String) {
        if (outputMedia?.selectDevice(id) != true) room.message = "소리 출력 장치를 변경하지 못했습니다."
    }

    fun output() {
        val desired = !speaker
        if (media?.speaker(desired) == true) speaker = desired
    }

    fun leave(reason: String = "") {
        if (room.voice !== this) return
        if (announced) publish(roofPacket("voiceLeave") { put("round", round) })
        room.voice = null
        if (reason.isNotBlank()) room.message = reason
        scope?.cancel()
        media?.close()
        media = null
    }

    fun roster(players: List<JsonObject>) {
        if (!announced) return
        val active = players.map { it.str("voiceId") }.filter { it.isNotBlank() }.toSet()
        if (address !in active) {
            if (joined) leave("음성 채팅 참여가 종료됐습니다.")
            return
        }
        joined = true
        for (peer in peers - active) {
            jobs.remove(peer)?.cancel()
            media?.remove(peer)
            peers.remove(peer)
            published.remove(peer)
            received.remove(peer)
            connected = connected - peer
        }
        for (peer in active - address) if (peers.add(peer)) {
            // The web client also compares the enrollment addresses, including the join round.
            if (address < peer) negotiate(peer, null)
            else early.remove(peer)?.let { signal("voiceSignal", it) }
        }
    }

    fun signal(type: String, data: JsonObject) {
        if (!announced) return
        if (type == "voiceSignal") {
            val peer = data.str("from")
            val kind = if (peer < address) "offer" else "answer"
            if (data.str("to") != address || data.str("kind") != kind || !validRoofDescription(data.str("sdp"))) return
            if (peer !in peers) {
                if (kind == "offer" && early.size < 8) early[peer] = data
            } else if (received.add(peer)) negotiate(peer, data.str("sdp"))
        } else if (data.num("round") == round.toLong()) {
            if (type == "voiceError") leave(data.str("message"))
            else scope?.launch {
                delay(data.num("retryAfter").coerceIn(1, 300) * 1000 + 100)
                when (data.str("action")) {
                    "voiceJoin" -> if (!joined) publish(join)
                    "voiceSignal" -> published[data.str("to")]?.let(publish)
                }
            }
        }
    }

    private fun negotiate(peer: String, remote: String?) {
        val engine = media ?: return
        val session = scope ?: return
        jobs[peer] = session.launch {
            try {
                if (peer > address && remote != null) {
                    engine.receiveAnswer(peer, remote)
                    return@launch
                }
                if (remote == null) engine.offer(peer, false) else engine.answer(peer, remote)
                val sdp = withTimeoutOrNull(15_000) {
                    var value: String? = null
                    while (value == null) {
                        delay(125)
                        value = engine.localSdp(peer, completeOnly = true)
                    }
                    value
                } ?: engine.localSdp(peer, completeOnly = false)
                check(sdp != null && validRoofDescription(sdp))
                val signal = roofPacket("voiceSignal") {
                    put("round", round)
                    put("to", peer)
                    put("kind", if (remote == null) "offer" else "answer")
                    put("sdp", sdp)
                }
                published[peer] = signal
                check(publish(signal))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                engine.remove(peer)
                room.message = "일부 음성 연결에 실패했습니다. 음성 채팅에 다시 참여해 주세요."
            }
        }
    }
}

@Composable
internal fun JoinVoice(voice: RoofVoice, api: KwanwooApi, unauthorized: () -> Unit) {
    key(voice) {
        val engine = rememberCallMedia(roomVoice = true)
        DisposableEffect(voice) { onDispose { voice.leave() } }
        LaunchedEffect(voice) { voice.start(engine, api, unauthorized) }
    }
}
