package com.kwanwoo.app.design

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
internal fun Tile(title: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun Input(name: String, value: String, multiline: Boolean = false, enabled: Boolean = true, set: (String) -> Unit) {
    FeatureField(
        value = value,
        onChange = set,
        label = name,
        limit = Int.MAX_VALUE,
        enabled = enabled,
        multiline = multiline,
        maxLines = if (multiline) 12 else 1,
    )
}

@Composable
internal fun Action(text: String, enabled: Boolean = true, run: () -> Unit) {
    OutlinedButton(onClick = run, enabled = enabled) { Text(text) }
}

@Composable
internal fun ConfirmButton(label: String, question: String, enabled: Boolean, onConfirm: () -> Unit) {
    var visible by remember(question) { mutableStateOf(false) }
    Action(label, enabled) { visible = true }
    if (visible) AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(question) },
        confirmButton = { TextButton({ visible = false; onConfirm() }, enabled = enabled) { Text(label) } },
        dismissButton = { TextButton({ visible = false }) { Text("취소") } },
    )
}
