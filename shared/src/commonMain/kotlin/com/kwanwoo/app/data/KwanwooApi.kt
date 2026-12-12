package com.kwanwoo.app.data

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
import io.ktor.client.request.cookie
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

class ApiException(
    message: String, val statusCode: Int? = null, val code: String? = null, val retryAfterSeconds: Int? = null,
    val result: Long? = null,
) : Exception(message)

internal fun Exception.retryDelayMillis(default: Long): Long =
    maxOf(default, ((this as? ApiException)?.retryAfterSeconds ?: 0) * 1_000L)

class KwanwooApi(
    private val tokenStore: TokenStore,
    transport: HttpClient = createHttpClient(),
) {
    companion object {
        const val BASE_URL = "https://www.kwanwoo.site"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val sessionMutex = Mutex()
    private var sessionVersion = 0L
    internal var chatSendWindow = ChatSendWindow()
        private set
    private var chatLimitNotices: Boolean? = null
    private val featureMutex = Mutex()
    private var featureSnapshot: Set<String> = emptySet()
    private var featuresFetchedAt: TimeMark? = null

    private fun cacheFeatures(features: Set<String>) {
        featureSnapshot = features
        featuresFetchedAt = TimeSource.Monotonic.markNow()
    }

    private fun featuresExpired(): Boolean = featuresFetchedAt?.elapsedNow()?.let { it >= 5.minutes } ?: true

    internal suspend fun supports(feature: MobileFeature): Boolean = featureMutex.withLock {
        if (featuresExpired()) {
            // Older deployments already expose /me. A missing feature list selects their web routes.
            cacheFeatures(authorizedGet("/api/mobile/auth/me").body<RemoteMember>().features)
        }
        feature.key in featureSnapshot
    }

    internal suspend fun markUnsupported(feature: MobileFeature) = featureMutex.withLock {
        featureSnapshot = featureSnapshot - feature.key
    }

    private val client = transport.config {
        install(ContentNegotiation) { json(json) }
        install(WebSockets)
        install(SSE)
        defaultRequest {
            url(BASE_URL)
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

    suspend fun login(email: String, password: String): RemoteMember =
        startSession("/api/mobile/auth/login") { setBody(LoginRequest(email.trim(), password)) }

    fun oauthStartUrl(provider: String): String = "$BASE_URL/api/mobile/auth/oauth/$provider"

    suspend fun exchangeOAuthCode(code: String): RemoteMember =
        startSession("/api/mobile/auth/oauth/exchange") { setBody(OAuthExchangeRequest(code)) }

    suspend fun logout() {
        val refreshToken = sessionMutex.withLock {
            val token = tokenStore.refreshToken()
            sessionVersion++
            tokenStore.clear()
            token
        }
        if (refreshToken != null) {
            client.post("/api/mobile/auth/logout") { setBody(RefreshRequest(refreshToken)) }
        }
    }

    suspend fun loadPosts(cursor: Int = 0, limit: Int = 20): BoardLoadResponse = authorizedGet(
        path = "/api/board/load",
        parameters = mapOf("cursor" to cursor.toString(), "limit" to limit.toString()),
    ).body()

    internal suspend fun searchPosts(query: String, savedOnly: Boolean, cursor: Int): BoardLoadResponse =
        authorizedGet("/api/board/search", mapOf(
            "query" to query,
            "savedOnly" to savedOnly.toString(),
            "cursor" to cursor.toString(),
            "limit" to "10",
        )).body()

    suspend fun loadMemberPosts(email: String, cursor: Int = 0, limit: Int = 100): BoardLoadResponse = authorizedGet(
        path = "/api/board/member/detail",
        parameters = mapOf(
            "email" to email,
            "cursor" to cursor.toString(),
            "limit" to limit.toString(),
        ),
    ).body()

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

    suspend fun searchMembers(name: String): List<RemoteMember> = authorizedGet(
        path = "/api/member/search",
        parameters = mapOf("name" to name),
    ).body<MemberSearchResponse>().list

    suspend fun loadAccounts(): AccountListResponse = authorizedGet("/api/account/list").body()

    suspend fun me(): RemoteMember {
        val member = authorizedGet("/api/mobile/auth/me").body<RemoteMember>()
        featureMutex.withLock { if (featuresExpired()) cacheFeatures(member.features) }
        return member
    }

    suspend fun setProfileVisibility(isPublic: Boolean): String =
        authorizedRequest("/api/member/visibility", HttpMethod.Patch) {
            setBody(ProfileVisibility(if (isPublic) "PUBLIC" else "PRIVATE"))
        }.body<ProfileVisibility>().visibility

    suspend fun loadChatRooms(): List<RemoteChatRoom> =
        authorizedGet("/api/chat/rooms").body<ChatRoomListResponse>().list

    internal suspend fun checkChatText(text: String): String {
        val version = storedAuth().version
        val result = try {
            authorizedPost("/api/chat/message/check", mapOf("message" to text)).body<ResultResponse>()
        } catch (error: ApiException) {
            if (error.statusCode != 403) throw error
            when (error.result) {
                -1L, -2L -> return CENSORED_CHAT_TEXT
                -3L -> {
                    sessionMutex.withLock {
                        if (sessionVersion != version) throw ApiException("로그인 세션이 변경되었습니다")
                        sessionVersion++
                        tokenStore.clear()
                    }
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

    suspend fun likePost(id: Long) {
        authorizedRequest("/api/favorite/like", HttpMethod.Post) { parameter("id", id) }
    }

    suspend fun unlikePost(id: Long) {
        authorizedRequest("/api/favorite/delete", HttpMethod.Delete) { parameter("id", id) }
    }

    internal suspend fun withChatSocket(block: suspend DefaultClientWebSocketSession.() -> Unit) {
        val authorization = authForRequest()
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
        val authorization = authForRequest()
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

    internal suspend fun chatWebToken(roomId: String): String {
        // Verify room membership and give the embedded room the current access token only.
        loadRoomDetails(roomId)
        return storedAuth().token
    }

    internal suspend fun adminWebToken(): String {
        if (me().role != "ADMIN") throw ApiException("관리자만 열 수 있습니다", 403)
        return storedAuth().token
    }

    internal suspend fun openWebSession(): MemberWebSession {
        val initial = storedAuth()
        me()
        val authorized = storedAuth()
        if (initial.version != authorized.version) throw ApiException("로그인 세션이 변경되었습니다", 401)
        return MemberWebSession(authorized.token, authorized.version)
    }

    internal suspend fun renewWebSession(session: MemberWebSession): MemberWebSession {
        if (storedAuth().version != session.version) throw ApiException("로그인 세션이 변경되었습니다", 401)
        val renewed = refreshAuth(Authorization(session.token, session.version))
            ?: throw ApiException("기록을 저장하려면 다시 로그인해 주세요", 401)
        return MemberWebSession(renewed.token, renewed.version)
    }

    internal suspend fun downloadStudyFile(file: StudyFile): DownloadedStudyFile {
        val token = if (file.admin) adminWebToken() else null
        return directClient.prepareGet(BASE_URL + file.path) {
            token?.let { bearerAuth(it) }
        }.execute { response ->
            if (!response.status.isSuccessful()) throw response.toApiException()
            response.cacheStudyFile(file)
        }
    }

    internal suspend fun readMemberPage(path: String, configure: HttpRequestBuilder.() -> Unit): HttpResponse =
        executeWithRefresh(allowRedirect = true) { token ->
            directClient.request(BASE_URL + path) {
                bearerAuth(token)
                configure()
            }
        }

    internal suspend fun endSession(path: String, method: HttpMethod, configure: HttpRequestBuilder.() -> Unit = {}) {
        val endingVersion = storedAuth().version
        withContext(NonCancellable) {
            executeWithRefresh { accessToken ->
                val refreshToken = sessionMutex.withLock {
                    if (sessionVersion != endingVersion) throw ApiException("로그인 세션이 변경되었습니다")
                    tokenStore.refreshToken()
                }
                client.request(path) {
                    this.method = method
                    bearerAuth(accessToken)
                    // These web endpoints revoke the current session by its refresh cookie.
                    refreshToken?.let { cookie("refresh_token", it) }
                    configure()
                }
            }
            sessionMutex.withLock {
                if (sessionVersion == endingVersion) {
                    sessionVersion++
                    tokenStore.clear()
                }
            }
        }
    }

    internal suspend fun authorizedRequest(
        path: String,
        method: HttpMethod = HttpMethod.Get,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = executeWithRefresh { token ->
        client.request(path) {
            this.method = method
            bearerAuth(token)
            configure()
        }
    }

    private data class Authorization(val token: String, val version: Long)

    internal suspend fun sessionRevision(): Long = sessionMutex.withLock { sessionVersion }

    internal suspend fun inSession(version: Long, action: () -> Unit) = sessionMutex.withLock {
        val active = sessionVersion == version && tokenStore.hasSession()
        if (active) action()
        active
    }

    private suspend fun storedAuth(): Authorization = sessionMutex.withLock {
        val token = tokenStore.accessToken() ?: throw ApiException("로그인이 필요합니다", 401)
        Authorization(token, sessionVersion)
    }

    private suspend fun authForRequest(): Authorization {
        val authorization = storedAuth()
        val expiresAt = tokenExpirySeconds(authorization.token) ?: return authorization
        if (expiresAt > Clock.System.now().epochSeconds + 15) return authorization
        return refreshAuth(authorization) ?: throw ApiException("로그인이 필요합니다", 401)
    }

    private suspend fun startSession(path: String, configure: HttpRequestBuilder.() -> Unit): RemoteMember {
        val login = publicRequest(path, HttpMethod.Post, configure).body<LoginResponse>()
        sessionMutex.withLock {
            sessionVersion++
            chatSendWindow = ChatSendWindow()
            tokenStore.save(AuthTokens(login.accessToken, login.refreshToken))
        }
        featureMutex.withLock { cacheFeatures(login.member.features) }
        return login.member
    }

    private suspend fun executeWithRefresh(allowRedirect: Boolean = false, request: suspend (String) -> HttpResponse): HttpResponse {
        var authorization = authForRequest()
        var response = request(authorization.token)
        if (response.status == HttpStatusCode.Unauthorized) {
            val refreshed = refreshAuth(authorization)
            if (refreshed != null) {
                authorization = refreshed
                response = request(authorization.token)
            }
        }
        sessionMutex.withLock {
            if (sessionVersion != authorization.version) throw ApiException("로그인 세션이 변경되었습니다")
            if (response.status == HttpStatusCode.Unauthorized && tokenStore.accessToken() == authorization.token) {
                tokenStore.clear()
            }
        }
        if (!response.status.isSuccessful() && !(allowRedirect && response.status.value in 300..399)) throw response.toApiException()
        return response
    }

    private suspend fun refreshAuth(expired: Authorization): Authorization? = sessionMutex.withLock {
        if (sessionVersion != expired.version) throw ApiException("로그인 세션이 변경되었습니다")
        val current = tokenStore.accessToken() ?: return@withLock null
        if (current != expired.token) return@withLock Authorization(current, sessionVersion)
        val refreshToken = tokenStore.refreshToken() ?: return@withLock null

        // The server consumes the refresh token on success. Persist its replacement even if the screen closes.
        withContext(NonCancellable) {
            val response = client.post("/api/mobile/auth/refresh") { setBody(RefreshRequest(refreshToken)) }
            if (response.status == HttpStatusCode.Unauthorized) {
                tokenStore.clear()
                return@withContext null
            }
            if (!response.status.isSuccessful()) throw response.toApiException()
            val refreshed = response.body<RefreshResponse>()
            tokenStore.save(AuthTokens(refreshed.accessToken, refreshed.refreshToken))
            Authorization(refreshed.accessToken, sessionVersion)
        }
    }

    private suspend fun HttpResponse.toApiException(): ApiException {
        if (isLocalizedDenial(status.value, headers[HttpHeaders.ContentType], headers[HttpHeaders.ContentLanguage])) {
            val message = parseDenialHeading(bodyAsText()) ?: "서버 접속이 제한되었습니다"
            return ApiException(message, status.value)
        }
        val error = try {
            body<ErrorResponse>()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            null
        }
        val limit = requestLimitError(status.value, headers[HttpHeaders.RetryAfter])
        val message = error?.message?.takeIf { it.isNotBlank() } ?: limit?.message ?: "서버 요청에 실패했습니다"
        return ApiException(message, status.value, error?.code, limit?.retryAfterSeconds, (error?.result as? JsonPrimitive)?.longOrNull)
    }

    private fun HttpStatusCode.isSuccessful(): Boolean = value in 200..299
}

internal fun String.absoluteServerUrl(): String = when {
    isBlank() -> ""
    startsWith("http://") || startsWith("https://") -> this
    startsWith('/') -> KwanwooApi.BASE_URL + this
    else -> "${KwanwooApi.BASE_URL}/$this"
}
