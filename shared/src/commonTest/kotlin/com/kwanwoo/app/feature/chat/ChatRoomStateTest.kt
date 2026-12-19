package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.lazy.LazyListState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatRoomStateTest {
    @Test
    fun coveringTheTimelinePausesReadUpdatesUntilTheLatestMessageIsVisible() {
        val state = ChatRoomState(LazyListState(), startMessageId = "quoted")
        assertNull(state.visibleMessage("first"))
        state.dialog = RoomDialog.Search
        assertNull(state.visibleMessage("second"))
        state.dialog = RoomDialog.Photo("second", 0)
        assertNull(state.visibleMessage("third"))
        state.dialog = null
        state.feature = RoomFeature.DETAILS
        state.incoming(2)
        assertEquals(2, state.unseenMessages)
        assertNull(state.visibleMessage("latest"))
        state.feature = null
        assertEquals("latest", state.visibleMessage("latest"))
        state.markRead(ChatPresence(), "latest")
        assertEquals(0, state.unseenMessages)
    }

    @Test
    fun scrollingAwayFromTheNewestRowAccumulatesUnseenMessages() {
        for (list in listOf(LazyListState(1, 0), LazyListState(0, 10))) {
            val state = ChatRoomState(list, startMessageId = null)
            state.incoming(2)
            state.incoming(1)
            assertNull(state.visibleMessage("latest"))
            state.markRead(ChatPresence(), null)
            assertEquals(3, state.unseenMessages)
        }
    }
}
