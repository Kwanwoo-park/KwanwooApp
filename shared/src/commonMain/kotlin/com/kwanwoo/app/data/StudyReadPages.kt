package com.kwanwoo.app.data

import io.ktor.client.request.accept
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType

internal data class SavedBoard(val id: Long, val author: String, val preview: String, val thumbnail: String?)
internal data class SavedBoardPage(val entries: List<SavedBoard>, val hasNext: Boolean)
internal data class WeekTodo(val content: String, val completedAt: String)
internal data class WeekDiary(val id: Long, val title: String, val createdAt: String)
internal data class WeekReview(
    val period: String,
    val completedCount: String,
    val diaryCount: String,
    val todos: List<WeekTodo>,
    val diaries: List<WeekDiary>,
)

// These two server views expose same-account data through HTML. Keep the template parsing at the API boundary.
internal suspend fun KwanwooApi.loadSavedBoards(page: Int): SavedBoardPage =
    parseSavedBoards(loadAccountPage("/board/bookmarks", "page", page), page)

internal suspend fun KwanwooApi.loadWeekReview(weeksAgo: Int): WeekReview =
    parseWeekReview(loadAccountPage("/todo/week", "weeksAgo", weeksAgo))

private suspend fun KwanwooApi.loadAccountPage(path: String, key: String, value: Int): String {
    suspend fun request() = authorizedRequest(path) {
        accept(ContentType.Text.Html)
        parameter(key, value)
    }
    val response = request()
    // The HTML routes redirect an expired access token to login. The mobile account endpoint can rotate it.
    if (response.call.request.url.encodedPath == "/member/login") {
        me()
        return request().bodyAsText()
    }
    return response.bodyAsText()
}

private val htmlOptions = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val savedCard = Regex("""<article\b[^>]*\bclass="[^"]*\bboard-bookmark-card\b[^"]*"[^>]*>(.*?)</article>""", htmlOptions)
private val savedId = Regex("""\bdata-board-bookmark="(\d+)"""")
private val savedAuthor = Regex("""<strong\b[^>]*>(.*?)</strong>""", htmlOptions)
private val savedPreview = Regex("""<p\b[^>]*\bclass="[^"]*\bboard-bookmark-preview\b[^"]*"[^>]*>(.*?)</p>""", htmlOptions)
private val savedThumbnail = Regex("""<img\b[^>]*\bsrc="([^"]+)"""", htmlOptions)

internal fun parseSavedBoards(html: String, page: Int): SavedBoardPage {
    if (!html.contains("저장 게시글 페이지")) throw ApiException("저장 게시글을 불러오지 못했습니다")
    val entries = savedCard.findAll(html).map { match ->
        val card = match.groupValues[1]
        val id = savedId.find(card)?.groupValues?.get(1)?.toLongOrNull()
            ?: throw ApiException("저장 게시글 정보를 읽지 못했습니다")
        SavedBoard(id, savedAuthor.textFrom(card), savedPreview.textFrom(card), savedThumbnail.find(card)?.groupValues?.get(1)?.decodeHtml())
    }.toList()
    val hasNext = Regex("""href="/board/bookmarks\?page=${page + 1}"(?:\s[^>]*)?>\s*다음\s*</a>""", htmlOptions).containsMatchIn(html)
    return SavedBoardPage(entries, hasNext)
}

private val weekPeriod = Regex("""<h1\b[^>]*>\s*나의 주간 회고\s*</h1>\s*<p\b[^>]*>(.*?)</p>""", htmlOptions)
private val weekSection = Regex("""<section\b[^>]*\bclass="[^"]*\btodo-section\b[^"]*"[^>]*>(.*?)</section>""", htmlOptions)
private val weekCount = Regex("""<span\b[^>]*class="todo-count"[^>]*>(.*?)</span>""", htmlOptions)
private val weekRow = Regex("""<li\b[^>]*class="todo-row"[^>]*>(.*?)</li>""", htmlOptions)
private val weekTime = Regex("""<time\b[^>]*>(.*?)</time>""", htmlOptions)
private val todoText = Regex("""<span\b[^>]*>(.*?)</span>""", htmlOptions)
private val diaryLink = Regex("""<a\b[^>]*\bhref="/diary/write\?id=(\d+)"[^>]*>(.*?)</a>""", htmlOptions)

internal fun parseWeekReview(html: String): WeekReview {
    val period = weekPeriod.textFrom(html)
    val sections = weekSection.findAll(html).map { it.groupValues[1] }.toList()
    if (period.isBlank() || sections.size != 2) throw ApiException("주간 회고를 불러오지 못했습니다")
    val (completed, written) = sections
    val todos = weekRow.findAll(completed).map { match ->
        val row = match.groupValues[1]
        WeekTodo(todoText.textFrom(row), weekTime.textFrom(row))
    }.toList()
    val diaries = weekRow.findAll(written).map { match ->
        val row = match.groupValues[1]
        val link = diaryLink.find(row) ?: throw ApiException("회고의 일기 정보를 읽지 못했습니다")
        WeekDiary(link.groupValues[1].toLong(), link.groupValues[2].decodeHtml(), weekTime.textFrom(row))
    }.toList()
    return WeekReview(period, weekCount.textFrom(completed), weekCount.textFrom(written), todos, diaries)
}

private fun Regex.textFrom(html: String): String = find(html)?.groupValues?.get(1)?.trim()?.decodeHtml().orEmpty()

private val htmlEntity = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""")

private fun String.decodeHtml(): String = htmlEntity.replace(this) { match ->
    val value = match.groupValues[1]
    when (value) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> "\u00a0"
        else -> {
            val code = (if (value.startsWith("#x")) value.drop(2).toIntOrNull(16) else value.drop(1).toIntOrNull())
                ?: return@replace match.value
            when (code) {
                in 0..0xffff -> code.toChar().toString()
                in 0x10000..0x10ffff -> {
                    val offset = code - 0x10000
                    charArrayOf((0xd800 + (offset shr 10)).toChar(), (0xdc00 + (offset and 0x3ff)).toChar()).concatToString()
                }
                else -> match.value
            }
        }
    }
}
