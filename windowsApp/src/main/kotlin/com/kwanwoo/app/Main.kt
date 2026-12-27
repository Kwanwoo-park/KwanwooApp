package com.kwanwoo.app

import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.kwanwoo.app.data.forwardWindowsOAuthCallback
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import javax.imageio.ImageIO

fun main(args: Array<String>) {
    if (args.isNotEmpty()) {
        forwardWindowsOAuthCallback(args)
        return
    }

    val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    application {
        val app = remember { WindowsApp() }
        val icon = remember {
            val image = ImageIO.read(WindowsApp::class.java.getResource("/app-icon-1024.png"))
            BitmapPainter(image.toComposeImageBitmap())
        }
        Window(
            onCloseRequest = ::exitApplication,
            onKeyEvent = app::onKey,
            title = "Kwanwoo APP",
            icon = icon,
            state = rememberWindowState(
                position = WindowPosition(Alignment.Center),
                width = minOf(1080, bounds.width).dp,
                height = minOf(820, bounds.height).dp,
            ),
        ) {
            window.minimumSize = Dimension(400, 480)
            app.Content(window)
        }
    }
}
