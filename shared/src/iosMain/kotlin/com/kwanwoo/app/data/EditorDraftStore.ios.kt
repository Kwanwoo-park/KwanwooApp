package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSUserDefaults

@Composable
internal actual fun rememberEditorDraftStore(): EditorDraftStore = remember {
    val defaults = NSUserDefaults.standardUserDefaults
    object : EditorDraftStore {
        override fun read(key: String): String? = defaults.stringForKey(key)

        override fun write(key: String, value: String?) {
            if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, key)
        }

        override fun clearMember(memberId: Long) {
            defaults.dictionaryRepresentation().keys.filterIsInstance<String>()
                .filter { it.startsWith(editorDraftKey(memberId, "")) }.forEach(defaults::removeObjectForKey)
        }
    }
}
