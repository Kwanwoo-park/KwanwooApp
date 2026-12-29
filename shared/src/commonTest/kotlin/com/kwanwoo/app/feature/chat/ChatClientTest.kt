package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class ChatClientTest {
    @Test fun semanticVersions() {
        assertTrue(newer("1.10.0", "1.9.9"))
        assertFalse(newer("1.0.0", "1.0"))
        assertFalse(newer("", "1.2.3"))
    }

    @Test fun handoffUsesFreshResumeCredentialButNeverEchoesItInMedia() {
        val signal = VoiceCall("room", "call", true, "TAKEOVER").startSignal(true)
        val key = newResumeKey()
        assertEquals("TAKEOVER",signal.type)
        assertTrue(signal.frame(key).contains(key))
        assertFalse(signal.control("MEDIA").copy(sdp = "101").frame(key).contains(key))
        assertNotNull(signal.control("TRANSFERRED").terminalReason)
    }

    @Test fun remoteLeaveOnlyClosesTheMatchingRoom() {
        MockEngine { error("Room changes must not trigger another membership request") }.use { engine ->
            val navigation = AppNavigation()
            val chats = ChatListState(engine.testApi(), navigation) {}
            val room = ChatRoom("first", "room", "", "", 0)
            chats.open(room, "message")
            chats.leave("second")
            assertSame(room, chats.current)
            assertEquals(Screen.ChatRoom, navigation.screen)
            chats.leave("first")
            assertNull(chats.current)
            assertNull(chats.sourceMessageId)
            assertEquals(Screen.Chats, navigation.screen)
            chats.open(room)
            navigation.openPost(1L)
            chats.leave("first")
            assertNull(chats.current)
            assertEquals(Screen.PostDetail, navigation.screen)
        }
    }

    @Test fun remoteHideWinsAgainstALateEcho() = runTest {
        MockEngine { respond("{}", headers = jsonHeaders) }.use { engine ->
            val history = ChatHistory(engine.testApi(), "room", "me") {}
            val event = ChatRoomEvent.Posted(RemoteChatMessage("message",message = "hello"))
            history.receive(event) {}
            history.applyRemote(ClientEvent(123, "room", "HIDDEN", "message", mine = true))
            history.receive(event) {}
            assertTrue("message" in history.activity.removed)
            assertTrue(history.isRemoved("message"))
            assertFalse(history.messages.containsKey("message"))
        }
    }
}
