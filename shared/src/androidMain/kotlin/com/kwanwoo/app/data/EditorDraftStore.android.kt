package com.kwanwoo.app.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.io.files.Path

@Composable
internal actual fun rememberDraftStore(): EditorDraftStore {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val preferences = context.getSharedPreferences("kwanwoo_editor_drafts", Context.MODE_PRIVATE)
        object : EditorDraftStore {
            override val photoDirectory = Path(context.noBackupFilesDir.path, "board-drafts")

            override fun read(key: String): String? = preferences.getString(key, null)

            override fun write(key: String, value: String?) {
                preferences.edit().putString(key, value).apply()
            }

            override fun clearMember(memberId: Long) {
                clearBoardDraftFiles(memberId)
                val editor = preferences.edit()
                preferences.all.keys.filter { it.startsWith(editorDraftKey(memberId, "")) }.forEach(editor::remove)
                editor.apply()
            }
        }
    }
}
