package com.kwanwoo.app.feature.video

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import kotlinx.coroutines.delay

@Composable
internal actual fun VideoFrame(page: String, script: () -> String, sample: (String) -> Unit) {
    val report by rememberUpdatedState(sample)
    val panel = remember { runCatching { JFXPanel() }.getOrNull() }
    if (panel == null) {
        LaunchedEffect(Unit) { report("error") }
        return
    }
    var web by remember { mutableStateOf<WebView?>(null) }
    val command by rememberUpdatedState(script)
    var result by remember { mutableStateOf("") }
    DisposableEffect(panel) {
        Platform.setImplicitExit(false)
        Platform.runLater {
            runCatching {
                val view = WebView()
                web = view
                panel.scene = Scene(view)
                view.engine.setCreatePopupHandler { null }
                view.engine.load(page)
            }.onFailure { result = "error" }
        }
        onDispose {
            Platform.runLater {
                web?.engine?.load(null)
                web = null
                panel.scene = null
            }
        }
    }
    SwingPanel(factory = { panel }, modifier = Modifier.fillMaxWidth().aspectRatio(16 / 9f))
    LaunchedEffect(panel) {
        while (true) {
            delay(750)
            val js = command()
            Platform.runLater {
                val engine = web?.engine ?: return@runLater
                when (engine.loadWorker.state) {
                    Worker.State.FAILED -> result = "error"
                    Worker.State.SUCCEEDED -> result = if (engine.location != page) "error"
                        else runCatching { engine.executeScript(js).toString() }.getOrDefault("error")
                    else -> Unit
                }
            }
            report(result)
        }
    }
}
