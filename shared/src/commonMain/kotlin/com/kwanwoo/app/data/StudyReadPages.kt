package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.COLLECTION_PAGE_PATH
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.decodeHtml
import com.kwanwoo.app.core.network.htmlOptions
import com.kwanwoo.app.core.network.loadMemberPage
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.core.network.secureRedirect
import com.kwanwoo.app.core.network.textFrom
import com.kwanwoo.app.feature.todo.TodoFrequency
import com.kwanwoo.app.feature.todo.todoPeriod
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import kotlinx.serialization.Serializable

internal data class SavedBoard(val id: Long, val author: String, val preview: String, val thumbnail: String?)
internal data class SavedBoardPage(val entries: List<SavedBoard>, val hasNext: Boolean)
internal data class WeekTodo(
    val content: String, val completedAt: String, val frequency: TodoFrequency? = null, val period: String? = null,
)
internal data class WeekDiary(val id: Long, val title: String, val createdAt: String)
internal data class WeekReview(
    val period: String,
    val completedCount: String,
    val diaryCount: String,
    val todos: List<WeekTodo>,
    val diaries: List<WeekDiary>,
)

@Serializable
internal data class BoardPreview(val boardId: Long, val author: String, val content: String, val thumbnailUrl: String? = null)

@Serializable
private data class BookmarkList(val entries: List<BoardPreview>, val hasNext: Boolean)

@Serializable
private data class WeekSummary(
    val period: String,
    val completedCount: Long,
    val diaryCount: Long,
    val todos: List<CompletedTodo>,
    val diaries: List<WrittenDiary>,
)

@Serializable
private data class CompletedTodo(
    val content: String, val completedAt: String, val frequency: TodoFrequency? = null,
    val startDate: String? = null, val dueDate: String? = null,
)

@Serializable
private data class WrittenDiary(val id: Long, val title: String, val registerTime: String)

@Serializable
private data class CollectionTotal(val total: Long)

internal suspend fun KwanwooApi.loadSavedBoards(page: Int): SavedBoardPage {
    val result = mobileRead<BookmarkList>(MobileFeature.BOOKMARKS, "/api/mobile/bookmarks", mapOf("page" to page.toString()))
        ?: return parseSavedBoards(loadMemberPage("/board/bookmarks") { parameter("page", page) }.bodyAsText(), page)
    return SavedBoardPage(
        result.entries.map { SavedBoard(it.boardId, it.author, it.content, it.thumbnailUrl) },
        result.hasNext,
    )
}

internal suspend fun KwanwooApi.loadWeekReview(weeksAgo: Int): WeekReview {
    val result = mobileRead<WeekSummary>(MobileFeature.WEEK, "/api/mobile/week", mapOf("weeksAgo" to weeksAgo.toString()))
        ?: return parseWeekReview(loadMemberPage("/todo/week") { parameter("weeksAgo", weeksAgo) }.bodyAsText())
    return WeekReview(
        result.period, result.completedCount.toString(), result.diaryCount.toString(),
        result.todos.map {
            WeekTodo(it.content, it.completedAt.replace('T', ' ').take(16), it.frequency, todoPeriod(it.startDate, it.dueDate))
        },
        result.diaries.map { WeekDiary(it.id, it.title, it.registerTime.replace('T', ' ').take(16)) },
    )
}

internal suspend fun KwanwooApi.loadCollectionTotal(): Long =
    mobileRead<CollectionTotal>(MobileFeature.COLLECTION, "/api/mobile/collection/total")?.total
        ?: parseCollectionTotal(loadMemberPage(COLLECTION_PAGE_PATH).bodyAsText())

@Serializable
internal data class MemberContact(val phone: String, val birth: String? = null)

internal suspend fun KwanwooApi.loadMemberContact(): MemberContact =
    mobileRead<MemberContact>(MobileFeature.CONTACT, "/api/mobile/contact")
        ?: parseMemberContact(loadMemberPage("/member/updatePhone").bodyAsText())

@Serializable
internal data class TransferRecipient(val account: String, val name: String, val type: String)

internal suspend fun KwanwooApi.loadRecipients(email: String): List<TransferRecipient> {
    mobileRead<List<TransferRecipient>>(MobileFeature.RECIPIENTS, "/api/mobile/transfer/recipients", mapOf("email" to email))?.let { return it }
    val response = loadMemberPage("/account/transfer") { parameter("email", email) }
    return response.secureRedirect()?.let(::recipientFromRedirect)?.let(::listOf)
        ?: parseRecipients(response.bodyAsText())
}

private val rooftopCount = Regex("""<a\b[^>]*\bhref="/playground"[^>]*>[^<]*<span\b[^>]*>\s*(\d+)명\s*접속 중\s*</span>""", htmlOptions)

@Serializable
private data class RooftopCount(val count: Int)

internal suspend fun KwanwooApi.loadRooftopCount(): Int? =
    mobileRead<RooftopCount>(MobileFeature.ROOFTOP_COUNT, "/api/mobile/rooftop/count")?.count
        ?: rooftopCount.find(loadMemberPage("/board/main").bodyAsText())?.groupValues?.get(1)?.toIntOrNull()

private val denialHeading = Regex("""<h1\b[^>]*>\s*([^<>]+?)\s*</h1>""", htmlOptions)

internal fun parseDenialHeading(html: String): String? =
    denialHeading.textFrom(html).takeIf(String::isNotBlank)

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

private fun recipientFromRedirect(url: Url): TransferRecipient? {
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
private val todoRepeat = Regex("""<small\b[^>]*>(.*?)</small>""", htmlOptions)
private val weekPeriodLabel = Regex("""<small\b[^>]*>\s*(\d{4}-\d{2}-\d{2} ~ \d{4}-\d{2}-\d{2})\s*</small>""", htmlOptions)
private val diaryLink = Regex("""<a\b[^>]*\bhref="/diary/write\?id=(\d+)"[^>]*>(.*?)</a>""", htmlOptions)

internal fun parseWeekReview(html: String): WeekReview {
    val period = weekPeriod.textFrom(html)
    val sections = weekSection.findAll(html).map { it.groupValues[1] }.toList()
    if (period.isBlank() || sections.size != 2) throw ApiException("주간 회고를 불러오지 못했습니다")
    val (completed, written) = sections
    val todos = weekRow.findAll(completed).map { match ->
        val row = match.groupValues[1]
        val label = todoRepeat.textFrom(row)
        val frequency = TodoFrequency.entries.firstOrNull { label == "${it.label} 반복" }
        WeekTodo(todoText.textFrom(row), weekTime.textFrom(row), frequency, weekPeriodLabel.textFrom(row).ifBlank { null })
    }.toList()
    val diaries = weekRow.findAll(written).map { match ->
        val row = match.groupValues[1]
        val link = diaryLink.find(row) ?: throw ApiException("회고의 일기 정보를 읽지 못했습니다")
        WeekDiary(link.groupValues[1].toLong(), link.groupValues[2].decodeHtml(), weekTime.textFrom(row))
    }.toList()
    return WeekReview(period, weekCount.textFrom(completed), weekCount.textFrom(written), todos, diaries)
}
