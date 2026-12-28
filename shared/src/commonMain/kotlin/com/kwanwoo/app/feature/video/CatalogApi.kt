package com.kwanwoo.app.feature.video

import com.kwanwoo.app.core.network.*
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable internal class VideoLink(val url: String, val provider: String, val defaultTitle: String, val thumbnail: String? = null)
@Serializable internal class Movie(
    val id: Int, val title: String? = null, val link: VideoLink? = null, val thumbnail: String? = null,
    val viewCount: Long = 0, val durationSeconds: Int? = null, val category: String? = null,
) {
    val label get() = title?.takeIf(String::isNotBlank) ?: link?.defaultTitle ?: "재생할 수 없는 영상"
}

@Serializable internal class Catalog(
    val items: List<Movie>, val page: Int, val pages: Int, val selected: Movie? = null,
    val savedIds: List<Int> = emptyList(), val csrf: String,
)

internal fun VideoLink.playback(seconds: Int): String? {
    val source = safeHttpLink(url) ?: return null
    if (source.any { it.isISOControl() || it == '\\' }) return null
    val parsed = Url(source)
    if (parsed.protocol != URLProtocol.HTTPS || parsed.port != 443) return null
    val at = seconds.coerceIn(0, 3599999)
    return when (provider) {
        "YouTube" -> source.takeIf { Regex("""https://www\.youtube\.com/watch\?v=[a-zA-Z0-9_-]{11}""").matches(it) }
            ?.plus(if (at > 0) "&t=${at}s" else "")
        "Vimeo" -> source.takeIf { Regex("""https://vimeo\.com/[1-9][0-9]{0,11}(/[A-Za-z0-9]{6,64})?""").matches(it) }
            ?.plus(if (at > 0) "#t=${at}s" else "")
        "동영상 파일" -> source.takeIf { parsed.encodedPath.substringAfterLast('.').lowercase() in setOf("mp4", "m4v", "webm") }
        else -> null
    }
}

internal suspend fun KwanwooApi.catalog(page: Int, saved: Boolean, id: Int?, admin: Boolean): Pair<Catalog, ActionToken> {
    val path = if (admin) "/admin/recommendation" else "/recommendation"
    val response = authorizedRequest(path) {
        parameter("native", 1)
        parameter("page", page)
        if (saved) parameter("saved", true)
        if (id != null) parameter("id", id)
    }
    val catalog = response.body<Catalog>()
    return catalog to response.actionToken(if (admin) "ADMIN-VIDEO-CSRF" else "VIDEO-VIEW-CSRF", catalog.csrf)
}

internal suspend fun KwanwooApi.videoAction(id: Int, token: ActionToken, saved: Boolean? = null) {
    require(id > 0)
    val action = if (saved == null) "view" else "save"
    authorizedRequest("/recommendation/$id/$action", HttpMethod.Post) {
        token.applyTo(this)
        if (saved != null) parameter("saved", saved)
    }
}

// A dedicated route keeps preview requests from publishing on an older server.
internal suspend fun KwanwooApi.previewMovie(token: ActionToken, data: JsonObject): Movie =
    authorizedRequest("/admin/recommendation/preview", HttpMethod.Post) {
        token.applyTo(this)
        parameter("native", 1)
        setBody(data.toString())
    }.body()

internal suspend fun KwanwooApi.editMovie(token: ActionToken, data: JsonObject?, remove: Int? = null) {
    val path = if (remove == null) "/admin/recommendation" else "/admin/recommendation/remove"
    authorizedRequest(path, HttpMethod.Post) {
        token.applyTo(this)
        parameter("native", 1)
        if (remove != null) parameter("id", remove) else setBody(requireNotNull(data).toString())
    }
}
