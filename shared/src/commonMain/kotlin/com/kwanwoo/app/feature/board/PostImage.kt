package com.kwanwoo.app.feature.board

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import kotlinx.coroutines.CancellationException

private val imageId = Regex("[1-9][0-9]*")

// Only the server's exact photo route may receive a member's access token.
internal fun paidPhotoPath(boardId: Long, url: String): String? {
    if (boardId <= 0) return null
    val path = url.removePrefix(KwanwooApi.BASE_URL)
    val prefix = "/api/boardImg/paid/$boardId/"
    if (!path.startsWith(prefix)) return null
    val id = path.removePrefix(prefix)
    return path.takeIf { imageId.matches(id) && id.toLongOrNull() != null }
}

@Composable
internal fun PostImage(
    api: KwanwooApi, boardId: Long, paid: Boolean, imageUrl: String, description: String,
    modifier: Modifier, contentScale: ContentScale = ContentScale.Crop,
) {
    if (!paid) {
        AsyncImage(model = imageUrl, contentDescription = description, modifier = modifier, contentScale = contentScale)
        return
    }
    val path = paidPhotoPath(boardId, imageUrl)
    val context = LocalPlatformContext.current
    key(api, path, context) {
        var image by remember { mutableStateOf<ImageRequest?>(null) }
        var failed by remember { mutableStateOf(false) }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(retry) {
            if (path == null) return@LaunchedEffect
            failed = false
            try {
                val bytes = api.authorizedGet(path).body<ByteArray>()
                image = ImageRequest.Builder(context).data(bytes)
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        if (image != null && !failed) {
            AsyncImage(image, description, modifier = modifier, contentScale = contentScale, onError = { failed = true })
        } else Box(modifier, contentAlignment = Alignment.Center) {
            when {
                path == null -> Text("사진을 열 수 없어요")
                failed -> TextButton(onClick = { image = null; retry++ }) { Text("사진 다시 불러오기") }
                else -> CircularProgressIndicator()
            }
        }
    }
}
