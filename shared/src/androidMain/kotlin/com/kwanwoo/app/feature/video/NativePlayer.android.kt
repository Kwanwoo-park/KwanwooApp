package com.kwanwoo.app.feature.video

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

@Composable
internal actual fun NativePlayer(
    url: String, at: Int, progress: (Playback) -> Unit, failed: () -> Unit, target: PlaybackTarget?,
    previewDuration: ((Int) -> Unit)?,
) {
    val sync by rememberUpdatedState(target)
    var view by remember { mutableStateOf<VideoView?>(null) }
    AndroidView(factory = { context ->
        VideoView(context).apply {
            view = this
            if (target == null) setMediaController(MediaController(context).also { it.setAnchorView(this) })
            setOnPreparedListener {
                if (at > 0) seekTo((at.toLong() * 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                if (previewDuration != null) previewDuration((it.duration / 1000.0 + .5).toInt())
                else if (sync?.playing != false) start()
            }
            setOnErrorListener { _, _, _ -> failed(); true }
            setOnCompletionListener { progress(Playback(duration / 1000, duration / 1000, true)) }
            setVideoURI(Uri.parse(url))
        }
    }, modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f), onRelease = { it.stopPlayback(); view = null })
    LaunchedEffect(view) {
        val player = view ?: return@LaunchedEffect
        while (true) {
            delay(750)
            sync?.let { goal ->
                if (player.duration > 0) {
                    val position = (goal.seconds.toLong() * 1000).coerceIn(0, player.duration.toLong()).toInt()
                    if (kotlin.math.abs(player.currentPosition - position) > 2500) player.seekTo(position)
                    if (goal.playing && !player.isPlaying && position < player.duration) player.start()
                    if (!goal.playing && player.isPlaying) player.pause()
                }
            }
            if (player.isPlaying && player.duration > 0) progress(Playback(player.currentPosition / 1000, player.duration / 1000, false))
        }
    }
}
