package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import com.kwanwoo.app.core.network.MobileFeature
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.feature.memo.MemoColor
import com.kwanwoo.app.feature.memo.MemoRequest
import com.kwanwoo.app.feature.memo.createMemo
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.serialization.json.*

internal data class NoteText(val title: String, val content: String) {
    fun request(version: Long, key: String) = buildJsonObject {
        put("title", title)
        put("content", content)
        put("version", version)
        put("operationKey", key)
    }
}

internal data class NoteRevision(
    val text: NoteText,
    val version: Long,
    val pending: Boolean = false,
    val conflicted: Boolean = false,
)

internal fun JsonObject.noteRevision(text: NoteText = NoteText(str("title"), str("content"))) =
    NoteRevision(text, getValue("version").jsonPrimitive.long, flag("pending"), flag("conflicted"))

internal class SharedDraft(initial: NoteRevision) {
    var base by mutableStateOf(initial)
        private set
    var input by mutableStateOf(initial.text)
    var latest by mutableStateOf(initial.takeIf { it.conflicted })
        private set
    var confirmed by mutableStateOf(false)
        private set
    val dirty get() = input != base.text
    private var retryRequest: JsonObject? = null

    @OptIn(ExperimentalUuidApi::class)
    private fun submission(): JsonObject {
        val saved = retryRequest
        if (saved != null && saved.str("title") == input.title && saved.str("content") == input.content &&
            saved.num("version") == base.version) return saved
        return input.request(base.version, Uuid.random().toString()).also { retryRequest = it }
    }

    suspend fun save(api: KwanwooApi, path: String): String {
        val submitted = input
        val request = submission()
        val result = try {
            api.studio(path, "PUT", request).jsonObject
        } catch (error: ApiException) {
            if (error.statusCode != 409) throw error
            receive(api.studio(path).jsonObject.noteRevision(), conflict = true)
            return "다른 편집이 있어요. 두 내용을 확인해 주세요."
        }
        if (result.flag("conflicted")) {
            receive(api.studio(path).jsonObject.noteRevision(), conflict = true)
            return "저장본에 충돌이 있어요."
        }
        resolve(result.noteRevision(submitted), keep = true)
        // The editor tracks the server's pending state across refreshes.
        return if (base.pending) "" else "메모를 저장했어요."
    }

    fun receive(server: NoteRevision, conflict: Boolean = false) {
        val current = latest ?: base
        if (!conflict && (server == current || (server.version < current.version && !current.conflicted))) return
        when {
            conflict || server.conflicted || latest != null -> latest = server
            server.version == base.version -> {
                // A background flush can finish without changing the version.
                if (!dirty) input = server.text
                confirmed = base.pending && !server.pending
                base = server
            }
            dirty || base.pending -> latest = server
            else -> resolve(server, keep = false)
        }
    }

    fun resolve(server: NoteRevision, keep: Boolean) {
        base = server
        retryRequest = null
        confirmed = false
        if (!keep) input = server.text
        latest = null
    }
}

@OptIn(ExperimentalUuidApi::class)
@Suppress("DEPRECATION")
@Composable
internal fun Studio.SharedEditor(path: String, note: JsonObject, owner: Boolean) {
    val draft = remember(path) { SharedDraft(note.noteRevision()) }
    LaunchedEffect(note) { draft.receive(note.noteRevision()) }
    SideEffect { dirtyNote = draft.dirty || draft.latest != null }
    DisposableEffect(path) { onDispose { dirtyNote = false } }
    val text = draft.input
    var reference by remember(path) { mutableStateOf<NoteRevision?>(null) }
    val conflict = draft.latest
    val status = conflict ?: draft.base
    when {
        status.conflicted -> Text(
            if (owner) "저장본과 충돌했어요. 개인 메모에서 저장본을 다시 불러온 뒤 반영 상태를 확인해 주세요."
            else "저장본과 충돌했어요. 소유자가 개인 메모에서 저장본을 다시 불러와야 편집할 수 있어요.",
            color = MaterialTheme.colorScheme.error,
        )
        status.pending -> Text("저장 요청을 받았어요. 반영 대기 중입니다.")
        draft.confirmed && conflict == null -> Text(
            if (draft.dirty) "이전 저장 요청이 반영됐어요. 새로 입력한 내용은 저장해 주세요." else "저장 요청이 반영됐어요."
        )
    }
    if (status.pending || status.conflicted) {
        Action("반영 상태 확인", !busy) { refresh() }
    }
    Input(if (conflict == null) "제목" else "내 입력 · 제목", text.title) { draft.input = draft.input.copy(title = it) }
    BlockInput("내용", text.content, showTools = MobileFeature.PROJECTS.key in api.serverFeatures.collectAsState().value) {
        draft.input = draft.input.copy(content = it)
    }
    val valid = text.title.isNotBlank() || text.content.isNotBlank()
    if (conflict == null) {
        Action("내용 저장", !busy && valid && draft.dirty) {
            perform { draft.save(this, path) }
        }
        reference?.takeIf { it.version == draft.base.version && draft.dirty }?.let { latest ->
            Tile("병합 참고 · ${latest.text.title}") {
                Text(latest.text.content)
                Action("참고 내용 닫기") { reference = null }
            }
        }
    } else {
        val clipboard = LocalClipboardManager.current
        val creationKey = remember(text) { Uuid.random().toString() }
        val operationKey = remember(text) { Uuid.random().toString() }
        val label = if (conflict.conflicted) "충돌한 내용" else "최신 저장본"
        Tile("$label · ${conflict.text.title}") {
            Text(conflict.text.content)
            Strip {
                Action("내 입력 복사") {
                    clipboard.setText(AnnotatedString(text.title + "\n" + text.content))
                    message = "복사했어요."
                }
                Action("개인 사본 저장", valid && !busy) {
                    perform {
                        createMemo(MemoRequest(text.title, text.content, MemoColor.MINT, false, null,
                            creationKey, operationKey), draft = false)
                        "개인 메모에 사본을 저장했어요."
                    }
                }
            }
            if (!conflict.conflicted) {
                ConfirmButton("최신본에서 다시 편집", "내 입력을 최신본으로 바꿀까요?", !busy) {
                    draft.resolve(conflict, keep = false)
                    message = ""
                }
                Action("내 입력을 유지하고 직접 병합", !busy) {
                    reference = conflict
                    draft.resolve(conflict, keep = true)
                    message = "내용을 검토한 뒤 저장해 주세요."
                }
            }
        }
    }
    if (owner) EditHistory(path, draft)
}

@Composable
private fun Studio.EditHistory(path: String, draft: SharedDraft) {
    var show by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf("") }
    Action(if (show) "변경 기록 닫기" else "최근 변경 기록 10건") { show = !show }
    if (show) Load("$path/edits") { result ->
        result.jsonArray.forEach { entry ->
            val item = entry.jsonObject
            val id = item.str("id")
            Action(item.str("savedAt").shortDate() + " · " + item.str("editor")) {
                selected = if (selected == id) "" else id
            }
            if (selected == id) {
                Tile("수정 전 · " + item.str("title")) { Text(item.str("content")) }
                Tile("수정 후 · " + item.str("afterTitle")) { Text(item.str("afterContent")) }
                ConfirmButton("수정 전 내용 불러오기", "편집 중인 내용을 바꿀까요? 저장하면 반영됩니다.", !busy) {
                    draft.input = NoteText(item.str("title"), item.str("content"))
                    show = false
                }
            }
        }
    }
}
