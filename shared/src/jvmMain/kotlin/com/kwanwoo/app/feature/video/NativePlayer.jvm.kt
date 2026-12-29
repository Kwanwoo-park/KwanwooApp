package com.kwanwoo.app.feature.video

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import com.kwanwoo.app.core.network.safeHttpLink
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.layout.StackPane
import javafx.scene.media.Media
import javafx.scene.media.MediaPlayer
import javafx.scene.media.MediaView
import javafx.util.Duration
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
internal actual fun NativePlayer(
    url: String, at: Int, progress: (Playback) -> Unit, failed: () -> Unit, target: PlaybackTarget?,
    previewDuration: ((Int) -> Unit)?,
) = key(url) {
    val panel = remember { runCatching { JFXPanel() }.getOrNull() }
    if (panel == null || safeHttpLink(url) == null) {
        LaunchedEffect(Unit) { failed() }
        return@key
    }
    val sync by rememberUpdatedState(target)
    val report by rememberUpdatedState(progress)
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var error by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf(Playback(0, 0, false, false)) }
    if (error) LaunchedEffect(Unit) { failed() }

    DisposableEffect(panel) {
        Platform.setImplicitExit(false)
        Platform.runLater {
            runCatching {
                val media = Media(url)
                media.setOnError { error = true }
                val engine = MediaPlayer(media)
                player = engine
                engine.setOnError { error = true }
                val view = MediaView(engine)
                val root = StackPane(view)
                view.fitWidthProperty().bind(root.widthProperty())
                view.fitHeightProperty().bind(root.heightProperty())
                panel.scene = Scene(root, javafx.scene.paint.Color.BLACK)
                engine.setOnReady {
                    engine.seek(Duration.seconds(at.coerceAtLeast(0).toDouble()))
                    if (previewDuration == null && sync?.playing != false) engine.play()
                }
                engine.setOnEndOfMedia {
                    val duration = engine.totalDuration.toSeconds().toInt()
                    position = Playback(duration, duration, true)
                    playing = false
                }
            }.onFailure { error = true }
        }
        onDispose {
            Platform.runLater {
                player?.dispose()
                panel.scene = null
            }
        }
    }

    LaunchedEffect(position) { if (position.duration > 0) report(position) }
    LaunchedEffect(position.duration) { if (position.duration > 0) previewDuration?.invoke(position.duration) }
    LaunchedEffect(player) {
        val engine = player ?: return@LaunchedEffect
        while (true) {
            delay(750)
            Platform.runLater {
                val duration = engine.totalDuration?.toSeconds()?.toInt() ?: return@runLater
                if (duration <= 0 || engine.status == MediaPlayer.Status.DISPOSED) return@runLater
                val time = engine.currentTime.toSeconds()
                sync?.let { goal ->
                    val seconds = goal.seconds.coerceIn(0, duration)
                    if (abs(time - seconds) > (if (goal.host) .75 else 2.5)) engine.seek(Duration.seconds(seconds.toDouble()))
                    if (goal.playing && seconds < duration) engine.play() else engine.pause()
                }
                playing = engine.status == MediaPlayer.Status.PLAYING
                if (playing || !position.finished || time < duration - 1) position = Playback(time.toInt(), duration, false, playing)
            }
        }
    }
    SwingPanel(factory = { panel }, modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f))
    if (target == null || target.host) Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = {
            Platform.runLater {
                player?.let { engine ->
                    if (playing) engine.pause() else {
                        if (position.finished) engine.seek(Duration.ZERO)
                        engine.play()
                    }
                }
            }
        }) { Text(if (playing) "일시 정지" else "재생") }
        Slider(
            value = position.elapsed.toFloat(),
            valueRange = 0f..position.duration.coerceAtLeast(1).toFloat(),
            onValueChange = { value ->
                position = position.copy(elapsed = value.toInt(), finished = false)
                Platform.runLater { player?.seek(Duration.seconds(value.toDouble())) }
            },
            modifier = Modifier.weight(1f),
        )
    }
}
