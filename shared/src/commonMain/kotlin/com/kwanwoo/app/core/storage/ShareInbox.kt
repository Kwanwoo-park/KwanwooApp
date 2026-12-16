package com.kwanwoo.app.core.storage

import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class SharePayload(val text: String = "", val files: List<String> = emptyList(), val error: String? = null)

internal val inboxChanges = MutableStateFlow(0L)
fun checkSharedItems() = inboxChanges.update { it + 1 }

internal data class IncomingShare(val folder: Path, val payload: SharePayload) {
    val id = folder.name.substringAfter('_')
    fun finish() = removeShare(folder)
}

private fun removeShare(folder: Path) {
    if (!SystemFileSystem.exists(folder)) return
    SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it, mustExist = false) }
    SystemFileSystem.delete(folder, mustExist = false)
}

private val shareDirectory = Regex("[0-9]+_[0-9a-fA-F-]{36}")
private val sharedPhoto = Regex("photo-[0-9a-fA-F-]{36}\\.(jpg|png|gif)")

internal fun clearMemberShares(inbox: Path?, memberId: Long) {
    if (inbox == null || !SystemFileSystem.exists(inbox)) return
    for (folder in SystemFileSystem.list(inbox).filter { shareDirectory.matches(it.name) }) {
        val owner = Path(folder, "owner")
        if (SystemFileSystem.exists(owner) &&
            SystemFileSystem.source(owner).buffered().use { it.readString() } == memberId.toString()) removeShare(folder)
    }
}

internal fun nextShare(inbox: Path?, memberId: Long): IncomingShare? {
    if (inbox == null || !SystemFileSystem.exists(inbox)) return null
    val folders = SystemFileSystem.list(inbox)
    val yesterday = Clock.System.now().toEpochMilliseconds() - 86_400_000L
    for (partial in folders.filter { it.name.startsWith(".") && shareDirectory.matches(it.name.drop(1)) }) {
        val created = partial.name.drop(1).substringBefore('_').toLongOrNull() ?: continue
        if (created < yesterday) removeShare(partial)
    }
    for (folder in folders.filter { shareDirectory.matches(it.name) }.sortedBy { it.name }) {
        val owner = Path(folder, "owner")
        if (SystemFileSystem.exists(owner)) {
            val saved = SystemFileSystem.source(owner).buffered().use { it.readString() }
            if (saved != memberId.toString()) continue
        } else {
            val pending = Path(folder, ".owner")
            SystemFileSystem.sink(pending).buffered().use { it.writeString(memberId.toString()) }
            SystemFileSystem.atomicMove(pending, owner)
        }
        val payload = runCatching {
            SystemFileSystem.source(Path(folder, "manifest.json")).buffered().use { Json.decodeFromString<SharePayload>(it.readString()) }
        }.getOrElse { SharePayload(error = "공유한 항목을 읽지 못했습니다.") }
        val files = payload.files.filter(sharedPhoto::matches).distinct().take(MAX_ATTACHMENTS)
        return IncomingShare(folder, payload.copy(files = files))
    }
    return null
}
