package com.kwanwoo.app.core.storage

import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.SendChatMessageRequest
import com.kwanwoo.app.feature.board.BoardDraft
import com.kwanwoo.app.feature.chat.ChatComposer
import com.kwanwoo.app.feature.chat.ChatInput
import com.kwanwoo.app.feature.chat.ChatTextDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.writeString
import kotlinx.serialization.json.Json

class EditorDraftTest {
    @Test
    fun unsentPhotosAndUploadIdAreScopedToRoomAndMember() {
        val folder = Path(SystemTemporaryDirectory, "attachments-${Uuid.random()}")
        val store = MemoryDrafts(folder)
        val first = ChatComposer(store, 7, "room").attachments
        val photo = cachePhoto(Buffer().apply { write("GIF89a-sample".encodeToByteArray()) }, requireNotNull(first.directory))
        try {
            first.attach(listOf(photo))
            first.uploaded("message-1")
            assertTrue(ChatComposer(store, 7, "other").attachments.photos.isEmpty())
            assertTrue(ChatComposer(store, 8, "room").attachments.photos.isEmpty())
            BoardDraft(store, 7).clear()
            val composer = ChatComposer(store, 7, "room")
            val restored = composer.attachments
            assertEquals(listOf(photo), restored.photos)
            assertEquals("message-1", restored.uploadId)
            composer.update(ChatInput("사진 이후에 보낼 내용"))
            assertFalse(composer.confirm("another-id"))
            assertTrue(SystemFileSystem.exists(photo.path))
            assertTrue(composer.confirm("message-1"))
            assertEquals("사진 이후에 보낼 내용", composer.value.text)
            assertFalse(SystemFileSystem.exists(photo.path))
            assertNull(ChatComposer(store, 7, "room").attachments.uploadId)
        } finally {
            store.clearMember(7)
            SystemFileSystem.delete(folder, mustExist = false)
        }
    }

    @Test
    fun chatDraftSurvivesRestartAndOnlyClearsAfterItsOwnReceipt() {
        val store = MemoryDrafts()
        val pending = ChatTextDraft("안녕", SendChatMessageRequest("message-1", "안녕", "TALK", "room", "original"))
        val draft = ChatInput("안녕", "original", pending)
        ChatComposer(store, 7, "room").update(draft)
        assertEquals(ChatInput(), ChatComposer(store, 8, "room").value)
        assertEquals(ChatInput(), ChatComposer(store, 7, "another").value)
        val restored = ChatComposer(store, 7, "room")
        assertEquals(draft, restored.value)
        assertFalse(restored.confirm("other-message"))
        restored.update(draft.copy(text = "새 내용"))
        assertTrue(restored.confirm("message-1"))
        assertEquals(ChatInput("새 내용", "original"), ChatComposer(store, 7, "room").value)
        restored.update(draft)
        assertTrue(restored.confirm("message-1"))
        assertEquals(ChatInput(), ChatComposer(store, 7, "room").value)
    }

    @Test
    fun sharedPhotosAreBoundToTheMemberAndImportedOnce() = runTest {
        val inbox = Path(SystemTemporaryDirectory, "share-test-${Uuid.random()}")
        val folder = Path(inbox, "123_${Uuid.random()}")
        val drafts = Path(inbox, "drafts")
        val store = MemoryDrafts(drafts)
        SystemFileSystem.createDirectories(folder)
        val photo = cachePhoto(Buffer().apply { write("GIF89a-sample".encodeToByteArray()) }, folder)
        val payload = SharePayload("사진", listOf(photo.filename, "../outside"))
        SystemFileSystem.sink(Path(folder, "manifest.json")).buffered().use { it.writeString(Json.encodeToString(payload)) }
        val share = requireNotNull(nextShare(inbox, 7))
        try {
            assertEquals(listOf(photo.filename), share.payload.files)
            assertNull(nextShare(inbox, 8))
            val board = BoardDraft(store, 7)
            assertNull(board.importShare(share))
            val restored = BoardDraft(store, 7)
            assertNull(restored.importShare(requireNotNull(nextShare(inbox, 7))))
            assertEquals(1, restored.photos.size)
            assertTrue(SystemFileSystem.exists(restored.photos.single().path))
            assertTrue(BoardDraft(store, 8).photos.isEmpty())
            clearMemberShares(inbox, 8)
            assertTrue(SystemFileSystem.exists(share.folder))
            clearMemberShares(inbox, 7)
            assertNull(nextShare(inbox, 7))
        } finally {
            share.finish()
            store.clearMember(7)
            SystemFileSystem.delete(drafts, mustExist = false)
            SystemFileSystem.delete(inbox, mustExist = false)
        }
    }

