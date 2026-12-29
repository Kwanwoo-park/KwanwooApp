package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.SavedBoard
import com.kwanwoo.app.data.WeekReview
import com.kwanwoo.app.data.loadSavedBoards
import com.kwanwoo.app.data.loadWeekReview
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.design.FeaturePager
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.feature.journal.JournalRow
import com.kwanwoo.app.feature.studio.FocusBreakdown

@Composable
internal fun SavedBoardsScreen(api: KwanwooApi, onBack: () -> Unit, onOpen: (Long) -> Unit, onRemoved: (Long) -> Unit, onUnauthorized: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<SavedBoard?>(null) }
    FeaturePage("저장한 게시글", onBack) {
        FeaturePager(remember(revision) { FeaturePagerState() }, "저장한 게시글이 없습니다", onUnauthorized, key = { it.id }, load = { page ->
            val result = api.loadSavedBoards(page)
            FeatureItems(result.entries, (page + 1).takeIf { result.hasNext })
        }) { item ->
            Column {
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(item.id) }.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    item.thumbnail?.let {
                        AsyncImage(it.absoluteServerUrl(), "게시글 사진", Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.author, style = MaterialTheme.typography.titleMedium)
                        Text(item.preview, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = { removing = item }) { Text("저장 취소") }
                HorizontalDivider()
            }
        }
    }
    removing?.let { entry ->
        ConfirmAction(
            "저장 목록에서 뺄까요?", confirmLabel = "저장 취소", onDismiss = { removing = null },
            onUnauthorized = onUnauthorized, action = { api.setBookmark(entry.id, saved = false) },
            onSuccess = { onRemoved(entry.id); removing = null; revision++ },
        )
    }
}

@Composable
internal fun WeekReviewScreen(api: KwanwooApi, offset: Int, onOffsetChange: (Int) -> Unit, onBack: () -> Unit, onDiary: (Long) -> Unit, onUnauthorized: () -> Unit, onFocus: () -> Unit) {
    var review by remember(offset) { mutableStateOf<WeekReview?>(null) }
    var error by remember(offset) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(offset, retry) {
        error = null
        try {
            review = api.loadWeekReview(offset)
        } catch (exception: Exception) {
            error = exception.requestError("주간 회고를 불러오지 못했습니다", onUnauthorized)
        }
    }
    FeaturePage("주간 회고", onBack, subtitle = review?.period) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = offset < 52, onClick = { onOffsetChange(offset + 1) }) { Text("지난주") }
            TextButton(enabled = offset > 0, onClick = { onOffsetChange(offset - 1) }) { Text("다음 주") }
            if (offset > 0) TextButton(onClick = { onOffsetChange(0) }) { Text("이번 주") }
        }
        FeatureForm {
            if (MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value) {
                TextButton(onClick = onFocus) { Text("집중 시작") }
            }
            FocusBreakdown(api, offset, onUnauthorized)
            FeatureError(error) { retry++ }
            val current = review
            if (current == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (current != null) {
                Text("완료한 할 일 ${current.completedCount}", style = MaterialTheme.typography.titleMedium)
                if (current.todos.isEmpty()) Text("이 주에 완료한 할 일이 없습니다")
                if ((current.completedCount.toLongOrNull() ?: 0) > current.todos.size) {
                    Text("최근 완료한 ${current.todos.size}개를 표시합니다.")
                }
                current.todos.forEach { todo ->
                    Column {
                        Text(todo.content)
                        Text(listOfNotNull(todo.period, todo.frequency?.let { "${it.label} 반복" }, "완료 ${todo.completedAt}").joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
                Text("작성한 일기 ${current.diaryCount}", style = MaterialTheme.typography.titleMedium)
                if (current.diaries.isEmpty()) Text("이 주에 작성한 일기가 없습니다")
                if ((current.diaryCount.toLongOrNull() ?: 0) > current.diaries.size) {
                    Text("최근 작성한 ${current.diaries.size}개를 표시합니다.")
                }
                current.diaries.forEach { diary -> JournalRow(diary.title, diary.createdAt) { onDiary(diary.id) } }
            }
        }
    }
}
