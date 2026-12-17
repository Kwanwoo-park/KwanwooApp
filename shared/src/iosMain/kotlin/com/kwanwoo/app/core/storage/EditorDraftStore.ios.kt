package com.kwanwoo.app.core.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.core.network.serverStorage
import com.kwanwoo.app.data.SERVER_ENVIRONMENT
import kotlinx.io.files.Path
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask

@Composable
internal actual fun rememberDraftStore(): EditorDraftStore = remember {
    val defaults = NSUserDefaults.standardUserDefaults
    val prefix = if (SERVER_ENVIRONMENT == "production") "" else serverStorage("draft") + ":"
    fun scoped(key: String) = prefix + key
    object : EditorDraftStore {
        override val photoDirectory = NSSearchPathForDirectoriesInDomains(
            NSApplicationSupportDirectory, NSUserDomainMask, true,
        ).firstOrNull()?.let { Path(it as String, serverStorage("board-drafts")) }

        override fun keys(prefix: String) = defaults.dictionaryRepresentation().keys.filterIsInstance<String>()
            .filter { it.startsWith(scoped(prefix)) }.map { it.removePrefix(scoped("")) }

        override fun read(key: String): String? = defaults.stringForKey(scoped(key))

        override fun write(key: String, value: String?) {
            writeDraft(key, value) { name, text ->
                if (text == null) defaults.removeObjectForKey(scoped(name))
                else defaults.setObject(text, scoped(name))
            }
        }

        override fun clearMember(memberId: Long) {
            clearPhotoDrafts(memberId)
            keys(editorDraftKey(memberId, "")).forEach { defaults.removeObjectForKey(scoped(it)) }
        }
    }
}
