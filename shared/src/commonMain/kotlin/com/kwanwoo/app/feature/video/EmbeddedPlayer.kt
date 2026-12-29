package com.kwanwoo.app.feature.video

import androidx.compose.runtime.*
import com.kwanwoo.app.data.SERVER_BASE_URL
import kotlinx.coroutines.delay

internal fun VideoLink.playerPage(at: Int): String? {
    if (playback(0) == null) return null
    val source = when (provider) {
        "YouTube" -> "yt=" + url.substringAfter("?v=")
        "Vimeo" -> "vimeo=" + url.substringAfter("https://vimeo.com/")
        else -> return null
    }
    // The fragment keeps unlisted video identifiers out of server access logs.
    return "$SERVER_BASE_URL/video-player.html#$source&at=${at.coerceIn(0, 3_599_999)}"
}

@Composable
internal fun EmbeddedPlayer(
    link: VideoLink, at: Int, progress: (Playback) -> Unit, failed: () -> Unit,
    target: PlaybackTarget? = null, previewDuration: ((Int) -> Unit)? = null,
) {
    // Cinema changes its position every poll. Keep the same frame while applying the new target.
    val page = remember(link.url) { link.playerPage(at) }
    if (page == null) {
        LaunchedEffect(Unit) { failed() }
        return
    }
    val sync by rememberUpdatedState(target)
    val report by rememberUpdatedState(progress)
    val duration by rememberUpdatedState(previewDuration)
    val fallback by rememberUpdatedState(failed)
    key(page) {
        var ready by remember { mutableStateOf(false) }
        var detected by remember { mutableStateOf(false) }
        LaunchedEffect(page) {
            delay(18_000)
            if (!ready) fallback()
        }
        VideoFrame(page, {
            val goal = sync
            "window.readPlayback ? window.readPlayback(${goal?.seconds ?: -1},${goal?.playing == true},${goal?.host == true}) : 'waiting'"
        }) { sample ->
            if (sample == "error") { fallback(); return@VideoFrame }
            val fields = sample.split(',')
            if (fields.size != 3) return@VideoFrame
            val time = fields[0].toIntOrNull()?.takeIf { it in 0..3_599_999 } ?: return@VideoFrame
            val total = fields[1].toIntOrNull()?.takeIf { it in 0..3_599_999 } ?: return@VideoFrame
            ready = true
            if (!detected && total > 0) {
                detected = true
                duration?.invoke(total)
            }
            if (fields[2] == "ready" && sync == null) return@VideoFrame
            val playing = fields[2] == "started"
            report(Playback(time, total, fields[2] == "ended", playing))
        }
    }
}

@Composable
internal expect fun VideoFrame(page: String, script: () -> String, sample: (String) -> Unit)
