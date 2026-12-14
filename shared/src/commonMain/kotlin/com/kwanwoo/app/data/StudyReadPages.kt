package com.kwanwoo.app.data

import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import kotlinx.serialization.Serializable

internal enum class MobileFeature(val key: String) {
    BOOKMARKS("bookmarks"), WEEK("weekReview"), COLLECTION("collectionTotal"), CONTACT("memberContact"),
    RECIPIENTS("transferRecipients"), ADMIN_ROOMS("adminChatRooms"), RECURRING_TODOS("recurringTodos"),
    BUG_REPORTS("bugReports"), DAILY_QUOTE("dailyQuote"), RECOMMENDED_VIDEO("recommendedVideo"),
}

@Serializable
internal data class DailyQuote(
    val date: String,
    val nextChangeAt: Long,
    val text: String,
    val author: String,
    val source: String,
    val url: String,
    val paraphrased: Boolean,
)

internal suspend fun KwanwooApi.loadDailyQuote(): DailyQuote? =
    mobileRead<DailyQuote>(MobileFeature.DAILY_QUOTE, "/api/mobile/daily-quote")

internal data class SavedBoard(val id: Long, val author: String, val preview: String, val thumbnail: String?)
internal data class SavedBoardPage(val entries: List<SavedBoard>, val hasNext: Boolean)
internal data class WeekTodo(val content: String, val completedAt: String, val frequency: TodoFrequency? = null)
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
private data class CompletedTodo(val content: String, val completedAt: String, val frequency: TodoFrequency? = null)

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
        result.todos.map { WeekTodo(it.content, it.completedAt.replace('T', ' ').take(16), it.frequency) },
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

private suspend inline fun <reified T> KwanwooApi.mobileRead(
    feature: MobileFeature,
    path: String,
    parameters: Map<String, String> = emptyMap(),
): T? {
    if (!supports(feature)) return null
    return try {
        authorizedGet(path, parameters).body<T>()
    } catch (exception: ApiException) {
        if (exception.statusCode != 404) throw exception
        markUnsupported(feature)
        null
    }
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

internal data class ProfileInfo(val followers: Long, val following: Long, val canTransfer: Boolean)

private val followersLabel = Regex("""<label\b[^>]*\bid=["']follower_label["'][^>]*>\s*(\d+)\s*</label>""", htmlOptions)
private val followingLabel = Regex("""<label\b[^>]*\bid=["']following_label["'][^>]*>\s*(\d+)\s*</label>""", htmlOptions)
private val transferButton = Regex("""<a\b[^>]*\bid=["']memberTransferBtn["'][^>]*>""", htmlOptions)

internal suspend fun KwanwooApi.loadProfileInfo(email: String, own: Boolean): ProfileInfo {
    val path = if (own) "/member/detail" else "/member/search/detail"
    val response = loadMemberPage(path) { parameter("email", email) }
    if (response.secureRedirect()?.encodedPath == "/member/login") throw ApiException("로그인이 필요합니다", 401)
    val html = response.bodyAsText()
    val followers = followersLabel.textFrom(html).toLongOrNull()
    val following = followingLabel.textFrom(html).toLongOrNull()
    if (followers == null || following == null) throw ApiException("프로필 정보를 불러오지 못했습니다")
    return ProfileInfo(followers, following, !own && transferButton.containsMatchIn(html))
}

internal data class AdminChatRoom(val number: Int, val roomId: String, val name: String, val participantCount: Long)

@Serializable
private data class AdminRoomList(val rooms: List<RoomRow>)

@Serializable
private data class RoomRow(val roomId: String, val name: String, val participantCount: Long)

// Legacy servers expose this directory through the chat list page.
private val adminChatBody = Regex(
    """<div\b[^>]*\baria-labelledby=["']admin-chat-list-title["'][^>]*>\s*<table\b[^>]*>\s*<thead\b[^>]*>.*?</thead>\s*<tbody\b[^>]*>(.*?)</tbody>""",
    htmlOptions,
)
private val adminChatRow = Regex(
    """<tr\b[^>]*>\s*<td\b[^>]*>\s*<span\b[^>]*>\s*(\d+)\s*</span>\s*</td>\s*""" +
        """<td\b[^>]*>\s*<a\b[^>]*\bhref=["']([^"']+)["'][^>]*>([^<]*)</a>\s*</td>\s*""" +
        """<td\b[^>]*>\s*<span\b[^>]*>\s*(\d+)\s*</span>\s*</td>\s*</tr>\s*""",
    htmlOptions,
)

internal suspend fun KwanwooApi.loadAdminChatRooms(): List<AdminChatRoom> {
    val result = mobileRead<AdminRoomList>(MobileFeature.ADMIN_ROOMS, "/api/admin/chat/rooms")
    if (result != null) return result.rooms.mapIndexed { index, room ->
        AdminChatRoom(index + 1, room.roomId, room.name, room.participantCount)
    }
    val response = loadMemberPage("/chat/chatList")
    if (response.secureRedirect()?.encodedPath == "/member/login") throw ApiException("로그인이 필요합니다", 401)
    return parseAdminChatRooms(response.bodyAsText())
}

internal fun parseAdminChatRooms(html: String): List<AdminChatRoom> {
    val body = adminChatBody.find(html)?.groupValues?.get(1)?.trim()
        ?: throw ApiException("관리자 채팅방 목록을 불러오지 못했습니다")
    return buildList {
        var offset = 0
        while (offset < body.length) {
            val row = adminChatRow.matchAt(body, offset) ?: throw ApiException("채팅방 정보를 읽지 못했습니다")
            val (number, href, name, count) = row.destructured
            val link = href.decodeHtml()
            val path = if (link.startsWith("chatRoom?")) "/chat/$link" else link
            val roomId = secureStudyUrl(path)?.let(::chatRoomId) ?: throw ApiException("채팅방 링크를 읽지 못했습니다")
            add(AdminChatRoom(number.toInt(), roomId, name.decodeHtml(), count.toLong()))
            offset = row.range.last + 1
        }
    }
}

private val rooftopCount = Regex("""<a\b[^>]*\bhref="/playground"[^>]*>[^<]*<span\b[^>]*>\s*(\d+)명\s*접속 중\s*</span>""", htmlOptions)

internal suspend fun KwanwooApi.loadRooftopCount(): Int? =
    rooftopCount.find(loadMemberPage("/board/main").bodyAsText())?.groupValues?.get(1)?.toIntOrNull()

internal enum class BoardSearchGroup(val label: String) {
    CONTENT("게시글 본문"), AUTHOR("게시글 작성자"), COMMENT("댓글"), REPLY("답글"),
}

internal data class BoardMatch(val boardId: Long, val author: String, val text: String)
internal data class BoardMatchCard(val group: BoardSearchGroup, val hits: List<BoardMatch>, val hasNext: Boolean)

// The grouped view includes matching comment and reply text. The older JSON API only returns posts.
internal suspend fun KwanwooApi.loadBoardMatches(
    query: String, savedOnly: Boolean, group: BoardSearchGroup?, page: Int,
): List<BoardMatchCard>? {
    val response = try {
        loadMemberPage("/board/search") {
            parameter("query", query)
            parameter("savedOnly", savedOnly)
            if (group != null) {
                parameter("group", group.name)
                parameter("page", page)
            }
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
        WeekTodo(todoText.textFrom(row), weekTime.textFrom(row), frequency)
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
