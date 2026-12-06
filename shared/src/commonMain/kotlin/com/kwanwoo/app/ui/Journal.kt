package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.BookReviewDraft
import com.kwanwoo.app.data.COLLECTION_PAGE_SIZE
import com.kwanwoo.app.data.CollectionDraft
import com.kwanwoo.app.data.DiaryDraft
import com.kwanwoo.app.data.DiaryImage
import com.kwanwoo.app.data.EditorText
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.safeHttpLink
import com.kwanwoo.app.data.MAX_ATTACHMENTS
import com.kwanwoo.app.data.PhotoAttachment
import com.kwanwoo.app.data.RemoteBookReview
import com.kwanwoo.app.data.RemoteCollection
import com.kwanwoo.app.data.RemoteDiary
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.collectionLink
import com.kwanwoo.app.data.deleteBookReview
import com.kwanwoo.app.data.deleteCollections
import com.kwanwoo.app.data.deleteDiary
import com.kwanwoo.app.data.loadBookReview
import com.kwanwoo.app.data.loadBookReviews
import com.kwanwoo.app.data.loadCollection
import com.kwanwoo.app.data.loadCollectionTotal
import com.kwanwoo.app.data.loadDiaries
import com.kwanwoo.app.data.loadDiary
import com.kwanwoo.app.data.rememberPhotoPicker
import com.kwanwoo.app.data.rememberEditorDraft
import com.kwanwoo.app.data.saveBookReview
import com.kwanwoo.app.data.saveCollection
import com.kwanwoo.app.data.saveDiary
import com.kwanwoo.app.data.uploadCollectionPhoto
import com.kwanwoo.app.data.uploadDiaryPhotos
import kotlinx.coroutines.delay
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

