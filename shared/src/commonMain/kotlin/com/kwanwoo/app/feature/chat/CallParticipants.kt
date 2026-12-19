package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.withTimeoutOrNull

internal enum class PeerState { CONNECTING, CONNECTED, RECOVERING, FAILED, LEFT, REJECTED }

internal data class CallPeer(val email: String, val name: String, val state: PeerState, val since: Int, val mediaStatus: String = "") {
    val active get() = state == PeerState.CONNECTING || state == PeerState.RECOVERING || state == PeerState.CONNECTED
}

// All changes run on the call session's event loop. The UI only sees published participants.
internal class CallParticipants(
    private val start: CallSignal,
    private val media: CallMedia,
    private val outgoing: SendChannel<CallSignal>,
    private val onLastPeerFailed: () -> Unit,
) {
    private val roster = mutableStateMapOf<String, CallPeer>()
    val peers: Map<String, CallPeer> get() = roster
    var joined by mutableStateOf(false)
        private set
    var connectedAt by mutableStateOf<Int?>(null)
        private set

    // ICE can arrive before an OFFER. Buffer it without adding a tile or starting the peer's timeout.
    private val negotiations = mutableMapOf<String, Negotiation>()

    private class Negotiation {
        var offerer = false
        var remoteReady = false
        val pending = mutableListOf<Candidate>()
    }

    private fun negotiation(id: String) = negotiations.getOrPut(id) { Negotiation() }

    fun localIce(event: CallEvent.LocalIce) {
        if (roster[event.peer]?.active != true) return
        val ice = event.candidate
        outgoing.trySend(start.control("ICE_CANDIDATE").copy(
            targetEmail = event.peer, candidate = ice.value, sdpMid = ice.mid, sdpMLineIndex = ice.line,
        ))
    }

    suspend fun connection(event: CallEvent.Connection, now: Int, signaling: Boolean) {
        val peer = roster[event.peer]?.takeIf { it.active } ?: return
        if (event.connected) {
            roster[peer.email] = peer.copy(state = PeerState.CONNECTED, since = now)
            if (connectedAt == null) {
                connectedAt = now
                media.connected()
            }
            return
        }
        if (peer.state == PeerState.RECOVERING) return
        roster[peer.email] = peer.copy(state = PeerState.RECOVERING, since = now)
        // Only the original offerer restarts ICE so the two endpoints don't both offer.
        val link = negotiations[peer.email] ?: return
        if (signaling && link.offerer && link.remoteReady) offer(peer, now, restart = true)
    }

    suspend fun resumed(joined: List<JoinedPeer>, selfEmail: String?, now: Int) {
        val members = joined.associateBy { it.email }
        for (peer in roster.values.toList()) {
            if (peer.active && peer.email !in members) remove(peer, PeerState.LEFT, now)
        }
        for ((id, member) in members) {
            if (id.isBlank() || id == selfEmail) continue
            val peer = roster[id]
            if (peer == null && selfEmail != null) {
                receive(start.control("ACCEPT").copy(senderEmail = id, senderName = member.name), now)
            } else if (peer?.state == PeerState.RECOVERING && negotiations[id]?.offerer == true) {
                offer(peer, now, restart = true)
            }
        }
    }

    fun expire(now: Int) {
        for (peer in roster.values.toList()) {
            val timeout = when (peer.state) {
                PeerState.RECOVERING -> 12
                PeerState.CONNECTING -> 30
                else -> continue
            }
            if (now - peer.since >= timeout) remove(peer, PeerState.FAILED, now)
        }
    }

    fun fail(id: String, now: Int) {
        roster[id]?.let { remove(it, PeerState.FAILED, now) }
    }

    private fun remove(peer: CallPeer, state: PeerState, now: Int) {
        negotiations.remove(peer.email)
        media.remove(peer.email)
        roster[peer.email] = peer.copy(state = state, since = now)
        if (state == PeerState.FAILED && roster.values.none { it.active }) onLastPeerFailed()
    }

    suspend fun receive(signal: CallSignal, now: Int) {
        if (signal.type == "ACCEPTED") {
            joined = true
            return
        }
        val id = signal.senderEmail?.takeIf { it.isNotBlank() } ?: return
        if (signal.type in setOf("REPLACED", "REJOIN")) {
            roster.remove(id)?.let { media.remove(id) }
            negotiations.remove(id)
        }
        val existing = roster[id]
        if (existing != null && !existing.active) return
        val peer = existing ?: CallPeer(id, signal.senderName?.takeIf { it.isNotBlank() } ?: id, PeerState.CONNECTING, now)
        when (signal.type) {
            "PARTICIPANT_LEFT" -> remove(peer, PeerState.LEFT, now)
            "PARTICIPANT_REJECTED" -> remove(peer, PeerState.REJECTED, now)
            "MEDIA" -> {
                val bits = signal.sdp?.takeIf { it.length == 3 } ?: return
                if (existing != null) roster[id] = existing.copy(mediaStatus =
                    (if (bits[0] == '0') " · 음소거" else " · 마이크 켬") +
                    (if (bits[2] == '1') " · 화면 공유" else if (bits[1] == '1') " · 영상" else ""))
            }
            "ACCEPT", "REPLACED", "REJOIN" -> {
                if (existing != null) return
                join(peer)
                offer(peer, now, restart = false)
            }
            "OFFER" -> {
                val sdp = signal.sdp?.takeIf { it.isNotBlank() } ?: return
                join(peer)
                negotiate(peer, now) {
                    remoteReady = false
                    val answer = media.answer(id, sdp)
                    outgoing.trySend(start.control("ANSWER").copy(targetEmail = id, sdp = answer))
                    acceptRemoteDescription(id)
                }
            }
            "ANSWER" -> {
                val link = negotiations[id] ?: return
                if (!link.offerer || link.remoteReady || signal.sdp.isNullOrBlank()) return
                negotiate(peer, now) {
                    media.receiveAnswer(id, signal.sdp)
                    acceptRemoteDescription(id)
                }
            }
            "ICE_CANDIDATE" -> {
                val raw = signal.candidate?.takeIf { it.isNotBlank() } ?: return
                val ice = Candidate(raw, signal.sdpMid, signal.sdpMLineIndex ?: 0)
                val link = negotiation(id)
                if (link.remoteReady) media.addCandidate(id, ice)
                else if (link.pending.size < 128) link.pending.add(ice)
            }
        }
    }

    private fun join(peer: CallPeer) {
        joined = true
        roster[peer.email] = peer
    }

    private suspend fun offer(peer: CallPeer, now: Int, restart: Boolean) {
        negotiate(peer, now) {
            offerer = true
            remoteReady = false
            val offer = media.offer(peer.email, restart)
            outgoing.trySend(start.control("OFFER").copy(targetEmail = peer.email, sdp = offer))
        }
    }

    private fun Negotiation.acceptRemoteDescription(id: String) {
        remoteReady = true
        pending.forEach { media.addCandidate(id, it) }
        pending.clear()
    }

    private suspend fun negotiate(peer: CallPeer, now: Int, block: suspend Negotiation.() -> Unit) {
        try {
            val link = negotiation(peer.email)
            if (withTimeoutOrNull(10_000) { link.block() } == null) remove(peer, PeerState.FAILED, now)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            remove(peer, PeerState.FAILED, now)
        }
    }
}
