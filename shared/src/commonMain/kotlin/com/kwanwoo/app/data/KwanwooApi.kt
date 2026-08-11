package com.kwanwoo.app.data

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

class ApiException(message: String, val statusCode: Int? = null) : Exception(message)

class KwanwooApi(private val tokenStore: TokenStore) {
    companion object {
        const val BASE_URL = "https://www.kwanwoo.site"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    private val client: HttpClient = createPlatformHttpClient().config {
        install(ContentNegotiation) { json(json) }
        defaultRequest {
            url(BASE_URL)
            contentType(ContentType.Application.Json)
        }
    }

    suspend fun login(email: String, password: String): RemoteMember {
        val response = client.post("/api/mobile/auth/login") { setBody(LoginRequest(email.trim(), password)) }
        if (!response.status.isSuccessful()) throw response.toApiException()
        val login = response.body<LoginResponse>()
        tokenStore.save(AuthTokens(login.accessToken, login.refreshToken))
        return login.member
    }

    fun oauthStartUrl(provider: String): String = "$BASE_URL/api/mobile/auth/oauth/$provider"

    suspend fun exchangeOAuthCode(code: String): RemoteMember {
        val response = client.post("/api/mobile/auth/oauth/exchange") {
            setBody(OAuthExchangeRequest(code))
        }
        if (!response.status.isSuccessful()) throw response.toApiException()
        val login = response.body<LoginResponse>()
        tokenStore.save(AuthTokens(login.accessToken, login.refreshToken))
        return login.member
    }

    suspend fun logout() {
        val refreshToken = tokenStore.refreshToken()
        try {
            if (refreshToken != null) {
                client.post("/api/mobile/auth/logout") { setBody(RefreshRequest(refreshToken)) }
            }
        } finally {
            tokenStore.clear()
        }
    }

    suspend fun loadPosts(cursor: Int = 0, limit: Int = 20): BoardLoadResponse = authorizedGet(
        path = "/api/board/load",
        parameters = mapOf("cursor" to cursor.toString(), "limit" to limit.toString()),
    ).body()

    suspend fun loadMemberPosts(email: String, cursor: Int = 0, limit: Int = 100): BoardLoadResponse = authorizedGet(
        path = "/api/board/member/detail",
        parameters = mapOf(
            "email" to email,
            "cursor" to cursor.toString(),
            "limit" to limit.toString(),
        ),
    ).body()

    suspend fun loadComments(boardId: Int, limit: Int = 100): CommentListResponse {
        val comments = mutableListOf<RemoteComment>()
        var cursor = 0
        var response: CommentListResponse
        do {
            response = authorizedGet(
                path = "/api/comment/list",
                parameters = mapOf(
                    "id" to boardId.toString(),
                    "cursor" to cursor.toString(),
                    "limit" to limit.toString(),
                ),
            ).body()
            comments.addAll(response.list)
            val nextCursor = response.nextCursor - 1
            if (response.nextCursor == 0 || nextCursor <= cursor) break
            cursor = nextCursor
        } while (comments.size < response.totalCount)
        return response.copy(list = comments)
    }

    suspend fun addComment(boardId: Int, comments: String): Long =
        authorizedPost("/api/comment", CommentCreateRequest(boardId.toLong(), comments.trim()))
            .body<ResultResponse>().result

    suspend fun loadReplies(commentId: Long, limit: Int = 100): ReplyListResponse {
        val replies = mutableListOf<RemoteReply>()
        var cursor = 0
        var response: ReplyListResponse
        do {
            response = authorizedGet(
                path = "/api/reply/list",
                parameters = mapOf(
                    "id" to commentId.toString(),
                    "cursor" to cursor.toString(),
                    "limit" to limit.toString(),
                ),
            ).body()
            replies.addAll(response.list)
            val nextCursor = response.nextCursor - 1
            if (response.nextCursor == 0 || nextCursor <= cursor) break
            cursor = nextCursor
        } while (replies.size < response.totalCount)
        return response.copy(list = replies)
    }

    suspend fun addReply(commentId: Long, reply: String): Long =
        authorizedPost("/api/reply", ReplyCreateRequest(commentId, reply.trim()))
            .body<ResultResponse>().result

    suspend fun loadFavorites(boardId: Int, limit: Int = 100): FavoriteListResponse {
        val favorites = mutableListOf<RemoteFavorite>()
        var cursor = 0
        var response: FavoriteListResponse
        do {
            response = authorizedGet(
                path = "/api/favorite/list",
                parameters = mapOf(
                    "id" to boardId.toString(),
                    "cursor" to cursor.toString(),
                    "limit" to limit.toString(),
                ),
            ).body()
            favorites.addAll(response.list)
            val nextCursor = response.nextCursor - 1
            if (response.nextCursor == 0 || nextCursor <= cursor) break
            cursor = nextCursor
        } while (favorites.size < response.totalCount)
        return response.copy(list = favorites)
    }

    suspend fun searchMembers(name: String): List<RemoteMember> = authorizedGet(
        path = "/api/member/search",
        parameters = mapOf("name" to name),
    ).body<MemberSearchResponse>().list

    suspend fun loadAccounts(): AccountListResponse = authorizedGet("/api/account/list").body()

    suspend fun me(): RemoteMember = authorizedGet("/api/mobile/auth/me").body()

    suspend fun loadChatRooms(): List<RemoteChatRoom> =
        authorizedGet("/api/chat/rooms").body<ChatRoomListResponse>().list

    suspend fun loadChatMessages(roomId: String): List<RemoteChatMessage> = authorizedGet(
        path = "/api/chat/load",
        parameters = mapOf("roomId" to roomId, "cursor" to "0", "limit" to "100"),
    ).body<ChatMessageLoadResponse>().message

    suspend fun sendChatMessage(roomId: String, message: String) {
        authorizedPost("/api/chat/send", SendChatMessageRequest(message = message, roomId = roomId))
    }

    suspend fun loadNotifications(): List<RemoteNotification> =
        authorizedGet("/api/notification/load").body<NotificationListResponse>().list

    suspend fun markAllNotificationsRead() {
        executeWithRefresh { accessToken ->
            client.patch("/api/notification/mark-all-as-read") { bearerAuth(accessToken) }
        }
    }

    suspend fun markNotificationRead(id: Long) {
        executeWithRefresh { accessToken ->
            client.patch("/api/notification/mark-as-read") {
                bearerAuth(accessToken)
                parameter("id", id)
            }
        }
    }

    suspend fun writePost(content: String): Long {
        var response = authorizedPost("/api/board/write", WritePostRequest(content))
        if (!response.status.isSuccessful()) throw response.toApiException()
        return response.body<ResultResponse>().result
    }

    suspend fun likePost(id: Int) {
        executeWithRefresh { accessToken ->
            client.post("/api/favorite/like") {
                bearerAuth(accessToken)
                parameter("id", id)
            }
        }
    }

    suspend fun unlikePost(id: Int) {
        executeWithRefresh { accessToken ->
            client.delete("/api/favorite/delete") {
                bearerAuth(accessToken)
                parameter("id", id)
            }
        }
    }

    private suspend fun authorizedGet(path: String, parameters: Map<String, String> = emptyMap()) =
        executeWithRefresh { accessToken ->
            client.get(path) {
                bearerAuth(accessToken)
                parameters.forEach { (name, value) -> parameter(name, value) }
            }
        }

    private suspend inline fun <reified T> authorizedPost(path: String, body: T) =
        executeWithRefresh { accessToken ->
            client.post(path) {
                bearerAuth(accessToken)
                setBody(body)
            }
        }

    private suspend fun executeWithRefresh(request: suspend (String) -> io.ktor.client.statement.HttpResponse): io.ktor.client.statement.HttpResponse {
        val accessToken = tokenStore.accessToken() ?: throw ApiException("로그인이 필요합니다", 401)
        var response = request(accessToken)
        if (response.status == HttpStatusCode.Unauthorized && refreshTokens()) {
            response = request(tokenStore.accessToken() ?: throw ApiException("로그인이 만료되었습니다", 401))
        }
        if (response.status == HttpStatusCode.Unauthorized) tokenStore.clear()
        if (!response.status.isSuccessful()) throw response.toApiException()
        return response
    }

    private suspend fun refreshTokens(): Boolean {
        val refreshToken = tokenStore.refreshToken() ?: return false
        val response = client.post("/api/mobile/auth/refresh") { setBody(RefreshRequest(refreshToken)) }
        if (!response.status.isSuccessful()) {
            tokenStore.clear()
            return false
        }
        val refreshed = response.body<RefreshResponse>()
        tokenStore.save(AuthTokens(refreshed.accessToken, refreshed.refreshToken))
        return true
    }

    private suspend fun io.ktor.client.statement.HttpResponse.toApiException(): ApiException {
        val error = runCatching { body<ErrorResponse>() }.getOrNull()
        return ApiException(error?.message ?: "서버 요청에 실패했습니다", status.value)
    }

    private fun HttpStatusCode.isSuccessful(): Boolean = value in 200..299
}
