@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.kwanwoo.app.feature.video

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitViewController
import kotlinx.coroutines.delay
import platform.AVFoundation.*
import platform.AVKit.AVPlayerViewController
import platform.CoreMedia.*
import platform.Foundation.NSURL

@Composable
internal actual fun NativePlayer(
    url: String, at: Int, progress: (Playback) -> Unit, failed: () -> Unit, target: PlaybackTarget?,
    previewDuration: ((Int) -> Unit)?,
) {
    val sync by rememberUpdatedState(target)
    val player = remember(url) { AVPlayer(uRL = NSURL.URLWithString(url)!!) }
    UIKitViewController(factory = { AVPlayerViewController().apply { this.player = player; showsPlaybackControls = target == null } },
        modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f))
    DisposableEffect(player) { onDispose { player.pause(); player.replaceCurrentItemWithPlayerItem(null) } }
    LaunchedEffect(player) {
        if (at > 0) player.seekToTime(CMTimeMake(at.toLong(), 1))
        if (previewDuration == null && sync?.playing != false) player.play()
        while (true) {
            delay(750)
            val item = player.currentItem ?: break
            if (item.error != null) { failed(); break }
            val duration = CMTimeGetSeconds(item.duration)
            if (previewDuration != null && duration.isFinite() && duration > 0) {
                previewDuration((duration + .5).toInt())
                break
            }
            val elapsed = CMTimeGetSeconds(player.currentTime())
            sync?.let { goal ->
                if (duration.isFinite() && duration > 0 && elapsed.isFinite()) {
                    val position = goal.seconds.coerceIn(0, duration.toInt())
                    if (kotlin.math.abs(elapsed - position) > 2.5) player.seekToTime(CMTimeMake(position.toLong(), 1))
                    if (goal.playing && player.rate == 0f && position < duration.toInt()) player.play()
                    if (!goal.playing && player.rate != 0f) player.pause()
                }
            }
            if (duration.isFinite() && duration > 0 && elapsed > 0) {
                progress(Playback(elapsed.toInt(), duration.toInt(), elapsed >= duration - 0.1))
            }
        }
    }
}
