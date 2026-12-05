package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

internal data class ChatPhotoSelection(val urls: List<String>, val index: Int)

@Composable
internal fun ChatPhotoGallery(selection: ChatPhotoSelection, onDismiss: () -> Unit) {
    if (selection.urls.isEmpty()) return
    val pager = rememberPagerState(initialPage = selection.index.coerceIn(selection.urls.indices)) { selection.urls.size }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            FeaturePage("채팅 사진", onDismiss, subtitle = "${pager.currentPage + 1} / ${selection.urls.size}") {
                HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
                    AsyncImage(selection.urls[page], "채팅 사진 ${page + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                if (selection.urls.size > 1) Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(enabled = pager.currentPage > 0, onClick = {
                        scope.launch { pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0)) }
                    }) { Text("이전 사진") }
                    TextButton(enabled = pager.currentPage < selection.urls.lastIndex, onClick = {
                        scope.launch { pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(selection.urls.lastIndex)) }
                    }) { Text("다음 사진") }
                }
            }
        }
    }
}
