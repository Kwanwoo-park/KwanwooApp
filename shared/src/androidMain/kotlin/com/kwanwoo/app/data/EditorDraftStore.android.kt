package com.kwanwoo.app.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberEditorDraftStore(): EditorDraftStore {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val preferences = context.getSharedPreferences("kwanwoo_editor_drafts", Context.MODE_PRIVATE)
        object : EditorDraftStore {
            override fun read(key: String): String? = preferences.getString(key, null)

            override fun write(key: String, value: String?) {
                preferences.edit().putString(key, value).apply()
            }

            override fun clearMember(memberId: Long) {
                val editor = preferences.edit()
                preferences.all.keys.filter { it.startsWith(editorDraftKey(memberId, "")) }.forEach(editor::remove)
                editor.apply()
            }
        }
    }
}