    @Test
    fun draftsRestorePerMemberWithDiaryOptIn() {
        val store = MemoryDrafts()
        val empty = EditorText(visibility = BoardVisibility.PUBLIC)
        val updated = EditorText("일기", "보관할 글", BoardVisibility.PRIVATE)
        fun draft(owner: Long, kind: String, autoSave: Boolean) =
            EditorDraft(store, editorDraftKey(owner, kind), empty, autoSave, restoreVisibility = true)

        draft(7, "board", true).update(updated)
        assertEquals(updated, draft(7, "board", true).text)
        assertEquals(empty, draft(8, "board", true).text)
        val diary = draft(7, "diary:new", false)
        diary.update(updated)
        assertFalse(diary.hasStoredDraft)
        diary.enable(true)
        assertEquals(updated, draft(7, "diary:new", false).text)
        diary.clear()
        assertEquals(updated, diary.text)
        assertFalse(diary.hasStoredDraft)
        assertEquals(empty, draft(7, "diary:new", false).text)
        assertEquals(updated, draft(7, "board", true).text)
    }

    @Test
    fun roofPhotoAppendsToOnlyTheCurrentMembersDraft() = runTest {
        val path = Path(SystemTemporaryDirectory, "roof-test-${Uuid.random()}")
        val store = MemoryDrafts(path)
        try {
            val draft = BoardDraft(store, 5)
            val before = cachePhoto(Buffer().apply { write("GIF89a-photo".encodeToByteArray()) }, requireNotNull(draft.directory))
            draft.add(listOf(before))
            assertNotNull(draft.importRoofPhoto("R0lGODlhAAAA"))
            assertNotNull(draft.importRoofPhoto("/9j/!"))
            assertEquals(listOf(before), draft.photos)
            assertNull(draft.importRoofPhoto("/9j/4AAQSkZJRgAB/9k="))
            val restored = BoardDraft(store, 5).photos
            assertEquals(2, restored.size)
            assertEquals(before, restored.first())
            assertEquals("image/jpeg", restored.last().mediaType)
            assertTrue(BoardDraft(store, 6).photos.isEmpty())
        } finally {
            store.clearMember(5)
            SystemFileSystem.delete(path, mustExist = false)
        }
    }

    @Test
    fun restoresPhotosAndReusesTheSamePublishId() {
        val path = Path(SystemTemporaryDirectory, "board-draft-test-${Uuid.random()}")
        val store = MemoryDrafts(path)
        try {
            val draft = BoardDraft(store, 5)
            val directory = requireNotNull(draft.directory)
            val photos = List(2) {
                cachePhoto(Buffer().apply { write("GIF89a\u0001\u0000photo".encodeToByteArray()) }, directory)
            }
            draft.add(photos)
            val text = EditorText(content = "본문", visibility = BoardVisibility.PRIVATE)
            val firstId = draft.submissionId(text)
            val restored = BoardDraft(store, 5)
            assertEquals(photos, restored.photos)
            assertEquals(firstId, restored.submissionId(text))
            assertEquals(emptyList(), BoardDraft(store, 6).photos)
            restored.remove(photos.first())
            assertNotEquals(firstId, restored.submissionId(text))
            restored.clear()
            assertFalse(SystemFileSystem.exists(photos.last().path))
            assertEquals(emptyList(), BoardDraft(store, 5).photos)
        } finally {
            store.clearMember(5)
            SystemFileSystem.delete(path, mustExist = false)
        }
    }
}

internal class MemoryDrafts(override val photoDirectory: Path? = null) : EditorDraftStore {
    private val values = mutableMapOf<String, String>()

    override fun keys(prefix: String) = values.keys.filter { it.startsWith(prefix) }

    override fun read(key: String) = values[key]

    override fun write(key: String, value: String?) {
        writeDraft(key, value) { name, text ->
            if (text == null) values.remove(name) else values[name] = text
        }
    }

    override fun clearMember(memberId: Long) {
        val prefix = editorDraftKey(memberId, "")
        values.keys.removeAll { it.startsWith(prefix) }
        clearPhotoDrafts(memberId)
    }
}
