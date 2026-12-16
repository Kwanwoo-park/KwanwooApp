package com.kwanwoo.app.feature.board

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.decodeHtml
import com.kwanwoo.app.core.network.htmlOptions
import com.kwanwoo.app.core.network.loadMemberPage
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.core.network.secureRedirect
import com.kwanwoo.app.core.network.textFrom
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable

@Serializable
internal enum class BoardSearchGroup(val label: String) {
    CONTENT("게시글 본문"), AUTHOR("게시글 작성자"), COMMENT("댓글"), REPLY("답글"),
}

@Serializable
internal data class BoardMatch(val boardId: Long, val author: String, val text: String)

@Serializable
internal data class BoardMatchCard(val group: BoardSearchGroup, val hits: List<BoardMatch>, val hasNext: Boolean)

// Older servers expose grouped comment and reply matches only on the web search page.
internal suspend fun KwanwooApi.loadBoardMatches(
    query: String, savedOnly: Boolean, group: BoardSearchGroup?, page: Int,
): List<BoardMatchCard>? {
    val parameters = buildMap {
        put("query", query)
        put("savedOnly", savedOnly.toString())
        if (group != null) {
            put("group", group.name)
            put("page", page.toString())
        }
    }
    mobileRead<List<BoardMatchCard>>(MobileFeature.BOARD_MATCHES, "/api/mobile/board/matches", parameters)?.let { return it }
    val response = try {
        loadMemberPage("/board/search") {
            parameters.forEach { (name, value) -> parameter(name, value) }
        }
    } catch (exception: ApiException) {
        if (exception.statusCode == 404) return null
        throw exception
    }
    if (response.secureRedirect()?.encodedPath == "/member/login") throw ApiException("로그인이 필요합니다", 401)
    return parseBoardMatches(response.bodyAsText())
}

private val matchSection = Regex("""<section\b[^>]*\bid="board-search-results"[^>]*>(.*?)</section>""", htmlOptions)
private val matchCard = Regex("""<article\b[^>]*\bclass="board-match-card"[^>]*>(.*?)</article>""", htmlOptions)
private val matchHeading = Regex("""<h2\b[^>]*>(.*?)</h2>""", htmlOptions)
private val nextMatches = Regex("""<a\b[^>]*\brel="next"[^>]*>""", htmlOptions)
private val matchHit = Regex(
    """<li>\s*<a\b[^>]*\bhref="/board/view\?id=(\d+)"[^>]*>\s*<strong>(.*?)</strong>\s*<span>(.*?)</span>\s*</a>\s*</li>""", htmlOptions,
)

internal fun parseBoardMatches(html: String): List<BoardMatchCard>? {
    val section = matchSection.find(html)?.groupValues?.get(1) ?: throw ApiException("게시글 검색 결과를 읽지 못했습니다")
    if (section.isBlank() && html.contains("id=\"board-search-more\"")) return null
    return matchCard.findAll(section).map { article ->
        val card = article.groupValues[1]
        val heading = matchHeading.textFrom(card)
        val group = if (heading == "저장한 글") BoardSearchGroup.CONTENT else
            BoardSearchGroup.entries.firstOrNull { it.label == heading } ?: throw ApiException("검색 결과 분류를 읽지 못했습니다")
        val hits = matchHit.findAll(card).map { row ->
            val (id, author, text) = row.destructured
            BoardMatch(id.toLong(), author.decodeHtml(), text.decodeHtml())
        }.toList()
        if (hits.isEmpty()) throw ApiException("게시글 검색 결과를 읽지 못했습니다")
        BoardMatchCard(group, hits, nextMatches.containsMatchIn(card))
    }.toList()
}
