package com.kwanwoo.app.feature.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import org.webrtc.EglBase
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource

@Composable
internal fun ProjectionButton(onRequest: () -> Unit, onResult: (Intent?) -> Unit, onError: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onResult(if (it.resultCode == Activity.RESULT_OK) it.data else null)
    }
    TextButton(onClick = {
        try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            onRequest()
            launcher.launch(manager.createScreenCaptureIntent())
        } catch (_: RuntimeException) {
            onResult(null)
            onError()
        }
    }) { Text("화면 공유", color = Color(0xFFB9E6DA)) }
}

// Use the existing negotiated video track, including for peers joining a group call mid-share.
internal class CallProjection(
    private val context: Context, private val main: Handler, private val source: VideoSource,
    private val graphics: EglBase.Context, private val revoked: (CallProjection) -> Unit,
) {
    private var helper: SurfaceTextureHelper? = null
    private var screen: ScreenCapturerAndroid? = null

    fun start(consent: Intent) {
        val texture = checkNotNull(SurfaceTextureHelper.create("CallScreen", graphics))
        helper = texture
        val capturer = ScreenCapturerAndroid(consent, object : MediaProjection.Callback() {
            override fun onStop() { main.post { revoked(this@CallProjection) } }
            override fun onCapturedContentResize(width: Int, height: Int) {
                main.post {
                    val (w, h) = size(width, height)
                    runCatching { screen?.changeCaptureFormat(w, h, 15) }.onFailure { revoked(this@CallProjection) }
                }
            }
        })
        screen = capturer
        source.setIsScreencast(true)
        capturer.initialize(texture, context, source.capturerObserver)
        val metrics = context.resources.displayMetrics
        val (width, height) = size(metrics.widthPixels, metrics.heightPixels)
        capturer.startCapture(width, height, 15)
    }

    private fun size(width: Int, height: Int): Pair<Int, Int> {
        val scale = minOf(1f, 1280f / maxOf(width, height, 1))
        fun scaled(n: Int) = (n * scale).toInt().coerceAtLeast(2) / 2 * 2
        return scaled(width) to scaled(height)
    }

    fun close() {
        val capturer = screen
        screen = null
        runCatching { capturer?.stopCapture() }
        capturer?.dispose()
        helper?.dispose()
        helper = null
        source.setIsScreencast(false)
    }
}
