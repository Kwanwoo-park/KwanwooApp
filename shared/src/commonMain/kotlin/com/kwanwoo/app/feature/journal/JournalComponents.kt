package com.kwanwoo.app.feature.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.design.FeatureField

@Composable
internal fun FeatureSearch(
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
