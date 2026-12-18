package com.kwanwoo.app

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.core.storage.MemoryDrafts
import com.kwanwoo.app.core.storage.draftTimestampKey
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.feature.memo.MemoBackup
import com.kwanwoo.app.feature.memo.MemoColor
import com.kwanwoo.app.feature.memo.MemoDraft
import com.kwanwoo.app.feature.notification.NotificationDestination
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.ui.model.Screen
import kotlin.test.*

class DeviceFeaturesTest {
    @Test
    fun privateAreasIncludeLocalCopiesAndAuthenticatedWebViews() {
        assertTrue(needsLock(LockMode.ALL, Screen.Feed, null))
        assertTrue(needsLock(LockMode.PRIVATE, Screen.Profile, FeatureRoute.Library))
        assertTrue(needsLock(LockMode.ACCOUNT, Screen.Feed, FeatureRoute.Transfer("friend@example.test", "친구")))
        assertTrue(needsLock(LockMode.PRIVATE, Screen.AccountTransactions, null))
        assertFalse(needsLock(LockMode.MEMO, Screen.Account, null))
        assertFalse(needsLock(LockMode.OFF, Screen.Memos, null))
        assertTrue(needsLock(LockMode.MEMO, Screen.Profile, FeatureRoute.Studio(StudioTab.NOTES)))
        for (page in listOf(EmbeddedPage.ORGANIZER, EmbeddedPage.ADMIN)) {
            assertTrue(needsLock(LockMode.MEMO, Screen.Profile, FeatureRoute.Web(page)))
            assertTrue(page.authenticated)
            assertFalse(page.permits("https://example.invalid" + page.path))
        }
    }

    @Test
    fun timestampsPreserveDottedIdsAndNeverCreateTheirOwnTimestamp() {
        val key = assertNotNull(draftTimestampKey("editor.42.memo:share:a.b"))
        assertEquals("editor.42.time:memo:share:a.b", key)
        assertNull(draftTimestampKey(key))
        assertNull(draftTimestampKey("editor.42"))
        assertNull(draftTimestampKey("other.42.board"))
    }

    @Test
    fun draftsAreScopedSortedAndMergePhotosWithText() {
        val drafts = MemoryDrafts()
        drafts.write("editor.7.board", "{}")
        drafts.write("editor.7.time:board", "100")
        drafts.write("editor.7.chat:abc", """{"text":"아직 작성 중"}""")
        drafts.write("editor.7.time:chat:abc", "150")
        drafts.write("editor.7.chat-photos:abc", "[]")
        drafts.write("editor.7.time:chat-photos:abc", "200")
        drafts.write("editor.70.chat:secret", """{"text":"secret"}""")
        val rows = draftRows(drafts, 7)
        assertEquals(listOf(DraftType.CHAT, DraftType.BOARD), rows.map { it.type })
        assertEquals(200L, rows.first().updated)
        assertTrue(rows.first().title.contains("아직 작성 중"))
        assertTrue(rows.first().title.contains("미전송 사진"))
        assertTrue(draftRows(drafts, 0).isEmpty())
        drafts.clearMember(7)
        assertTrue(draftRows(drafts, 7).isEmpty())
        assertEquals("secret", draftRows(drafts, 70).single().title)
    }

    @Test
    fun libraryOnlyOpensRecognizedDraftsAndDeletesTheirOwnTimestamp() {
        val store = MemoryDrafts()
        val memo = MemoDraft(store, 7, null, "file.1")
        val newMemo = MemoDraft(store, 7, null)
        val backup = MemoBackup("공유 초안", "내용", MemoColor.MINT, false, null, "request", null)
        memo.write(backup)
        newMemo.write(backup.copy(title = "새 초안"))
        store.write("editor.7.memo:invalid", "not-json")
        store.write("editor.7.chat:a", "not-json")

        val rows = draftRows(store, 7)
        assertEquals(setOf("공유 초안", "새 초안"), rows.map { it.title }.toSet())
        assertEquals(2, MemoDraft.list(store, 7).size)
        val shared = rows.single { it.title == "공유 초안" }
        assertTrue(shared.updated > 0)
        shared.delete(store, 7)
        assertNull(memo.read())
        assertNull(store.read("editor.7.time:memo:share:file.1"))
        assertEquals("새 초안", newMemo.label)
        assertNotNull(store.read("editor.7.time:memo:new"))
    }

    @Test
    fun deletingAnUnsentChatClearsItsTextAndPhotosOnly() {
        val store = MemoryDrafts()
        store.write("editor.7.chat:room", """{"text":"작성 중"}""")
        store.write("editor.7.chat-photos:room", """{"files":[]}""")
        store.write("editor.7.chat:other", """{"text":"다른 방"}""")
        store.write("editor.8.chat:room", """{"text":"다른 회원"}""")
        val row = draftRows(store, 7).filterIsInstance<DraftRow.Chat>().single { it.roomId == "room" }
        row.delete(store, 7)
        assertEquals("다른 방", draftRows(store, 7).single().title)
        assertEquals("다른 회원", draftRows(store, 8).single().title)
        assertTrue(store.keys("editor.7.").none { it.endsWith(":room") })
    }

    @Test
    fun notificationsKeepPreciseDestinationsAndFallBackForOlderMessages() {
        val chat = RemoteNotification(7, "대화", notiGroup = "CHAT", url = "room", targetId = "message-72")
        val todo = RemoteNotification(8, "할 일", notiGroup = "ADMIN", url = "/todo", targetId = "12")
        assertEquals(NotificationDestination.Chat("room", "message-72"), chat.destination())
        for (group in listOf("TASK", "MEETING")) {
            val notice = chat.copy(notiGroup = group, targetId = "19")
            assertEquals(NotificationDestination.Collaboration("room", "$group/19"), notice.destination())
            assertNull(notice.copy(url = "../other").destination())
            assertNull(notice.copy(targetId = "bad").destination())
        }
        assertEquals(NotificationDestination.Chat("room"), chat.copy(targetId = "../bad").destination())
        assertEquals(NotificationDestination.Todo(12), todo.destination())
        assertEquals(NotificationDestination.TodoReminder, todo.copy(targetId = "0").destination())
    }
}
