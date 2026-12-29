package com.kwanwoo.app.feature.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.core.network.collectionLink
import com.kwanwoo.app.core.network.safeHttpLink
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.rememberPhotoPicker
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.loadCollectionTotal
import com.kwanwoo.app.design.AttachmentPreviews
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.design.FeaturePager
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun CollectionScreen(
    api: KwanwooApi,
    openExternal: (String) -> Unit,
    onBack: () -> Unit,
    onUnauthorized: () -> Unit,
    workspaceTabs: (@Composable () -> Unit)? = null,
) {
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
    FeaturePage("소장본", onBack, subtitle = subtitle, trailing = {
        TextButton(onClick = { creating = true }) { Text("추가") }
    }) {
        workspaceTabs?.invoke()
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
                            AsyncImage(it.absoluteServerUrl(), "소장본 사진", Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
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
        ConfirmAction(
            title = if (item != null) "이 소장본을 삭제할까요?" else "소장본 ${ids.size}개를 삭제할까요?",
            message = item?.description?.trim()?.ifEmpty { "선택한 소장본" },
            confirmLabel = "삭제",
            onDismiss = { deletion = null },
            onUnauthorized = onUnauthorized,
            action = { api.deleteCollections(ids.toList()) },
            onSuccess = {
                pager = pager.afterDeletion(ids)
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

internal fun FeaturePagerState<RemoteCollection>.afterDeletion(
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
    val link = if (url.isBlank()) "" else safeHttpLink(url)
    FeaturePage("소장본 추가", { if (!busy) onBack() }) {
        FeatureForm {
            FeatureField(description, { description = it }, "설명 (선택)", 255, !busy)
            FeatureField(url, { url = it }, "링크 (선택, https://…)", 255, !busy)
            AttachmentPreviews(listOfNotNull(asset), !busy) { photo = null; uploaded = null }
            TextButton(enabled = !busy, onClick = pick) { Text(if (asset == null) "사진 선택" else "사진 변경") }
            FeatureError(if (link == null) "http:// 또는 https://로 시작하는 주소를 입력해 주세요." else error)
            Button(enabled = !busy && link != null && asset != null, onClick = {
                if (!busy && link != null && asset != null) scope.launch {
                    busy = true
                    error = null
                    try {
                        val imageUrl = uploaded ?: api.uploadCollectionPhoto(asset).also { uploaded = it }
                        api.saveCollection(CollectionDraft(description.trim(), imageUrl, link))
                        onSaved()
                    } catch (exception: Exception) {
                        error = exception.requestError("소장본을 저장하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "저장 중…" else "저장") }
        }
    }
}
