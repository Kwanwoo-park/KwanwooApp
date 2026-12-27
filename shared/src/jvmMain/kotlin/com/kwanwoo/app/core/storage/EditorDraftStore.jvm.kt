package com.kwanwoo.app.core.storage

import androidx.compose.runtime.Composable
import com.kwanwoo.app.data.WindowsVault
import com.kwanwoo.app.data.windowsDirectory
import kotlinx.io.files.Path

internal class WindowsDraftStore(directory: java.nio.file.Path) : EditorDraftStore {
    private val drafts = WindowsVault(directory.resolve("drafts.dat"))
    override val photoDirectory = Path(directory.resolve("photos").toString())

    override fun keys(prefix: String) = drafts.keys(prefix)
    override fun read(key: String) = drafts.get(key)
    override fun write(key: String, value: String?) {
        drafts.update(buildMap { writeDraft(key, value) { name, text -> put(name, text) } })
    }

    override fun clearMember(memberId: Long) {
        clearPhotoDrafts(memberId)
        drafts.update(keys(editorDraftKey(memberId, "")).associateWith { null })
    }
}

private val drafts by lazy { WindowsDraftStore(windowsDirectory) }

@Composable
internal actual fun rememberDraftStore(): EditorDraftStore = drafts
