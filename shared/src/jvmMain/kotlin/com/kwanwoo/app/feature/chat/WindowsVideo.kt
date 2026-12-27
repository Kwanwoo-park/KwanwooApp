package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import dev.onvoid.webrtc.media.FourCC
import dev.onvoid.webrtc.media.video.VideoBufferConverter
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo

internal class WindowsVideo {
    private val views = mutableStateMapOf<String?, Sink>()

    fun attach(peer: String?, track: VideoTrack?) {
        views.remove(peer)?.let { it.track.removeSink(it) }
        if (track != null) views[peer] = Sink(track).also { track.addSink(it) }
    }

    @Composable
    fun Render(peer: String?, modifier: Modifier) {
        val frame = views[peer]?.frame
        if (frame == null) Box(modifier)
        else Image(frame.first, null, modifier.rotate(frame.second.toFloat()))
    }

    // The WebRTC buffer is borrowed only for the duration of the callback.
    private class Sink(val track: VideoTrack) : VideoTrackSink {
        var frame by mutableStateOf<Pair<ImageBitmap, Int>?>(null)
        private var last = 0L
        override fun onVideoFrame(input: VideoFrame) {
            val now = System.nanoTime()
            if (now - last < 50_000_000L) return
            last = now
            val width = input.buffer.width
            val height = input.buffer.height
            if (width !in 1..4096 || height !in 1..4096) return
            val pixels = ByteArray(width * height * 4)
            VideoBufferConverter.convertFromI420(input.buffer, pixels, FourCC.ARGB)
            val bitmap = Bitmap()
            bitmap.installPixels(ImageInfo.makeN32Premul(width, height), pixels, width * 4)
            frame = bitmap.asComposeImageBitmap() to input.rotation
        }
    }
}
