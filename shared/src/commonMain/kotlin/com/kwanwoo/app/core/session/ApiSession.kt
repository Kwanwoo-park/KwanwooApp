package com.kwanwoo.app.core.session

import com.kwanwoo.app.core.navigation.traceFormat
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.isSuccessful
import com.kwanwoo.app.core.network.toApiException
import com.kwanwoo.app.data.AuthTokens
import com.kwanwoo.app.data.LoginResponse
import com.kwanwoo.app.data.RefreshRequest
import com.kwanwoo.app.data.RefreshResponse
import com.kwanwoo.app.data.TokenStore
import com.kwanwoo.app.feature.chat.ChatSendWindow
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.cookie
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class RequestFailure(val status: Int, val traceId: String?, val at: Long = Clock.System.now().epochSeconds) {
    fun isRecent(now: Long = Clock.System.now().epochSeconds) = now - at in 0L until 86_400L
    val description get() = listOfNotNull("HTTP $status", traceId).joinToString(" · ")
}

// Only this class rotates tokens. A request that started under one login must never
// retry with credentials from another account.
internal class ApiSession(
    private val tokenStore: TokenStore,
    private val client: HttpClient,
) {
    private val mutex = Mutex()
    private var version = 0L
    var chatSendWindow = ChatSendWindow()
        private set

    suspend fun start(login: LoginResponse) = mutex.withLock {
        recentFailure = null
        version++
        chatSendWindow = ChatSendWindow()
        tokenStore.save(AuthTokens(login.accessToken, login.refreshToken))
    }

    suspend fun logout() {
        val refreshToken = mutex.withLock {
            val token = tokenStore.refreshToken()
            clear()
            token
        }
        if (refreshToken != null) {
            client.post("/api/mobile/auth/logout") { setBody(RefreshRequest(refreshToken)) }
        }
    }

    private fun clear() {
        recentFailure = null
        version++
        tokenStore.clear()
    }

    suspend fun revoke(expectedVersion: Long) = mutex.withLock {
        checkVersion(expectedVersion)
        clear()
    }

    private fun checkVersion(expected: Long) {
        if (version != expected) throw ApiException("로그인 세션이 변경되었습니다")
    }

    suspend fun revision(): Long = mutex.withLock { version }

    var recentFailure: RequestFailure? = null
        private set

    suspend fun inSession(expected: Long, action: () -> Unit) = mutex.withLock {
        val active = version == expected && tokenStore.hasSession()
        if (active) action()
        active
    }

    suspend fun current(): SessionToken = mutex.withLock {
        val token = tokenStore.accessToken() ?: throw ApiException("로그인이 필요합니다", 401)
        SessionToken(token, version)
    }

    suspend fun validToken(): SessionToken {
        val auth = current()
        val expiresAt = tokenExpirySeconds(auth.token) ?: return auth
        if (expiresAt > Clock.System.now().epochSeconds + 15) return auth
        return refresh(auth) ?: throw ApiException("로그인이 필요합니다", 401)
    }

    suspend fun endSession(path: String, method: HttpMethod, configure: HttpRequestBuilder.() -> Unit) {
        val endingVersion = current().version
        withContext(NonCancellable) {
            execute { accessToken ->
                val refreshToken = mutex.withLock {
                    checkVersion(endingVersion)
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
            mutex.withLock {
                if (version == endingVersion) clear()
            }
        }
    }

    suspend fun execute(
        allowRedirect: Boolean = false,
        retryBurst: Boolean = false,
        expectedVersion: Long? = null,
        allowChallenge: Boolean = false,
        request: suspend (String) -> HttpResponse,
    ): HttpResponse {
        var auth = validToken()
        if (expectedVersion != null && expectedVersion != auth.version) throw ApiException("로그인 세션이 변경되었습니다")
        var canRetry = retryBurst
        suspend fun send(): HttpResponse {
            val response = request(auth.token)
            if (!canRetry || response.status != HttpStatusCode.TooManyRequests ||
                response.headers[HttpHeaders.RetryAfter] != "1") return response

            // The web reader retries this short limit once, even if the access token needs refreshing.
            canRetry = false
            delay(1_000)
            mutex.withLock { checkVersion(auth.version) }
            return request(auth.token)
        }

        var response = send()
        if (response.status == HttpStatusCode.Unauthorized) {
            val refreshed = refresh(auth)
            if (refreshed != null) {
                auth = refreshed
                response = send()
            }
        }
        mutex.withLock {
            checkVersion(auth.version)
            if (response.status == HttpStatusCode.Unauthorized && tokenStore.accessToken() == auth.token) {
                tokenStore.clear()
            }
        }
        if (allowChallenge && response.status.value == 428) return response
        val redirect = allowRedirect && response.status.value in 300..399
        if (!response.status.isSuccessful() && !redirect) {
            val trace = response.headers["X-Study-Request"]?.takeIf(traceFormat::matches)
            inSession(auth.version) { recentFailure = RequestFailure(response.status.value, trace) }
            throw response.toApiException()
        }
        return response
    }

    private suspend fun refresh(expired: SessionToken): SessionToken? = mutex.withLock {
        checkVersion(expired.version)
        val current = tokenStore.accessToken() ?: return@withLock null
        if (current != expired.token) return@withLock SessionToken(current, version)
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
            SessionToken(refreshed.accessToken, version)
        }
    }
}
