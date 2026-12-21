package com.kwanwoo.app.feature.admin

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.decodeHtml
import com.kwanwoo.app.core.network.htmlOptions
import com.kwanwoo.app.core.network.loadMemberPage
import com.kwanwoo.app.core.network.textFrom
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.decodeURLQueryComponent
import kotlinx.serialization.json.*

internal suspend fun KwanwooApi.adminBoards(page: Int): AdminPage {
    // The legacy page logs out non-admins. Check the current session before opening it.
    if (me().role != "ADMIN") throw ApiException("관리자만 열 수 있습니다.", 403)
    val response = loadMemberPage(Section.ALL_POSTS.path) {
        parameter("page", page)
        parameter("size", 20)
    }
    return parseAdminBoards(response.bodyAsText(), page)
}

private val boardTable = Regex("""<tbody\b[^>]*\bid="tbody"[^>]*>(.*?)</tbody>""", htmlOptions)
private val tableRow = Regex("""<tr\b[^>]*>(.*?)</tr>""", htmlOptions)
private val postLink = Regex("""href="(?:\./|/board/)?view\?id=(\d+)"""", htmlOptions)
private val authorLink = Regex("""href="/member/search/detail\?email=([^"]+)"[^>]*>\s*<span\b[^>]*>([^<]*)</span>""", htmlOptions)
private val dateField = Regex("""<span\b[^>]*>(\d{4}-\d\d-\d\d)</span>""", htmlOptions)
private val pageLink = Regex("""href="/board/all\?page=(\d+)(?:&(?:amp;)?size=\d+)?"""", htmlOptions)

// Only expose the same metadata as /board/all. Access to the actual post is checked on /api/board/detail.
internal fun parseAdminBoards(html: String, page: Int): AdminPage {
    fun malformed(): Nothing = throw ApiException("전체 게시글 목록을 확인할 수 없습니다.")
    val table = boardTable.find(html)?.groupValues?.get(1) ?: malformed()
    val rows = buildJsonArray {
        for (match in tableRow.findAll(table)) {
            val row = match.groupValues[1]
            val id = postLink.textFrom(row).toLongOrNull()?.takeIf { it > 0 } ?: malformed()
            val author = authorLink.find(row)?.groupValues ?: malformed()
            addJsonObject {
                put("id", id)
                put("memberName", author[2].decodeHtml())
                put("email", author[1].decodeHtml().decodeURLQueryComponent())
                put("registerTime", dateField.textFrom(row))
            }
        }
    }
    val hasNext = pageLink.findAll(html).any { it.groupValues[1].toIntOrNull() == page + 1 }
    return AdminPage(buildJsonObject {
        put("list", rows)
        put("hasNext", hasNext)
    }, null)
}
