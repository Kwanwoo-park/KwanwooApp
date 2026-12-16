package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.kwanwoo.app.design.FeaturePage
import kotlinx.coroutines.launch

internal data class ChatPhotoSelection(val urls: List<String>, val index: Int)

@Composable
internal fun ChatPhotoGallery(selection: ChatPhotoSelection, onDismiss: () -> Unit) {
    if (selection.urls.isEmpty()) return
    val pager = rememberPagerState(initialPage = selection.index.coerceIn(selection.urls.indices)) { selection.urls.size }
    val scope = rememberCoroutineScope()

    fun moveBy(offset: Int) {
        val nextPage = pager.currentPage + offset
        if (nextPage in selection.urls.indices) scope.launch { pager.animateScrollToPage(nextPage) }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        val keyboardControls = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionLeft -> moveBy(-1)
                Key.DirectionRight -> moveBy(1)
                Key.Escape -> onDismiss()
                else -> return@onPreviewKeyEvent false
            }
            true
        }
        Surface(
            Modifier.fillMaxSize().then(keyboardControls).focusRequester(focus).focusable(),
            color = MaterialTheme.colorScheme.background,
        ) {
            FeaturePage("채팅 사진", onDismiss, subtitle = "${pager.currentPage + 1} / ${selection.urls.size}") {
                HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
                    AsyncImage(selection.urls[page], "채팅 사진 ${page + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                if (selection.urls.size > 1) Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(enabled = pager.currentPage > 0, onClick = { moveBy(-1) }) { Text("이전 사진") }
                    TextButton(enabled = pager.currentPage < selection.urls.lastIndex, onClick = { moveBy(1) }) { Text("다음 사진") }
                }
            }
        }
    }
}
