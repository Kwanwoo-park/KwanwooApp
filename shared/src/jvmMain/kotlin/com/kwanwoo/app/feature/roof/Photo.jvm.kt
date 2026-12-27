package com.kwanwoo.app.feature.roof

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun ImageBitmap.jpeg(): ByteArray = Image.makeFromBitmap(asSkiaBitmap()).use { image ->
    checkNotNull(image.encodeToData(EncodedImageFormat.JPEG, 90)).use { it.bytes }
}
