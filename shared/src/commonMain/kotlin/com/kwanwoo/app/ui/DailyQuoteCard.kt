package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.DailyQuote
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.loadDailyQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Clock

@Composable
internal fun rememberDailyQuote(api: KwanwooApi, active: Boolean, feedRevision: Int): DailyQuote? {
    var quote by remember(api) { mutableStateOf<DailyQuote?>(null) }
    LaunchedEffect(api, active, feedRevision) {
        if (feedRevision == 0) quote = null
        if (!active) return@LaunchedEffect
        while (true) {
            val remaining = (quote?.nextChangeAt ?: 0L) - Clock.System.now().toEpochMilliseconds()
            if (remaining > 0) delay(remaining)
            quote = null
            val today = try {
                api.loadDailyQuote()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The optional quote must never interrupt the feed.
                return@LaunchedEffect
            } ?: return@LaunchedEffect
            quote = today
            // Don't poll continuously when the device clock is ahead of the server.
            if (today.nextChangeAt <= Clock.System.now().toEpochMilliseconds()) delay(300_000L)
        }
    }
    return quote
}

@Composable
internal fun DailyQuoteCard(quote: DailyQuote, openSource: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        color = colors.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("오늘의 명언", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colors.primary)
                Text(quote.date, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Text(quote.text, style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(quote.author, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text(
                    "${quote.source} ↗",
                    modifier = Modifier.clickable(role = Role.Button, onClickLabel = "명언 출처 열기") {
                        if (quote.url.startsWith("https://")) openSource(quote.url)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                )
                if (quote.paraphrased) {
                    Text("의역", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                } else {
                    Text(
                        "aphorisms · CC BY 4.0",
                        modifier = Modifier.clickable(role = Role.Button, onClickLabel = "라이선스 열기") {
                            openSource("https://creativecommons.org/licenses/by/4.0/")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                    )
                }
            }
        }
    }
}
