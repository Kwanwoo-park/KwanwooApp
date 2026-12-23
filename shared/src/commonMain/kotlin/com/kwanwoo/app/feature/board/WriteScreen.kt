package com.kwanwoo.app.feature.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.BlockTools
import androidx.compose.runtime.collectAsState
import com.kwanwoo.app.core.network.MobileFeature
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.storage.EditorText
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.rememberEditorDraft
import com.kwanwoo.app.core.storage.rememberPhotoPicker
import com.kwanwoo.app.core.storage.writePost
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.design.AttachmentPreviews
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@Composable
internal fun WriteScreen(
    contentPadding: PaddingValues,
    api: KwanwooApi,
    memberId: Long,
    share: IncomingShare?,
    excerpt: String?,
    consumeExcerpt: () -> Unit,
    payout: PayoutSelection?,
    selectPayout: () -> Unit,
    clearPayout: () -> Unit,
    onShareImported: () -> Unit,
    onPublished: (Long) -> Unit,
    onShelved: (() -> Unit)? = null,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val draft = rememberEditorDraft(memberId, "board", EditorText(visibility = BoardVisibility.PUBLIC), autoSave = true)
    val content = draft.text.content
    val visibility = draft.text.visibility
    var publishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canEdit = memberId > 0 && !publishing && share == null
    val boardDraft = rememberBoardDraft(memberId)
    LaunchedEffect(boardDraft, share, publishing) {
        if (share != null && memberId > 0 && !publishing) {
            error = boardDraft.importShare(share)
            val caption = share.payload.text.trim()
            val existing = draft.text.content
            if (caption.isNotEmpty() && existing != caption && !existing.endsWith("\n\n$caption")) {
                draft.update(draft.text.copy(content = if (existing.isBlank()) caption else "$existing\n\n$caption"))
            }
            onShareImported()
        }
    }
    val photos = boardDraft.photos
    val pickPhotos = rememberPhotoPicker(MAX_ATTACHMENTS - photos.size, boardDraft.directory) { selection ->
        if (memberId > 0 && !publishing) boardDraft.add(selection.photos)
        else selection.photos.forEach(PhotoAttachment::discard)
        error = selection.error
    }
    DisposableEffect(boardDraft) {
        onDispose { if (boardDraft.directory == null) boardDraft.clear() }
    }

    val terms = boardDraft.sale
    fun canPublish(): Boolean =
        canEdit && photos.isNotEmpty() && draft.text.content.length <= 8000 && draft.text.content.isNotBlank() &&
            (terms == null || (terms.valid() && payout != null))

    var confirmation by remember(terms, payout) { mutableStateOf<(() -> Unit)?>(null) }

    var publishTime by remember { mutableStateOf("") }
    fun publish(shelve: Boolean = false, at: String? = null, confirmed: Boolean = false) {
        if (!canPublish()) return
        if (terms != null && !confirmed) {
            confirmation = { publish(shelve, at, confirmed = true) }
            return
        }
        val sale = terms?.let { BoardSale(it, payout?.account ?: return) }
        val text = draft.text
        val attachments = photos.toList()
        publishing = true
        error = null
        scope.launch {
            try {
                val destination = (at ?: if (shelve) "draft" else "live") +
                    if (sale == null) "" else "/paid/${payout?.revision}"
                val id = api.writePost(text.content, text.visibility, attachments,
                    boardDraft.submissionId(text, destination), shelve && at == null, at, sale)
                clearPayout()
                boardDraft.clear()
                draft.clear()
                if (shelve) onShelved?.invoke() else onPublished(id)
            } catch (exception: Exception) {
                error = exception.requestError("게시글을 작성하지 못했습니다", onUnauthorized)
            } finally {
                publishing = false
            }
        }
    }

    if (confirmation != null && terms != null && payout != null) AlertDialog(
        onDismissRequest = { confirmation = null },
        title = { Text("유료 게시글로 저장할까요?") },
        text = { Text("${terms.preview.trim()}\n판매가 ${terms.price.toLong().groupedDigits()}원\n정산 계좌 끝자리 ${payout.account.takeLast(4)}") },
        confirmButton = { TextButton(onClick = {
            val submit = confirmation
            confirmation = null
            submit?.invoke()
        }) { Text("확인") } },
        dismissButton = { TextButton(onClick = { confirmation = null }) { Text("취소") } },
    )

    Column(
        modifier = Modifier.fillMaxSize().padding(contentPadding).background(MaterialTheme.colorScheme.surface)
            .imePadding().verticalScroll(rememberScrollState()),
    ) {
        AppHeader("게시글 작성")
        Column(
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp)
                .fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (share != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = pickPhotos, enabled = canEdit && photos.size < MAX_ATTACHMENTS, shape = RoundedCornerShape(6.dp)) {
                Text(if (photos.isEmpty()) "사진 선택" else "사진 추가 (${photos.size}/$MAX_ATTACHMENTS)")
            }
            AttachmentPreviews(photos, canEdit, boardDraft::remove)
            if (photos.isEmpty()) {
                Text("본문을 작성하려면 먼저 사진을 선택해 주세요.", style = MaterialTheme.typography.bodySmall)
            }
            com.kwanwoo.app.feature.studio.BlockInput(
                "본문", content, api, post = true, enabled = canEdit && photos.isNotEmpty(),
                showTools = MobileFeature.PROJECTS.key in api.serverFeatures.collectAsState().value,
                modifier = Modifier.fillMaxWidth().height(170.dp), unauthorized = onUnauthorized,
            ) { draft.update(draft.text.copy(content = it)) }
            if (excerpt != null) {
                Strip {
                    val merged = listOf(content, excerpt).filter { it.isNotEmpty() }.joinToString("\n")
                    Action("메모 발췌문 추가", canEdit && photos.isNotEmpty() && merged.length <= 8000) {
                        draft.update(draft.text.copy(content = merged))
                        consumeExcerpt()
                    }
                    Action("취소", canEdit, consumeExcerpt)
                }
            }
            VisibilityPicker(visibility, canEdit) { draft.update(draft.text.copy(visibility = it)) }
            SaleFields(terms, payout, canEdit, change = {
                if (terms == null || it == null) clearPayout()
                boardDraft.updateSale(it)
            }, choose = selectPayout)
            if (draft.hasStoredDraft || ((terms != null || photos.isNotEmpty()) && boardDraft.directory != null)) {
                Text("이 기기에 임시저장됨", style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !publishing, onClick = {
                    clearPayout()
                    boardDraft.clear()
                    draft.clear(restoreOriginal = true)
                }) { Text("임시저장 지우기") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (onShelved != null && photos.isNotEmpty()) {
                OutlinedButton(onClick = { publish(true) }, enabled = canPublish()) { Text("사진과 함께 서버에 임시저장") }
                OutlinedTextField(publishTime, { publishTime = it }, Modifier.fillMaxWidth(), enabled = canEdit,
                    label = { Text("예약 시각 · 한국 시간 YYYY-MM-DD HH:mm") }, singleLine = true)
                OutlinedButton(onClick = { publish(true,publishTime.trim().replace(" ","T")) },
                    enabled = canPublish() && publishTime.isNotBlank()) { Text("예약하기") }
            }
            Button(
                enabled = canPublish(), onClick = { publish() }, shape = RoundedCornerShape(6.dp),
                modifier = Modifier.align(Alignment.End),
            ) { Text(if (publishing) "게시 중…" else "게시하기") }
        }
    }
}
