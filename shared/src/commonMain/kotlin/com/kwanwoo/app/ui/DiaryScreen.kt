package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.DiaryDraft
import com.kwanwoo.app.data.DiaryImage
import com.kwanwoo.app.data.EditorText
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MAX_ATTACHMENTS
import com.kwanwoo.app.data.PhotoAttachment
import com.kwanwoo.app.data.RemoteDiary
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.deleteDiary
import com.kwanwoo.app.data.loadDiaries
import com.kwanwoo.app.data.loadDiary
import com.kwanwoo.app.data.rememberEditorDraft
import com.kwanwoo.app.data.rememberPhotoPicker
import com.kwanwoo.app.data.saveDiary
import com.kwanwoo.app.data.uploadDiaryPhotos
import kotlinx.coroutines.launch

@Composable
internal fun DiaryScreen(api: KwanwooApi, memberId: Long, initialId: Long?, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var selected by remember(initialId) { mutableStateOf(initialId) }
    var creating by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    val pager = remember(query, revision) { FeaturePagerState<RemoteDiary>() }
    var totalCount by remember(pager) { mutableStateOf<Long?>(null) }

    fun closeEditor() {
        if (initialId != null) onBack()
        else {
            creating = false
            selected = null
        }
    }
    if (creating || selected != null) {
        DiaryEditor(api, memberId, selected, onBack = ::closeEditor, onChanged = {
            revision++
            closeEditor()
        }, onUnauthorized = onUnauthorized)
        return
    }

    FeaturePage("일기", onBack, trailing = { TextButton(onClick = { creating = true }) { Text("일기 쓰기") } }) {
        FeatureSearch(searchText, { searchText = it }, "제목 검색", onClear = {
            searchText = ""
            query = ""
        }) { query = searchText.trim() }
        totalCount?.let { count ->
            Text(
                if (query.isEmpty()) "일기 ${count}개" else "검색 결과 ${count}개",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        FeaturePager(
            pager,
            if (query.isEmpty()) "작성한 일기가 없습니다" else "제목이 일치하는 일기가 없습니다",
            onUnauthorized,
            key = { it.id },
            load = { page ->
                val result = api.loadDiaries(query, page)
                totalCount = result.totalCount
                FeatureItems(result.diaries, result.nextPage.takeIf { result.hasNext })
            },
        ) { entry ->
            JournalRow(entry.title, "${entry.registerTime.take(10)} · ${if (entry.visibility == BoardVisibility.PRIVATE) "비공개" else "공개"}") {
                selected = entry.id
            }
        }
    }
}

@Composable
private fun DiaryEditor(
    api: KwanwooApi,
    memberId: Long,
    id: Long?,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    onUnauthorized: () -> Unit,
) {
    var diary by remember(id) { mutableStateOf<RemoteDiary?>(null) }
    var retry by remember(id) { mutableIntStateOf(0) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id, retry) {
        if (id == null) return@LaunchedEffect
        error = null
        try {
            diary = api.loadDiary(id)
        } catch (exception: Exception) {
            error = exception.requestError("일기를 불러오지 못했습니다", onUnauthorized)
        }
    }
    if (id != null && diary == null) {
        FeaturePage("일기", onBack) {
            FeatureForm {
                if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else FeatureError(error) { retry++ }
            }
        }
        return
    }

    val initial = diary
    val scope = rememberCoroutineScope()
    val original = EditorText(initial?.title.orEmpty(), initial?.content.orEmpty(), initial?.visibility ?: BoardVisibility.PRIVATE)
    val draft = rememberEditorDraft(memberId, "diary:${id ?: "new"}", original, automaticallySave = false, restoreVisibility = id == null)
    val (title, body, visibility) = draft.text
    val images = remember(initial) { mutableStateListOf<DiaryImage>().apply { addAll(initial?.images.orEmpty()) } }
    val attachments = remember(initial) { mutableStateListOf<PhotoAttachment>() }
    var busy by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    val remaining = MAX_ATTACHMENTS - images.size - attachments.size
    val pick = rememberPhotoPicker(remaining) { selection ->
        val accepted = if (busy) emptyList() else selection.photos.take((MAX_ATTACHMENTS - images.size - attachments.size).coerceAtLeast(0))
        attachments.addAll(accepted)
        selection.photos.drop(accepted.size).forEach(PhotoAttachment::discard)
        error = selection.error
    }
    DisposableEffect(attachments) { onDispose { attachments.forEach(PhotoAttachment::discard) } }

    fun leave() {
        if (busy) return
        val textNeedsConfirmation = !draft.enabled && draft.text != original
        val unsavedVisibility = id != null && visibility != original.visibility
        if (textNeedsConfirmation || attachments.isNotEmpty() ||
            images.toList() != initial?.images.orEmpty() || unsavedVisibility
        ) confirmLeave = true else onBack()
    }

    FeaturePage(if (id == null) "일기 쓰기" else "일기 수정", ::leave) {
        FeatureForm {
            FeatureField(title, { draft.update(draft.text.copy(title = it)) }, "제목", 200, !busy)
            FeatureField(body, { draft.update(draft.text.copy(content = it)) }, "본문", Int.MAX_VALUE, !busy, multiline = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BoardVisibility.entries.forEach { option ->
                    FilterChip(visibility == option, { draft.update(draft.text.copy(visibility = option)) }, enabled = !busy,
                        label = { Text(if (option == BoardVisibility.PRIVATE) "비공개" else "공개") })
                }
            }
            if (images.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(images) { image ->
                    Box {
                        AsyncImage(
                            image.imageUrl.absoluteServerUrl(), "일기 사진",
                            Modifier.size(92.dp).clip(RoundedCornerShape(8.dp)).clickable { preview = image.imageUrl },
                            contentScale = ContentScale.Crop,
                        )
                        if (!busy) Surface(Modifier.align(Alignment.TopEnd), shape = RoundedCornerShape(8.dp)) {
                            IconButton({ images.remove(image) }, Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Close, "사진 제외")
                            }
                        }
                    }
                }
            }
            AttachmentPreviews(attachments, !busy) { photo -> attachments.remove(photo); photo.discard() }
            TextButton(enabled = !busy && remaining > 0, onClick = pick) { Text("사진 첨부 (${images.size + attachments.size}/${MAX_ATTACHMENTS})") }
            if (memberId > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(draft.enabled, draft::enable, enabled = !busy)
                    Text("이 기기에만 일기 임시저장")
                }
                if (draft.hasStoredDraft) {
                    Text("본문 임시저장됨 · 사진은 다시 선택해야 합니다", style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = !busy, onClick = { draft.clear(restoreOriginal = true) }) { Text("임시저장 지우기") }
                }
            }
            FeatureError(error)
            Button(enabled = !busy && title.isNotBlank(), onClick = {
                if (!busy) scope.launch {
                    busy = true
                    error = null
                    try {
                        if (attachments.isNotEmpty()) {
                            images.addAll(api.uploadDiaryPhotos(attachments.toList()))
                            attachments.forEach(PhotoAttachment::discard)
                            attachments.clear()
                        }
                        api.saveDiary(DiaryDraft(id, title.trim(), body, visibility, images.toList()))
                        draft.clear()
                        onChanged()
                    } catch (exception: Exception) {
                        error = exception.requestError("일기를 저장하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "저장 중…" else "저장") }
            if (id != null) TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("일기 삭제") }
        }
    }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("저장하지 않은 일기를 닫을까요?") },
        confirmButton = { TextButton(onClick = onBack) { Text("닫기") } },
        dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("계속 작성") } },
    )
    if (confirmDelete && id != null) ConfirmFeatureAction(
        "이 일기를 삭제할까요?", confirmLabel = "삭제",
        onDismiss = { confirmDelete = false }, onUnauthorized = onUnauthorized, action = { api.deleteDiary(id) },
        onSuccess = {
            draft.clear()
            onChanged()
        },
    )
    preview?.let { ImagePreview(it) { preview = null } }
}
