package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.acceptLanguageValue
import com.kwanwoo.app.core.network.createHttpClient
import com.kwanwoo.app.core.network.deviceLanguages
import com.kwanwoo.app.core.network.isSuccessful
import com.kwanwoo.app.core.network.toApiException
import com.kwanwoo.app.core.session.ApiSession
import com.kwanwoo.app.feature.chat.CENSORED_CHAT_TEXT
import com.kwanwoo.app.feature.chat.CHAT_LIMIT_QUEUE
import com.kwanwoo.app.feature.chat.ChatAccountSuspended
import com.kwanwoo.app.feature.chat.ChatSendWindow
import com.kwanwoo.app.feature.notification.NotificationReadEvent
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.SSEClientException
import io.ktor.client.plugins.sse.sse
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

class KwanwooApi(
    tokenStore: TokenStore,
    transport: HttpClient = createHttpClient(),
) {
    companion object {
        const val BASE_URL = SERVER_BASE_URL
    }

    internal var offline: OfflineLibrary? = null

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    private var chatLimitNotices: Boolean? = null
    private val featureMutex = Mutex()
    private val featureSnapshot = MutableStateFlow<Set<String>>(emptySet())
    internal val chatClient = com.kwanwoo.app.feature.chat.ChatClient(this)
    internal val serverFeatures = featureSnapshot.asStateFlow()
    private var advertised: Set<String> = emptySet()
    private var featuresFetchedAt: TimeMark? = null

    private fun cacheFeatures(features: Set<String>) {
        advertised = features
        featureSnapshot.value = features
        featuresFetchedAt = TimeSource.Monotonic.markNow()
    }

    private fun featuresExpired(): Boolean = featuresFetchedAt?.elapsedNow()?.let { it >= 5.minutes } ?: true

    internal suspend fun supports(feature: MobileFeature): Boolean = featureMutex.withLock {
        if (featuresExpired()) {
            // Older deployments already expose /me. A missing feature list selects their web routes.
            cacheFeatures(authorizedGet("/api/mobile/auth/me").body<RemoteMember>().features)
        }
        feature.key in featureSnapshot.value
    }

    internal suspend fun markUnsupported(feature: MobileFeature) = featureMutex.withLock {
        featureSnapshot.value -= feature.key
    }

    private val client = transport.config {
        install(ContentNegotiation) { json(json) }
        install(WebSockets)
        install(SSE)
        defaultRequest {
            url(BASE_URL)
            header("X-Chat-Platform", com.kwanwoo.app.feature.chat.chatPlatform)
            contentType(ContentType.Application.Json)
            acceptLanguageValue(deviceLanguages())?.let { header(HttpHeaders.AcceptLanguage, it) }
        }
    }
    private val directClient by lazy {
        transport.config {
            followRedirects = false
            install(ContentNegotiation) { json(json) }
            defaultRequest {
                acceptLanguageValue(deviceLanguages())?.let { header(HttpHeaders.AcceptLanguage, it) }
            }
        }
    }
    private val session = ApiSession(tokenStore, client)
    internal val recentFailure get() = session.recentFailure?.takeIf { it.isRecent() }
    internal val chatSendWindow: ChatSendWindow get() = session.chatSendWindow

    suspend fun login(email: String, password: String): RemoteMember =
        startSession("/api/mobile/auth/login") { setBody(LoginRequest(email.trim(), password)) }

    fun oauthStartUrl(provider: String): String = "$BASE_URL/api/mobile/auth/oauth/$provider"

    suspend fun exchangeOAuthCode(code: String): RemoteMember =
        startSession("/api/mobile/auth/oauth/exchange") { setBody(OAuthExchangeRequest(code)) }

    suspend fun logout() = session.logout()

    internal var loginInstallId: String? = null

    internal suspend fun verifyAdmin(ticket: String, code: String): RemoteMember =
        startSession("/api/mobile/auth/admin-login") { setBody(AdminCodeRequest(ticket, code)) }

    private suspend fun startSession(path: String, configure: HttpRequestBuilder.() -> Unit): RemoteMember {
        val response = publicRequest(path, HttpMethod.Post) {
            loginInstallId?.let { header("X-Study-Device", it) }
            configure()
        }
        if (response.status.value == 202) throw AdminCodeRequired(response.body<AdminChallenge>())
        val login = response.body<LoginResponse>()
        session.start(login)
        featureMutex.withLock { cacheFeatures(login.member.features) }
        return login.member
    }

    internal suspend fun sessionRevision(): Long = session.revision()

    internal suspend fun inSession(version: Long, action: () -> Unit) = session.inSession(version, action)

    internal suspend fun endSession(path: String, method: HttpMethod, configure: HttpRequestBuilder.() -> Unit = {}) =
        session.endSession(path, method, configure)

    suspend fun loadPosts(cursor: Int = 0, limit: Int = 20, before: String? = null): BoardLoadResponse =
        boardPage("/api/board/load", cursor, limit, before)

    suspend fun loadMemberPosts(
        email: String, cursor: Int = 0, limit: Int = 100, before: String? = null,
    ): BoardLoadResponse = boardPage("/api/board/member/detail", cursor, limit, before, email)

    private suspend fun boardPage(
        path: String, cursor: Int, limit: Int, before: String?, email: String? = null,
    ): BoardLoadResponse {
        val page = authorizedRequest(path, retryBurst = true) {
            parameter("cursor", cursor)
            parameter("limit", limit)
            email?.let { parameter("email", it) }
            if (cursor > 0 && !before.isNullOrBlank()) parameter("before", before)
        }.body<BoardLoadResponse>()
        if (page.result <= 0) throw ApiException(page.message ?: "게시글 목록을 불러오지 못했습니다", result = page.result)
        return page
    }

    internal suspend fun searchPosts(query: String, savedOnly: Boolean, cursor: Int): BoardLoadResponse =
        authorizedGet("/api/board/search", mapOf(
            "query" to query,
            "savedOnly" to savedOnly.toString(),
            "cursor" to cursor.toString(),
            "limit" to "10",
        )).body()

    suspend fun loadPost(id: Long): BoardDetailResponse =
        authorizedGet("/api/board/detail", mapOf("id" to id.toString())).body()

    suspend fun setBookmark(id: Long, saved: Boolean): Boolean = authorizedRequest(
        "/api/board/bookmarks/$id", if (saved) HttpMethod.Put else HttpMethod.Delete,
    ).body<BookmarkResponse>().saved

    internal suspend fun loadComments(boardId: Long, limit: Int = 100): BoardInteractionPage<RemoteComment> =
        loadInteractions("/api/comment/list", boardId, limit, RemoteComment::id)

    suspend fun addComment(boardId: Long, comments: String): Long =
        authorizedPost("/api/comment", CommentRequest(boardId, comments.trim()))
            .body<ResultResponse>().result

    suspend fun updateComment(commentId: Long, content: String) {
        authorizedRequest("/api/comment/update", HttpMethod.Patch) { setBody(CommentRequest(commentId, content.trim())) }
    }

    suspend fun deleteComment(boardId: Long, commentId: Long) {
        authorizedRequest("/api/comment/delete", HttpMethod.Delete) {
            parameter("id", boardId)
            setBody(CommentRequest(commentId))
        }
    }

    internal suspend fun loadReplies(commentId: Long, limit: Int = 100): BoardInteractionPage<RemoteReply> =
        loadInteractions("/api/reply/list", commentId, limit, RemoteReply::id)

    suspend fun addReply(commentId: Long, reply: String): Long =
        authorizedPost("/api/reply", ReplyRequest(reply.trim(), commentId))
            .body<ResultResponse>().result

    suspend fun updateReply(replyId: Long, content: String) {
        authorizedRequest("/api/reply/$replyId", HttpMethod.Patch) { setBody(ReplyRequest(content.trim())) }
    }

    suspend fun deleteReply(replyId: Long) {
        authorizedRequest("/api/reply/$replyId", HttpMethod.Delete)
    }

    internal suspend fun loadFavorites(boardId: Long, limit: Int = 100): BoardInteractionPage<RemoteFavorite> =
        loadInteractions("/api/favorite/list", boardId, limit, RemoteFavorite::id)

    private suspend inline fun <reified T> loadInteractions(
        path: String, id: Long, limit: Int, itemId: (T) -> Long,
    ): BoardInteractionPage<T> {
        val entries = linkedMapOf<Long, T>()
        val following = mutableMapOf<String, Boolean>()
        var page = 0
        var response: BoardInteractionPage<T>
        do {
            response = authorizedRequest(path) {
                parameter("id", id)
                parameter("cursor", page)
                parameter("limit", limit)
            }.body()
            response.list.forEach { item -> entries.getOrPut(itemId(item)) { item } }
            following.putAll(response.following)
            page = nextPageIndex(page, response.nextCursor) ?: break
        } while (entries.size < response.totalCount)
        return response.copy(list = entries.values.toList(), following = following)
    }

    internal suspend fun searchMembers(name: String, beforeId: Long? = null): MemberSearchResponse {
        val keyword = name.trim()
        if (keyword.length !in 1..255 || (beforeId != null && beforeId <= 0)) {
            throw ApiException("회원 검색 조건을 확인해 주세요.")
        }
        val page = authorizedRequest("/api/member/search") {
            parameter("name", keyword)
            beforeId?.let { parameter("beforeId", it) }
        }.body<MemberSearchResponse>()
        val next = page.nextBeforeId
        if (page.result != 10L || page.list.any { it.id <= 0 } ||
            (next != null && (next <= 0 || (beforeId != null && next >= beforeId)))) {
            throw ApiException("회원 검색 결과를 불러오지 못했습니다.")
        }
        return page
    }

    suspend fun loadAccounts(): AccountListResponse = authorizedGet("/api/account/list").body()

    suspend fun me(): RemoteMember {
        val member = authorizedGet("/api/mobile/auth/me").body<RemoteMember>()
        featureMutex.withLock { if (featuresExpired() || member.features != advertised) cacheFeatures(member.features) }
        return member
    }

    suspend fun setProfileVisibility(isPublic: Boolean): String =
        authorizedRequest("/api/member/visibility", HttpMethod.Patch) {
            setBody(ProfileVisibility(if (isPublic) "PUBLIC" else "PRIVATE"))
        }.body<ProfileVisibility>().visibility

    suspend fun loadChatRooms(): List<RemoteChatRoom> =
        authorizedGet("/api/chat/rooms").body<ChatRoomListResponse>().list

    internal suspend fun checkChatText(text: String): String {
        val version = session.current().version
        val result = try {
            authorizedPost("/api/chat/message/check", mapOf("message" to text)).body<ResultResponse>()
        } catch (error: ApiException) {
            if (error.statusCode != 403) throw error
            when (error.result) {
                -1L, -2L -> return CENSORED_CHAT_TEXT
                -3L -> {
                    session.revoke(version)
                    throw ChatAccountSuspended()
                }
                else -> throw error
            }
        }
        if (result.result != 1L) throw ApiException(result.message ?: "메시지를 보낼 수 없습니다.")
        return text
    }

    suspend fun updatePost(id: Long, content: String, visibility: BoardVisibility) {
        authorizedRequest("/api/board/view", HttpMethod.Patch) {
            setBody(WritePostRequest(content.trim(), visibility, id))
        }
    }

    suspend fun deletePost(id: Long) {
        authorizedRequest("/api/board/view/delete", HttpMethod.Delete) { parameter("id", id) }
    }

    suspend fun likePost(id: Long): LikeResponse = changeLike(id, "/api/favorite/like", HttpMethod.Post)

    suspend fun unlikePost(id: Long): LikeResponse = changeLike(id, "/api/favorite/delete", HttpMethod.Delete)

    private suspend fun changeLike(id: Long, path: String, method: HttpMethod): LikeResponse {
        val confirmed = authorizedRequest(path, method) { parameter("id", id) }.body<LikeResponse>()
        if (confirmed.result <= 0) throw ApiException(confirmed.message ?: "좋아요를 변경하지 못했습니다", result = confirmed.result)
        return confirmed
    }

    internal suspend fun withRoofSocket(block: suspend DefaultClientWebSocketSession.() -> Unit) {
        val authorization = session.validToken()
        client.webSocket(
            urlString = BASE_URL.replaceFirst("https://", "wss://") + "/ws/playground",
            request = {
                bearerAuth(authorization.token)
                header(HttpHeaders.Origin, BASE_URL)
            },
            block = block,
        )
    }

    internal suspend fun withChatSocket(block: suspend DefaultClientWebSocketSession.() -> Unit) {
        val authorization = session.validToken()
        client.webSocket(
            urlString = BASE_URL.replaceFirst("https://", "wss://") + "/ws/chat/websocket",
            request = {
                bearerAuth(authorization.token)
                header(HttpHeaders.SecWebSocketProtocol, "v12.stomp")
            },
            block = block,
        )
    }

    internal suspend fun watchNotifications(
        onNotification: (RemoteNotification) -> Unit = {},
        onRead: (NotificationReadEvent) -> Unit = {},
        onChanged: () -> Unit,
    ) {
        val authorization = session.validToken()
        try {
            client.sse("$BASE_URL/api/notification/stream", request = { bearerAuth(authorization.token) }) {
                incoming.collect { event ->
                    when (event.event) {
                        "connect" -> onChanged()
                        "notification" -> {
                            event.data?.let { data -> runCatching { json.decodeFromString<RemoteNotification>(data) }.getOrNull() }
                                ?.let(onNotification)
                            onChanged()
                        }
                        "notification-read" -> {
                            event.data?.let { data -> runCatching { json.decodeFromString<NotificationReadEvent>(data) }.getOrNull() }
                                ?.let(onRead)
                            onChanged()
                        }
                    }
                }
            }
        } catch (exception: SSEClientException) {
            val response = exception.response
            if (response != null && response.status.value in setOf(429, 503)) throw response.toApiException()
            throw exception
        }
    }

    internal suspend fun hasChatLimitQueue(): Boolean {
        chatLimitNotices?.let { return it }
        // Older servers reject the optional subscription and close the entire room socket.
        // Use the queue only if the deployed web client also subscribes to it.
        return try {
            val script = publicRequest("/js/chat/chat.js", HttpMethod.Get) {}.bodyAsText()
            script.contains(CHAT_LIMIT_QUEUE).also { chatLimitNotices = it }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (exception is ApiException && exception.retryAfterSeconds != null) throw exception
            false
        }
    }

    internal suspend fun authorizedGet(path: String, parameters: Map<String, String> = emptyMap()) =
        authorizedRequest(path) { parameters.forEach { (name, value) -> parameter(name, value) } }

    internal suspend inline fun <reified T> authorizedPost(path: String, body: T) =
        authorizedRequest(path, HttpMethod.Post) { setBody(body) }

    internal suspend fun publicRequest(path: String, method: HttpMethod, configure: HttpRequestBuilder.() -> Unit): HttpResponse {
        val response = client.request(path) {
            this.method = method
            configure()
        }
        if (!response.status.isSuccessful()) throw response.toApiException()
        return response
    }

    // Registration returns an HTTP redirect with the session cookie on the first response.
    internal suspend fun registrationForm(path: String, configure: HttpRequestBuilder.() -> Unit): HttpResponse {
        require(path in setOf("/member/register/verify", "/member/register/verify/send", "/member/register/verify/restart"))
        return directClient.request(BASE_URL + path) {
            method = HttpMethod.Post
            configure()
        }
    }

    private suspend fun adminDownloadToken(): String {
        val initial = session.current()
        if (me().role != "ADMIN") throw ApiException("관리자만 열 수 있습니다", 403)
        val authorized = session.current()
        if (initial.version != authorized.version) throw ApiException("로그인 세션이 변경되었습니다", 401)
        return authorized.token
    }

    internal suspend fun downloadAdminFile(file: AdminFile): DownloadedStudyFile {
        val token = adminDownloadToken()
        return directClient.prepareGet(BASE_URL + file.path) {
            bearerAuth(token)
        }.execute { response ->
            if (!response.status.isSuccessful()) throw response.toApiException()
            response.cacheStudyFile()
        }
    }

    internal suspend fun readMemberPage(path: String, configure: HttpRequestBuilder.() -> Unit): HttpResponse =
        session.execute(allowRedirect = true) { token ->
            directClient.request(BASE_URL + path) {
                bearerAuth(token)
                configure()
            }
        }

    internal class PaymentPrompt(val message: String) {
        val answer = kotlinx.coroutines.CompletableDeferred<String?>()
    }

    private val pendingPayment = MutableStateFlow<PaymentPrompt?>(null)
    internal val paymentPrompt = pendingPayment.asStateFlow()

    internal suspend fun authorizedRequest(
        path: String,
        method: HttpMethod = HttpMethod.Get,
        retryBurst: Boolean = false,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse {
        val read = method == HttpMethod.Get
        val version = if (read) null else session.revision()
        // Both sends may refresh their access token, but must belong to the original login.
        suspend fun send(approval: String? = null) = session.execute(
            retryBurst = retryBurst && read,
            expectedVersion = version,
            allowChallenge = !read && approval == null,
        ) { token ->
            client.request(path) {
                this.method = method
                bearerAuth(token)
                configure()
                if (approval != null) header("X-Study-Payment-Code", approval)
            }
        }
        val response = send()
        if (response.status.value != 428 || read) return response
        val error = response.body<ErrorResponse>()
        if (error.code != "PAYMENT_APPROVAL" || error.message.isNullOrBlank()) throw response.toApiException()
        if (session.revision() != version) throw ApiException("로그인 세션이 변경되었습니다")
        val prompt = PaymentPrompt(error.message)
        if (!pendingPayment.compareAndSet(null, prompt)) throw ApiException("진행 중인 승인을 먼저 마쳐 주세요.")
        val code = try {
            kotlinx.coroutines.withTimeoutOrNull(300_000L) { prompt.answer.await() }
        } finally {
            pendingPayment.compareAndSet(prompt, null)
        }
        if (code == null) throw ApiException("거래 승인이 취소되었거나 만료됐습니다.", 400)
        return send(code)
    }
}
