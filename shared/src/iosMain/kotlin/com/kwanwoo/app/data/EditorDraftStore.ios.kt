package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import kotlinx.io.files.Path

@Composable
internal actual fun rememberDraftStore(): EditorDraftStore = remember {
    val defaults = NSUserDefaults.standardUserDefaults
    object : EditorDraftStore {
        override val photoDirectory = NSSearchPathForDirectoriesInDomains(
            NSApplicationSupportDirectory, NSUserDomainMask, true,
        ).firstOrNull()?.let { Path(it as String, "board-drafts") }

        override fun read(key: String): String? = defaults.stringForKey(key)

        override fun write(key: String, value: String?) {
            if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, key)
        }

        override fun clearMember(memberId: Long) {
            clearBoardDraftFiles(memberId)
            defaults.dictionaryRepresentation().keys.filterIsInstance<String>()
                .filter { it.startsWith(editorDraftKey(memberId, "")) }.forEach(defaults::removeObjectForKey)
        }
    }
}
