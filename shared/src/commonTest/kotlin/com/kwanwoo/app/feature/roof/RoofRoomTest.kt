package com.kwanwoo.app.feature.roof

import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlinx.io.buffered
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

class RoofRoomTest {
    private fun RoofRoom.packet(type: String, data: String) =
        receive(buildJsonObject { put("type", type); put("data", Json.parseToJsonElement(data)) })

    @Test fun partialAndOutOfOrderFramesPreserveRosterAndHistory() {
        val room = RoofRoom(false)
        room.packet("welcome", """{"self":"a","capacity":8,"state":{"revision":1,"players":[{"id":"a","name":"me"}]}}""")
        room.packet("frame", """{"revision":3,"chat":[{"id":"12","text":"B","from":"a"}],"lights":{"phase":"show","lit":1}}""")
        room.packet("frame", """{"revision":2,"players":[],"lights":{"phase":"idle"}}""")
        assertEquals("me", room.mine?.str("name"))
        assertEquals("show", room.lights.str("phase"))
        room.packet("history", """{"lines":[{"id":"9","text":"A"},{"id":"12","text":"B","mine":true}],"nextBefore":"9"}""")
        assertEquals(listOf("12", "9"), room.lines.map { it.str("id") })
        assertTrue(room.lines.first().flag("mine"))
        assertEquals("9", room.before)
        room.packet("battle", """{"phase":"incoming","id":"round"}""")
        assertEquals(RoofTab.DUEL, room.tab)
        room.packet("welcome", """{"self":"b","state":{"revision":1,"players":[{"id":"b"}]}}""")
        assertEquals("b", room.mine?.str("id"))
        assertNull(room.battle)
        assertTrue(room.before.isEmpty())
        assertTrue(room.lines.isEmpty())
    }

    @Test fun cinemaStaysOpenUntilAnInvitationBecomesAnActiveBattle() {
        val room = RoofRoom(false).apply { tab = RoofTab.CINEMA }
        room.packet("battle", """{"phase":"incoming","id":"first"}""")
        assertEquals(RoofTab.CINEMA, room.tab)
        assertEquals("first", room.battle?.str("id"))
        room.packet("battle", """{"phase":"finished","id":"first","result":"cancelled"}""")
        assertEquals(RoofTab.CINEMA, room.tab)
        assertNull(room.battle)
        room.packet("battle", """{"phase":"incoming","id":"next"}""")
        room.packet("battle", """{"phase":"playing","id":"next"}""")
        assertEquals(RoofTab.DUEL, room.tab)
    }

    @Test fun socketCommandsUseTopLevelFieldsAndEnrollmentChangesOnRejoin() {
        val packet = roofPacket("battle") { put("turn", 2); put("action", "move"); put("move", "PULSE") }
        assertEquals("battle", packet.str("type"))
        assertEquals(2, packet.num("turn"))
        assertFalse(packet.containsKey("data"))
        val room = RoofRoom(true)
        assertEquals(RoofTab.WATCH, room.tab)
        room.joinVoice()
        assertNull(room.voice)
        room.packet("welcome", """{"self":"member","state":{"revision":1}}""")
        room.joinVoice()
        val old = assertNotNull(room.voice)
        old.leave()
        room.joinVoice()
        val current = assertNotNull(room.voice)
        assertNotSame(old, current)
        old.leave()
        assertSame(current, room.voice)
        current.leave()
        assertNull(room.voice)
    }

    @Test fun voiceDescriptionsRequireOneAudioTrackAndGatheredCandidates() {
        val offer = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=candidate:1 1 udp 1 192.0.2.1 1000 typ host\r\n"
        assertTrue(validRoofDescription(offer))
        assertFalse(validRoofDescription(offer.substringBefore("a=candidate:")))
        assertFalse(validRoofDescription(offer.replace("audio", "video")))
        assertFalse(validRoofDescription(offer + "m=video 9 UDP/TLS/RTP/SAVPF 96\r\n"))
        assertFalse(validRoofDescription(offer + "x".repeat(24576)))
    }

    @Test fun wardrobeAcceptsLegacyAndMultipleAccessoriesAndBlackOverride() {
        val old = Json.parseToJsonElement("""{"accessory":2,"top":0}""").jsonObject
        val multi = Json.parseToJsonElement("""{"accessory":1,"accessories":[1,3],"top":0,"colors":{"top":0}}""").jsonObject
        assertEquals(setOf(2), old.accessories())
        assertEquals(setOf(1,3), multi.accessories())
        assertEquals(0, multi.paint("top"))
        assertNotEquals(0, old.paint("top"))
    }

    @Test fun failedHistoryRetainsTheCursorAndRematchesRequireAnAvailableOpponent() {
        val room = RoofRoom(false)
        room.packet("welcome", """{"self":"a","state":{"revision":1,"players":[{"id":"a"},{"id":"b"},{"id":"c","battling":true}]}}""")
        assertTrue(room.loadingHistory)
        room.packet("historyError", """"불러오기 실패"""")
        assertFalse(room.loadingHistory)
        assertTrue(room.historyError.isNotBlank())
        room.packet("history", """{"lines":[{"id":"41"}],"nextBefore":"41"}""")
        assertEquals("", room.historyError)
        room.packet("historyError", """"다시 시도"""")
        assertEquals("41", room.before)
        assertTrue(room.canChallenge("b"))
        assertFalse(room.canChallenge("a"))
        assertFalse(room.canChallenge("c"))
        assertFalse(room.canChallenge("gone"))
        room.packet("battle", """{"phase":"playing","id":"match"}""")
        assertFalse(room.canChallenge("b"))
    }

    @Test fun guideUsesServerPowerAndExplainsSpecialDamage() {
        val power = Json.parseToJsonElement("""{"damage":21,"boosted":37,"percent":100}""").jsonObject
        assertTrue("관통 시 37" in skillEffect("QUAKE", power))
        assertTrue("상대가 별을 쓰면 37" in skillEffect("GUST", power))
        assertTrue("매 턴 화상 피해 21" in skillEffect("FLAME", power))
        assertTrue("회복 차단" in skillEffect("ROOT", power))
    }

    @Test fun exportingAGroupPhotoKeepsTheBytesUntilThePickerFinishes() {
        val bytes = byteArrayOf(-1, -40, -1, 0, 1, 2)
        val file = roofPhotoFile(bytes)
        try {
            assertEquals("rooftop.jpg", file.name)
            assertContentEquals(bytes, SystemFileSystem.source(file.localPath).buffered().use { it.readByteArray() })
        } finally { file.discard() }
        assertFalse(SystemFileSystem.exists(file.directory))
    }

    @Test fun specialMovesRespectChargesAndCooldowns() {
        val me = Json.parseToJsonElement("""{"hp":90,"stars":3,"heals":1,"last":"SHIELD"}""").jsonObject
        val rival = Json.parseToJsonElement("""{"burnTurns":2}""").jsonObject
        assertTrue(canMove("METEOR", me, rival))
        assertTrue(canMove("BLOOM", me, rival))
        assertFalse(canMove("SHIELD", me, rival))
        assertFalse(canMove("FLAME", me, rival))
        assertFalse(canMove("METEOR", rival, me))
    }
}
