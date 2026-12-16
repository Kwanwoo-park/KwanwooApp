package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.feature.chat.RECONNECT_DELAY_MS
import com.kwanwoo.app.feature.notification.NotificationReadEvent
import com.kwanwoo.app.feature.notification.isTodoReminder
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class NotificationStreamTest {
    @Test
    fun streamsChangesAndHonorsRetryAfter() = runBlocking {
        val authorization = AtomicReference<String?>()
        val rateLimited = AtomicBoolean(false)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/notification/stream") { exchange ->
            authorization.set(exchange.requestHeaders.getFirst("Authorization"))
            if (rateLimited.get()) {
                exchange.responseHeaders.set("Retry-After", "24")
                exchange.sendResponseHeaders(429, -1)
                exchange.close()
                return@createContext
            }
            exchange.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.bufferedWriter().use { writer ->
                writer.write("retry: 3000\nevent: connect\ndata: connected\n\n")
                writer.write("event: unrelated\ndata: ignored\n\n")
                writer.write("id: local-1\nevent: notification\ndata: ")
                writer.write("""{"id":17,"message":"할 일 마감 임박","readStatus":"UNREAD","notiGroup":"ADMIN","url":"/todo","registerTime":"2026-12-05T12:00:00.100"}""")
                writer.write("\n\nevent: notification-read\ndata: ")
                writer.write("""{"memberId":3,"notiGroup":"ADMIN","url":"/todo","readBefore":"2026-12-05T12:00:00.1"}""")
                writer.write("\n\n")
            }
        }
        server.start()
        val transport = HttpClient(OkHttp) {
            engine {
                config {
                    addInterceptor { chain ->
                        val request = chain.request()
                        val loopbackUrl = request.url.newBuilder()
                            .scheme("http").host("127.0.0.1").port(server.address.port).build()
                        chain.proceed(request.newBuilder().url(loopbackUrl).build())
                    }
                }
            }
        }
        val tokens = MemoryTokens(access = "local-access", refresh = null)
        try {
            val api = KwanwooApi(tokens, transport)
            var invalidations = 0
            val notifications = mutableListOf<RemoteNotification>()
            val reads = mutableListOf<NotificationReadEvent>()
            withTimeout(5_000) {
                api.watchNotifications(onNotification = notifications::add, onRead = reads::add) { invalidations++ }
            }
            assertEquals("Bearer local-access", authorization.get())
            assertEquals(3, invalidations)
            val notification = notifications.single()
            val read = reads.single()
            assertEquals("/todo", notification.url)
            assertTrue(notification.isTodoReminder())
            assertFalse(notification.copy(url = "https://example.invalid/todo").isTodoReminder())
            assertTrue(read.covers(notification))
            assertFalse(read.covers(notification.copy(updateTime = "2026-12-05T12:00:00.101")))
            assertFalse(read.covers(notification.copy(url = "/admin/report")))
            rateLimited.set(true)
            val failure = assertFailsWith<ApiException> {
                withTimeout(5_000) { api.watchNotifications { error("Unexpected event") } }
            }
            assertEquals(429, failure.statusCode)
            assertEquals(24_000L, failure.retryDelayMillis(RECONNECT_DELAY_MS))
        } finally {
            transport.close()
            server.stop(0)
        }
    }
}