@Composable
internal fun CollectionScreen(api: KwanwooApi, openExternal: (String) -> Unit, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var deletion by remember { mutableStateOf<List<RemoteCollection>?>(null) }
    var pager by remember(query) { mutableStateOf(FeaturePagerState<RemoteCollection>()) }
    var total by remember(api) { mutableStateOf<Long?>(null) }
    var totalRevision by remember(api) { mutableIntStateOf(0) }

    val requestedRevision = totalRevision
    LaunchedEffect(api, requestedRevision) {
        try {
            val count = api.loadCollectionTotal()
            if (totalRevision == requestedRevision) total = count
        } catch (exception: Exception) {
            exception.requestError("전체 소장본 개수를 불러오지 못했습니다", onUnauthorized)
        }
    }

    fun search(value: String) {
        val keyword = value.trim()
        if (query == keyword) return
        selected = emptySet()
        selecting = false
        query = keyword
    }

    val searchAvailable = !creating && deletion == null
    LaunchedEffect(searchText, searchAvailable) {
        if (searchAvailable && searchText.trim() != query) {
            delay(300)
            search(searchText)
        }
    }
    if (creating) {
        CollectionEditor(api, { creating = false }, {
            pager = FeaturePagerState()
            creating = false
            selecting = false
            selected = emptySet()
            totalRevision++
        }, onUnauthorized)
        return
    }
    val itemLabel = if (query.isEmpty()) "소장본" else "검색 결과"
    val count = if (pager.loading && pager.entries.isEmpty()) null
        else if (pager.nextPage != null || pager.error != null) "불러온 $itemLabel ${pager.entries.size}개"
        else "$itemLabel ${pager.entries.size}개"
    val subtitle = total?.let { "전체 소장본 ${it}개" } ?: count
    FeaturePage("컬렉션", onBack, subtitle = subtitle, trailing = {
        TextButton(onClick = { creating = true }) { Text("추가") }
    }) {
        FeatureSearch(searchText, { searchText = it }, "소장본 설명 검색", limit = 255, onClear = {
            searchText = ""
            search("")
        }) { search(searchText) }
        if (query.isNotEmpty() && total != null && count != null) {
            Text(count, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Row(Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = { selecting = !selecting; selected = emptySet() }) { Text(if (selecting) "선택 취소" else "선택") }
            if (selecting) {
                TextButton(enabled = selected.isNotEmpty() && !pager.loading, onClick = {
                    if (!pager.loading) {
                        deletion = pager.entries.filter { it.id in selected }.takeIf { it.isNotEmpty() }
                    }
                }) { Text("${selected.size}개 삭제") }
            }
        }
        val emptyMessage = if (query.isEmpty()) "아직 소장본이 없습니다" else "일치하는 소장본이 없습니다"
        FeaturePager(pager, emptyMessage, onUnauthorized, key = { it.id }, load = { page ->
            val result = api.loadCollection(page, query)
            FeatureItems(result.collection, result.nextPage(page))
        }) { item ->
            val link = item.url?.let(::collectionLink)
            val title = item.description.ifBlank { "소장본" }
            val toggle = { selected = if (item.id in selected) selected - item.id else selected + item.id }
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).clickable(enabled = selecting || link != null) {
                            if (selecting) toggle() else link?.let(openExternal)
                        }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (selecting) Checkbox(item.id in selected, onCheckedChange = { toggle() })
                        item.imgSrc?.takeIf { it.isNotBlank() }?.let {
                            AsyncImage(it.absoluteServerUrl(), "컬렉션 사진", Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            if (link != null) Text(link, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!selecting) {
                        IconButton(enabled = !pager.loading, onClick = {
                            if (!pager.loading) deletion = listOf(item)
                        }) {
                            Icon(Icons.Outlined.DeleteOutline, "$title 삭제", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    deletion?.let { items ->
        val item = items.singleOrNull()
        val ids = items.mapTo(linkedSetOf()) { it.id }
        ConfirmFeatureAction(
            title = if (item != null) "이 소장본을 삭제할까요?" else "소장본 ${ids.size}개를 삭제할까요?",
            message = item?.description?.trim()?.ifEmpty { "선택한 소장본" },
            confirmLabel = "삭제",
            onDismiss = { deletion = null },
            onUnauthorized = onUnauthorized,
            action = { api.deleteCollections(ids.toList()) },
            onSuccess = {
                pager = pager.afterCollectionDeletion(ids)
                selected = emptySet()
                selecting = false
                deletion = null
                totalRevision++
            },
            content = {
                item?.imgSrc?.takeIf { it.isNotBlank() }?.let {
                    AsyncImage(
                        it.absoluteServerUrl(), "삭제할 소장본 미리보기",
                        Modifier.fillMaxWidth().height(144.dp), contentScale = ContentScale.Fit,
                    )
                }
            },
        )
    }
}

internal fun FeaturePagerState<RemoteCollection>.afterCollectionDeletion(
    ids: Set<Long>,
): FeaturePagerState<RemoteCollection> {
    val remaining = entries.filterNot { it.id in ids }
    // Deletions shift rows into the last partly loaded page.
    val resumePage = nextPage?.let { remaining.size / COLLECTION_PAGE_SIZE }
    return FeaturePagerState(
        listState = listState,
        initialItems = FeatureItems(remaining, resumePage),
        loadImmediately = remaining.isEmpty(),
    )
}

@Composable
private fun CollectionEditor(api: KwanwooApi, onBack: () -> Unit, onSaved: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var description by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<PhotoAttachment?>(null) }
    var uploaded by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val asset = photo
    DisposableEffect(asset) { onDispose { asset?.discard() } }
    val pick = rememberPhotoPicker(1) { selection ->
        if (busy) selection.photos.forEach(PhotoAttachment::discard)
        else {
            selection.photos.firstOrNull()?.let { photo = it; uploaded = null }
            selection.photos.drop(1).forEach(PhotoAttachment::discard)
            error = selection.error
        }
    }
    val link = safeHttpLink(url)
    FeaturePage("컬렉션 추가", { if (!busy) onBack() }) {
        FeatureForm {
            FeatureField(description, { description = it }, "설명", 255, !busy)
            FeatureField(url, { url = it }, "링크 (https://…)", 2048, !busy)
            AttachmentPreviews(listOfNotNull(asset), !busy) { photo = null; uploaded = null }
            TextButton(enabled = !busy, onClick = pick) { Text(if (asset == null) "사진 선택" else "사진 변경") }
            FeatureError(error)
            Button(enabled = !busy && description.isNotBlank() && link != null && asset != null, onClick = {
                if (!busy && link != null && asset != null) scope.launch {
                    busy = true
                    error = null
                    try {
                        val imageUrl = uploaded ?: api.uploadCollectionPhoto(asset).also { uploaded = it }
                        api.saveCollection(CollectionDraft(description.trim(), imageUrl, link))
                        onSaved()
                    } catch (exception: Exception) {
                        error = exception.requestError("컬렉션을 저장하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "저장 중…" else "저장") }
        }
    }
}

@Composable
internal fun BookReviewsScreen(api: KwanwooApi, isAdmin: Boolean, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var searchText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var creating by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val reviewId = selectedId
    when {
        creating -> BookReviewEditor(api, null, { creating = false }, {
            creating = false
            selectedId = it.id
            revision++
        }, onUnauthorized)
        reviewId != null -> BookReviewDetails(api, reviewId, isAdmin, { selectedId = null }, {
            selectedId = null
            revision++
        }, { revision++ }, onUnauthorized)
        else -> FeaturePage("독후감", onBack, trailing = if (isAdmin) ({
            TextButton(onClick = { creating = true }) { Text("작성") }
        }) else null) {
            FeatureSearch(searchText, { searchText = it }, "독후감·책 검색") { query = searchText.trim() }
            FeaturePager(remember(query, revision) { FeaturePagerState() }, "표시할 독후감이 없습니다", onUnauthorized, key = { it.id }, load = { page ->
                val result = api.loadBookReviews(query, page)
                FeatureItems(result.reviews, (result.page + 1).takeIf { result.hasNext })
            }) { review ->
                JournalRow(review.reviewTitle, "${review.bookTitle} · ${review.bookAuthor} · ${review.rating}/5", review.excerpt) {
                    selectedId = review.id
                }
            }
        }
    }
}

@Composable
private fun BookReviewDetails(
    api: KwanwooApi, id: Long, isAdmin: Boolean,
    onBack: () -> Unit, onDeleted: () -> Unit, onUpdated: () -> Unit, onUnauthorized: () -> Unit,
) {
    var detail by remember(id) { mutableStateOf<RemoteBookReview?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var retry by remember(id) { mutableIntStateOf(0) }
    var editing by remember(id) { mutableStateOf(false) }
    var deleting by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, retry) {
        error = null
        try {
            detail = api.loadBookReview(id)
        } catch (exception: Exception) {
            error = exception.requestError("독후감 내용을 불러오지 못했습니다", onUnauthorized)
        }
    }
    val review = detail
    if (editing && review != null) {
        BookReviewEditor(api, review, { editing = false }, {
            detail = it
            editing = false
            onUpdated()
        }, onUnauthorized)
        return
    }
    FeaturePage("독후감", onBack) {
        FeatureForm {
            when {
                error != null -> FeatureError(error) { retry++ }
                review == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    Text(review.reviewTitle, style = MaterialTheme.typography.headlineSmall)
                    Text("${review.bookTitle} · ${review.bookAuthor}")
                    Text("별점 ${review.rating}/5")
                    review.finishedDate?.let { Text("완독일 $it") }
                    Text("${review.writerName} · ${review.registerTime.take(10)}", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text(review.content)
                    if (isAdmin) Row {
                        TextButton(onClick = { editing = true }) { Text("수정") }
                        TextButton(onClick = { deleting = true }) { Text("삭제") }
                    }
                }
            }
        }
    }
    if (deleting) ConfirmFeatureAction(
        "이 독후감을 삭제할까요?", confirmLabel = "삭제", onDismiss = { deleting = false }, onUnauthorized = onUnauthorized,
        action = { api.deleteBookReview(id) }, onSuccess = onDeleted,
    )
}

@Composable
private fun BookReviewEditor(
    api: KwanwooApi, initial: RemoteBookReview?, onBack: () -> Unit, onSaved: (RemoteBookReview) -> Unit, onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(initial?.reviewTitle.orEmpty()) }
    var book by remember { mutableStateOf(initial?.bookTitle.orEmpty()) }
    var author by remember { mutableStateOf(initial?.bookAuthor.orEmpty()) }
    var rating by remember { mutableIntStateOf(initial?.rating ?: 0) }
    var date by remember { mutableStateOf(initial?.finishedDate) }
    var datePicker by remember { mutableStateOf(false) }
    var content by remember { mutableStateOf(initial?.content.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val complete = title.isNotBlank() && book.isNotBlank() && author.isNotBlank() && rating in 1..5 && content.isNotBlank()
    FeaturePage(if (initial == null) "독후감 쓰기" else "독후감 수정", { if (!busy) onBack() }) {
        FeatureForm {
            FeatureField(title, { title = it }, "독후감 제목", 200, !busy)
            FeatureField(book, { book = it }, "책 제목", 200, !busy)
            FeatureField(author, { author = it }, "책 저자", 100, !busy)
            Text("별점", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { value ->
                    FilterChip(rating == value, { rating = value }, enabled = !busy, label = { Text(value.toString()) })
                }
            }
            TextButton(enabled = !busy, onClick = { datePicker = true }) { Text(date?.let { "완독일 $it" } ?: "완독일 선택") }
            FeatureField(content, { content = it }, "본문", 20000, !busy, multiline = true)
            FeatureError(error)
            Button(enabled = !busy && complete, modifier = Modifier.fillMaxWidth(), onClick = {
                if (!busy) scope.launch {
                    busy = true
                    error = null
                    try {
                        onSaved(api.saveBookReview(initial?.id, BookReviewDraft(title.trim(), book.trim(), author.trim(), rating, date, content.trim())))
                    } catch (exception: Exception) {
                        error = exception.requestError("독후감을 저장하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "저장 중…" else "저장") }
        }
    }
    if (datePicker) TodoDatePicker(date, false, null, { datePicker = false }, clearLabel = "완독일 지우기") {
        date = it
        datePicker = false
    }
}

@Composable
private fun FeatureSearch(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    limit: Int = 200,
    onClear: (() -> Unit)? = null,
    onSearch: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        FeatureField(
            value, onChange, label, limit,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
        Row(Modifier.align(Alignment.End)) {
            if (onClear != null) TextButton(onClick = onClear) { Text("초기화") }
            TextButton(onClick = onSearch) { Text("검색") }
        }
    }
}

@Composable
internal fun JournalRow(title: String, detail: String, preview: String? = null, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall)
            preview?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
internal fun ImagePreview(url: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { AsyncImage(url.absoluteServerUrl(), "사진", Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
