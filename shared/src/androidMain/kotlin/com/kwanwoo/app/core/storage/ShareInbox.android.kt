package com.kwanwoo.app.core.storage

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.androidHost
import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import kotlinx.serialization.json.Json

@Suppress("DEPRECATION")
suspend fun receiveAndroidShare(context: Context, intent: Intent) = withContext(Dispatchers.IO) {
    val inbox = androidHost(context).inbox ?: return@withContext
    val id = "${System.currentTimeMillis()}_${Uuid.random()}"
    val staging = Path(inbox, ".$id")
    SystemFileSystem.createDirectories(staging)
    try {
        val clip = intent.clipData
        val image = intent.type?.startsWith("image/") == true
        val uris = if (image) buildList {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                addAll(intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty())
            } else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::add)
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
        }.distinct() else emptyList()
        val selection = collectPhotos(uris, MAX_ATTACHMENTS) { uri ->
            if (uri.scheme != "content" || uri.authority.orEmpty().startsWith(context.packageName)) {
                throw ApiException("공유한 사진을 열 수 없습니다.")
            }
            importImage(context, uri, staging)
        }
        val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)
            ?.toString().orEmpty()
        val error = selection.error ?: if (image && selection.photos.isEmpty()) "공유한 사진을 읽지 못했습니다." else null
        val payload = SharePayload(text, selection.photos.map { it.filename }, error)
        SystemFileSystem.sink(Path(staging, "manifest.json")).buffered().use { it.writeString(Json.encodeToString(payload)) }
        SystemFileSystem.atomicMove(staging, Path(inbox, id))
        checkSharedItems()
    } finally {
        if (SystemFileSystem.exists(staging)) {
            SystemFileSystem.list(staging).forEach { SystemFileSystem.delete(it, mustExist = false) }
            SystemFileSystem.delete(staging, mustExist = false)
        }
    }
}

private fun importImage(context: Context, uri: Uri, directory: Path): PhotoAttachment {
    val resolver = context.contentResolver
    fun open() = resolver.openInputStream(uri) ?: throw ApiException("사진을 읽을 수 없습니다.")
    val type = resolver.getType(uri)
    if (type !in setOf("image/heic", "image/heif", "image/webp", "image/avif", "image/bmp")) {
        return open().asSource().buffered().use { cachePhoto(it, directory) }
    }
    val original = File.createTempFile("source-", null, File(directory.toString()))
    val jpeg = File.createTempFile("converted-", null, original.parentFile)
    try {
        open().use { input ->
            original.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var size = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    if (size > MAX_ATTACHMENT_BYTES) throw ApiException("사진은 한 장에 20MB까지 첨부할 수 있습니다.")
                    output.write(buffer, 0, count)
                }
            }
        }
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(original)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sampleSize(maxOf(info.size.width, info.size.height)))
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(original.path, options)
            options.inSampleSize = sampleSize(maxOf(options.outWidth, options.outHeight))
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(original.path, options) ?: throw ApiException("이 사진 형식을 읽을 수 없습니다.")
        }
        try {
            jpeg.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) throw ApiException("사진을 변환하지 못했습니다.") }
        } finally {
            bitmap.recycle()
        }
        return jpeg.inputStream().asSource().buffered().use { cachePhoto(it, directory) }
    } finally {
        original.delete()
        jpeg.delete()
    }
}

private fun sampleSize(longest: Int): Int {
    var sample = 1
    while (longest / sample > 4096) sample *= 2
    return sample
}
