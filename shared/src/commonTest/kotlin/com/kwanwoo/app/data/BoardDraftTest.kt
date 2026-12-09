package com.kwanwoo.app.data

import kotlinx.io.Buffer
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.uuid.Uuid

class BoardDraftTest {
    @Test
    fun restoresPhotosAndReusesTheSamePublishId() {
        val path = Path(SystemTemporaryDirectory, "board-draft-test-${Uuid.random()}")
        val values = mutableMapOf<String, String>()
        val store = object : EditorDraftStore {
            override val photoDirectory = path
            override fun read(key: String): String? = values[key]
            override fun write(key: String, value: String?) {
                if (value == null) values.remove(key) else values[key] = value
            }
            override fun clearMember(memberId: Long) = clearBoardDraftFiles(memberId)
        }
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
