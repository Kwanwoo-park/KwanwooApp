package com.kwanwoo.app.feature.roof

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream

internal actual fun ImageBitmap.jpeg(): ByteArray = ByteArrayOutputStream().use { bytes ->
    check(asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 92, bytes))
    bytes.toByteArray()
}
