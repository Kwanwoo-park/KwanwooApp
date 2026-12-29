package com.kwanwoo.app.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun <T> HistoryCards(
    items: List<T>,
    emptyMessage: String,
    page: Int,
    hasNext: Boolean,
    onPage: (Int) -> Unit,
    onOpen: ((T) -> Unit)? = null,
    showSinglePageControls: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    if (items.isEmpty()) Text(emptyMessage)
    for (item in items) {
        val body: @Composable ColumnScope.() -> Unit = {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content(item)
            }
        }
        if (onOpen == null) {
            OutlinedCard(modifier = Modifier.fillMaxWidth(), content = body)
        } else {
            OutlinedCard(onClick = { onOpen(item) }, modifier = Modifier.fillMaxWidth(), content = body)
        }
    }
    if (showSinglePageControls || page > 0 || hasNext) {
        PagingButtons(
            hasPrevious = page > 0,
            hasNext = hasNext,
            onPrevious = { onPage(page - 1) },
            onNext = { onPage(page + 1) },
        )
    }
}

@Composable
internal fun PagingButtons(
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    arrangement: Arrangement.Horizontal = Arrangement.SpaceBetween,
    label: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = arrangement, verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = hasPrevious, onClick = onPrevious) { Text("이전") }
        label?.invoke()
        TextButton(enabled = hasNext, onClick = onNext) { Text("다음") }
    }
}
