package com.kwanwoo.app.feature.journal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.design.FeaturePager
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.feature.todo.TodoDatePicker
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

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
    if (deleting) ConfirmAction(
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
