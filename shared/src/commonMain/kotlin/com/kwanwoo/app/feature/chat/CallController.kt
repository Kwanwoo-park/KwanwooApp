package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal data class VoiceCall(
    val roomId: String, val acceptCallId: String? = null, val video: Boolean? = null,
    val entry: String? = null, val listenOnly: Boolean = false,
) {
    val title: String get() = video?.let(::callMediaLabel) ?: "채팅방 통화"
}

internal fun callMediaLabel(video: Boolean): String = if (video) "영상 통화" else "음성 통화"

internal val IncomingCall.mediaLabel: String get() = callMediaLabel(video)
internal val IncomingCall.invitationMessage: String
    get() {
        val caller = senderName?.takeIf(String::isNotBlank) ?: senderEmail ?: "채팅방 참여자"
        return "${caller}님이 ${mediaLabel}를 요청했어요."
    }

@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
internal fun VoiceCall.startSignal(video: Boolean) = CallSignal(
    roomId, acceptCallId ?: Uuid.random().toString(), entry ?: if (acceptCallId == null) "CALL" else "ACCEPT", video,
)

// One per MobileHost. The activity, app lock and PiP can all detach their views independently.
internal class CallController(
    private val api: KwanwooApi,
    createScope: () -> CoroutineScope = { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) },
) {
    private val scope by lazy(createScope)
    private var job: Job? = null
    var request by mutableStateOf<VoiceCall?>(null)
        private set
    var session by mutableStateOf<CallSession?>(null)
        private set
    var expired by mutableStateOf(false)
        private set
    var pictureInPicture by mutableStateOf(false)
    var attempt by mutableStateOf(0)
        private set
    private var showingChat by mutableStateOf(false)
    val chatSession get() = session?.takeIf { showingChat && it.ready && it.ended == null }

    fun showChat(active: CallSession) {
        if (session === active && active.ready && active.ended == null) showingChat = true
    }

    fun showCall() {
        showingChat = false
    }

    fun open(call: VoiceCall) {
        if (request == null) request = call else showCall()
    }

    fun choose(video: Boolean) {
        val call = request ?: return
        if (call.video == null) request = call.copy(video = video)
    }

    fun start(call: VoiceCall, media: CallMedia) {
        if (request !== call || session != null) return
        val active = CallSession(call.startSignal(call.video ?: return), media, call.listenOnly)
        session = active
        job = scope.launch {
            active.run(api) { if (session === active) expired = true }
        }
    }

    fun canRecordQuality(active: CallSession): Boolean =
        session === active && active.ready && active.ended == null &&
            api.chatClient.available && roomIdentifier.matches(active.start.callId)

    suspend fun recordQuality(active: CallSession, sample: CallEvent.Quality) {
        check(canRecordQuality(active))
        api.authorizedRequest("/api/chat/client/calls/${active.start.callId}", HttpMethod.Patch) { setBody(sample) }
    }

    fun retry() {
        if (request?.acceptCallId != null || session?.ended == null) return
        stop()
        attempt++
    }

    fun end() {
        request = null
        expired = false
        stop()
    }

    private fun stop() {
        showingChat = false
        session = null
        job?.cancel()
        job = null
    }
}
