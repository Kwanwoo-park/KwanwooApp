package com.kwanwoo.app.core.storage

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.kwanwoo.app.core.network.serverStorage
import kotlinx.io.files.Path

@Composable
internal actual fun rememberDraftStore(): EditorDraftStore {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val preferences = context.getSharedPreferences(serverStorage("kwanwoo_editor_drafts"), Context.MODE_PRIVATE)
        object : EditorDraftStore {
            override val photoDirectory = Path(context.noBackupFilesDir.path, serverStorage("board-drafts"))

            override fun keys(prefix: String) = preferences.all.keys.filter { it.startsWith(prefix) }

            override fun read(key: String): String? = preferences.getString(key, null)

            override fun write(key: String, value: String?) {
                val editor = preferences.edit()
                writeDraft(key, value) { name, text -> editor.putString(name, text) }
                editor.apply()
            }

            override fun clearMember(memberId: Long) {
                clearPhotoDrafts(memberId)
                val editor = preferences.edit()
                keys(editorDraftKey(memberId, "")).forEach(editor::remove)
                editor.apply()
            }
        }
    }
}
