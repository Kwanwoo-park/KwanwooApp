package com.kwanwoo.app.data

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url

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

// These server views expose data through HTML. Keep the template parsing at the API boundary.
internal suspend fun KwanwooApi.loadSavedBoards(page: Int): SavedBoardPage =
    parseSavedBoards(loadMemberPage("/board/bookmarks") { parameter("page", page) }.bodyAsText(), page)

internal suspend fun KwanwooApi.loadWeekReview(weeksAgo: Int): WeekReview =
    parseWeekReview(loadMemberPage("/todo/week") { parameter("weeksAgo", weeksAgo) }.bodyAsText())

internal suspend fun KwanwooApi.loadCollectionTotal(): Long =
    parseCollectionTotal(loadMemberPage(COLLECTION_PAGE_PATH).bodyAsText())

internal data class MemberContact(val phone: String, val birth: String?)

internal suspend fun KwanwooApi.loadMemberContact(): MemberContact =
    parseMemberContact(loadMemberPage("/member/updatePhone").bodyAsText())

internal data class TransferRecipient(val account: String, val name: String, val type: String)

internal suspend fun KwanwooApi.loadRecipients(email: String): List<TransferRecipient> {
    val response = loadMemberPage("/account/transfer") { parameter("email", email) }
    return response.secureRedirect()?.let(::recipientFromRedirect)?.let(::listOf)
        ?: parseRecipients(response.bodyAsText())
}

private suspend fun KwanwooApi.loadMemberPage(path: String, configure: HttpRequestBuilder.() -> Unit = {}): HttpResponse {
    suspend fun request() = readMemberPage(path) {
        accept(ContentType.Text.Html)
        configure()
    }
    val response = request()
    // The HTML routes redirect an expired access token to login. The mobile account endpoint can rotate it.
    if (response.secureRedirect()?.encodedPath == "/member/login") {
        me()
        return request()
    }
    return response
}

private fun HttpResponse.secureRedirect(): Url? = headers[HttpHeaders.Location]
    ?.takeIf { status.value in 300..399 }?.let(::secureStudyUrl)

private val htmlOptions = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val accessDenialHeading = Regex("""<h1\b[^>]*>\s*([^<>]+?)\s*</h1>""", htmlOptions)

internal fun parseDenialHeading(html: String): String? =
    accessDenialHeading.textFrom(html).takeIf(String::isNotBlank)

private val collectionCount = Regex(
    """<label\b[^>]*\bid\s*=\s*["']collection-count["'][^>]*>\s*([0-9]+)\s*</label>""",
    htmlOptions,
)

internal fun parseCollectionTotal(html: String): Long =
    collectionCount.find(html)?.groupValues?.get(1)?.toLongOrNull()
        ?: throw ApiException("전체 소장본 개수를 불러오지 못했습니다")

private val savedCard = Regex("""<article\b[^>]*\bclass="[^"]*\bboard-bookmark-card\b[^"]*"[^>]*>(.*?)</article>""", htmlOptions)
private val savedId = Regex("""\bdata-board-bookmark="(\d+)"""")
private val savedAuthor = Regex("""<strong\b[^>]*>(.*?)</strong>""", htmlOptions)
private val savedPreview = Regex("""<p\b[^>]*\bclass="[^"]*\bboard-bookmark-preview\b[^"]*"[^>]*>(.*?)</p>""", htmlOptions)
private val savedThumbnail = Regex("""<img\b[^>]*\bsrc="([^"]+)"""", htmlOptions)

internal fun parseMemberContact(html: String): MemberContact {
    fun readValue(id: String): String {
        val input = Regex("""<input\s[^>]*\bid="$id"[^>]*>""", htmlOptions).find(html)?.value
            ?: throw ApiException("회원 정보를 불러오지 못했습니다")
        return Regex("""\bvalue="([^"]*)"""").textFrom(input)
    }
    val phone = readValue("phone").filter { it in '0'..'9' }
    val birth = readValue("birth").takeIf { it.isNotBlank() && it != "1900-01-01" }
    return MemberContact(phone, birth)
}

internal fun recipientFromRedirect(url: Url): TransferRecipient? {
    if (url.encodedPath != "/account") return null
    val account = url.parameters["tranAccount"]?.takeIf(::isAccountNumber) ?: return null
    return TransferRecipient(account, url.parameters["tranName"].orEmpty(), "")
}

private val transferRow = Regex("""<form\s+class="account-page-row"[^>]*>(.*?)</form>""", htmlOptions)
private val transferNumber = Regex("""<input\b[^>]*\bname="tranAccount"\s+value="([^"]+)"[^>]*>""", htmlOptions)
private val transferName = Regex("""<div\s+class="account-page-name"[^>]*>(.*?)</div>""", htmlOptions)
private val transferType = Regex("""<div\s+class="account-type-badge"[^>]*>(.*?)</div>""", htmlOptions)

internal fun parseRecipients(html: String): List<TransferRecipient> {
    if (!html.contains("이체할 상대 계좌를 선택해주세요")) throw ApiException("받는 계좌를 불러오지 못했습니다")
    return transferRow.findAll(html).mapNotNull { match ->
        val row = match.groupValues[1]
        val number = transferNumber.find(row)?.groupValues?.get(1)?.takeIf(::isAccountNumber) ?: return@mapNotNull null
        TransferRecipient(number, transferName.textFrom(row), transferType.textFrom(row))
    }.distinctBy { it.account }.toList()
}

private fun isAccountNumber(value: String): Boolean = value.length in 1..32 && value.all { it in '0'..'9' }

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
