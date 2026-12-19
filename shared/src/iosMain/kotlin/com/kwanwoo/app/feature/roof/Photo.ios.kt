package com.kwanwoo.app.feature.roof

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun ImageBitmap.jpeg(): ByteArray {
    val image = Image.makeFromBitmap(asSkiaBitmap())
    try {
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.JPEG, 92))
        try { return data.bytes } finally { data.close() }
    } finally { image.close() }
}
