package com.kwanwoo.app.feature.board

import com.kwanwoo.app.LockMode
import com.kwanwoo.app.needsLock
import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.guestAccessible
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.storage.*
import com.kwanwoo.app.data.*
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toUiDetail
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.serialization.json.*

class BoardPaymentsTest {
    @Test fun onlyConfirmedAccountAndExpectedPriceCanBeSubmitted() = runTest {
        var attempts = 0
        MockEngine { req ->
            assertEquals("/api/board/purchase", req.url.encodedPath)
            assertNotNull(req.headers[HttpHeaders.Authorization])
            if (req.method == HttpMethod.Get) {
                respond("""{"accounts":[{"account":"0042","name":"지갑","amount":5000},{"account":"12-34","name":"오류","amount":100}],"token":"form-value"}""",
                    headers = headersOf(
                        HttpHeaders.SetCookie to listOf("BOARD-PAYMENT-CSRF=cookie-value; Path=/api/board/purchase; Secure"),
                        HttpHeaders.ContentType to listOf("application/json"),
                    ))
            } else {
                assertEquals(HttpMethod.Post, req.method)
                attempts++
                assertEquals("form-value", req.headers["X-XSRF-TOKEN"])
                assertContains(req.headers[HttpHeaders.Cookie].orEmpty(), "BOARD-PAYMENT-CSRF=cookie-value")
                val body = Json.parseToJsonElement(req.body.toByteArray().decodeToString())
                assertEquals(Json.parseToJsonElement("""{"boardId":27,"account":"0042","expectedPrice":4600}"""), body)
                if (attempts == 1) respond("처리 중", HttpStatusCode.ServiceUnavailable)
                else respond("""{"result":10,"transactionId":100,"alreadyPurchased":true}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val api = engine.testApi()
            val checkout = api.checkout()
            assertEquals("0042", checkout.accounts.single().account)
            assertFailsWith<IllegalArgumentException> { api.purchaseBoard(checkout, 27, "123", 100) }
            assertFailsWith<IllegalArgumentException> { api.purchaseBoard(checkout, 27, "0042", 5001) }
            assertFailsWith<IllegalArgumentException> { api.purchaseBoard(checkout, 27, "0042", 0) }
            assertEquals(0, attempts)
            assertFailsWith<ApiException> { api.purchaseBoard(checkout, 27, "0042", 4600) }
            assertEquals(1, attempts)
            val duplicate = api.purchaseBoard(checkout, 27, "0042", 4600)
            assertEquals(100, duplicate.transactionId)
            assertTrue(duplicate.alreadyPurchased)
            assertEquals(2, attempts)
        }
    }

    @Test fun serverDetailUnlocksAllVisibleCopiesOnlyAfterRefreshingAndRestoresPurchasePage() = runTest {
        val locked = RemoteBoard(15, member = RemoteMember(8), price = 500, preview = "소개", locked = true)
        val photo = RemoteBoardImage("/api/boardImg/paid/15/9")
        val unlocked = locked.copy(content = "본문", img = listOf(photo), locked = false)
        var current = locked
        MockEngine { req ->
            val json = when (req.url.encodedPath) {
                "/api/board/load", "/api/board/member/detail" -> Json.encodeToString(BoardLoadResponse(10, listOf(locked)))
                "/api/board/detail" -> Json.encodeToString(BoardDetailResponse(current))
                else -> error("잠긴 글에서 예상하지 않은 요청")
            }
            respond(json, headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val nav = AppNavigation()
            val state = BoardState(api, nav, backgroundScope, {}, { e, _ -> throw e })
            state.loadFeed(false) {}
            state.selectProfile("profile@example.test")
            val profile = assertNotNull(state.myGallery)
            profile.load(api, assertNotNull(profile.pager.request)) {}
            nav.features.add(FeatureRoute.Purchases(3))
            nav.openPost(15)
            val page = assertNotNull(nav.postPage)
            state.loadDetail(page)
            state.openComments(15)
            assertNull(nav.postSheet)
            assertNull(state.setLiked(15, true))
            current = unlocked
            assertTrue(state.posts.single().locked)
            assertTrue(profile.pager.entries.single().locked)
            page.retry++
            state.loadDetail(page)
            val post = assertNotNull(page.detail).post
            assertEquals("본문", post.content)
            assertEquals(post, state.posts.single())
            assertEquals(post, profile.pager.entries.single())
            assertFalse(post.locked)
            nav.backFromPost()
            assertEquals(3, assertIs<FeatureRoute.Purchases>(nav.features.single()).page)
        }
    }

    @Test fun missingActionCookieBlocksPurchase() = runTest {
        MockEngine { respond("""{"accounts":[],"token":"incomplete"}""", headers = jsonHeaders) }.use { engine ->
            assertFailsWith<ApiException> { engine.testApi().checkout() }
        }
    }

    @Test fun lockedResponsesDoNotExposeContentOrPhotosAndPaidUrlsStayOnTheSameBoard() {
        val path = "/api/boardImg/paid/15/9"
        val author = RemoteMember(8)
        val board = RemoteBoard(15, "감춰진 글", author, listOf(RemoteBoardImage(path)), price = 1000,
            preview = "소개", photoCount = 3, locked = true)
        val preview = BoardDetailResponse(board).toUiDetail().post
        assertEquals("", preview.content)
        assertEquals("소개", preview.preview)
        assertEquals(3, preview.photoCount)
        assertEquals(1000, preview.price)
        assertTrue(preview.images.isEmpty())
        assertNull(preview.managementFor(author))
        val unlocked = BoardDetailResponse(board.copy(locked = false)).toUiDetail().post
        assertEquals("감춰진 글", unlocked.content)
        assertEquals(path, paidPhotoPath(15, unlocked.images.single()))
        assertEquals(path, paidPhotoPath(15, path))
        listOf("https://external.invalid$path", "//external.invalid$path", "$path?x=1", "$path/../1", "$path#x",
            "/api/boardImg/paid/15/0", "/api/boardImg/paid/5/9").forEach { assertNull(paidPhotoPath(15, it)) }
    }

    @Test fun draftsPreserveSaleTermsAndNeverStorePayoutAccount() = runTest {
        val store = MemoryDrafts(SystemTemporaryDirectory)
        val draft = BoardDraft(store, 42)
        val account = "001234567890"
        val terms = SaleTerms("1000000", "  소개  ")
        val sale = BoardSale(terms, account)
        assertFalse(terms.copy(price = "0").valid())
        assertFalse(terms.copy(price = "1000001").valid())
        assertFalse(terms.copy(preview = " ").valid())
        assertFalse(terms.copy(preview = "a".repeat(81)).valid())
        assertFailsWith<IllegalArgumentException> { BoardSale(terms, "00a5") }
        val photo = cachePhoto(Buffer().apply { write("GIF89a-test".encodeToByteArray()) }, SystemTemporaryDirectory)
        try {
            draft.updateSale(terms)
            val text = EditorText(content = "전체 글", visibility = BoardVisibility.PUBLIC)
            val id = draft.submissionId(text, "paid/" + PayoutSelection(account).revision)
            assertEquals(terms, BoardDraft(store, 42).sale)
            assertNull(BoardDraft(store, 43).sale)
            assertTrue(store.keys("").none { account in store.read(it).orEmpty() })
            MockEngine { req ->
                assertEquals("/api/board/write", req.url.encodedPath)
                val payload = req.body.toByteArray().decodeToString()
                listOf("price", "1000000", "preview", "소개", "payoutAccount", account, id, "publishAt")
                    .forEach { assertContains(payload, it) }
                respond("""{"result":17}""", headers = jsonHeaders)
            }.use { engine ->
                assertEquals(17, engine.testApi().writePost(text.content, text.visibility, listOf(photo),
                    id, at = "2030-01-01T12:00", sale = sale))
            }
            draft.updateSale(null)
            assertNull(BoardDraft(store, 42).sale)
        } finally {
            photo.discard()
        }
    }

    @Test fun privatePurchaseHistoryLinksAndPagingUseOnlyValidatedRows() = runTest {
        val page = assertIs<FeatureRoute.Purchases>(studyFeature("/board/purchases?page=2", false))
        assertEquals(2, page.page)
        assertNull(studyFeature("/board/purchases?page=-1", false))
        assertFalse(page.guestAccessible())
        assertTrue(needsLock(LockMode.ACCOUNT, Screen.Feed, page))
        assertTrue(needsLock(LockMode.PRIVATE, Screen.PostDetail, FeatureRoute.BoardPayment(15)))
        assertTrue(needsLock(LockMode.ACCOUNT, Screen.Write, FeatureRoute.BoardPayment()))
        val html = """
            <a class="post-paywall" href="/board/view?id=31">
              <span class="small">A &amp; B · 2026.12.20 12:34</span>
              <strong>&lt;읽기&gt;</strong>
              <span class="post-price">1,000원 · 다시 읽기 →</span>
            </a>
            <a href="/board/view?id=56">다른 링크</a>
            <a href="/board/purchases?page=3">다음</a>
        """.trimIndent()
        MockEngine { req ->
            assertEquals("/board/purchases", req.url.encodedPath)
            assertEquals("2", req.url.parameters["page"])
            respond(html)
        }.use { engine ->
            val history = engine.testApi().purchasedBoards(2)
            assertTrue(history.hasNext)
            assertEquals(PurchasedPost(31, "A & B · 2026.12.20 12:34", "<읽기>", "1,000원"), history.posts.single())
        }
        assertFalse(purchasedPage("표시할 구매 기록이 없어요.", 0).hasNext)
        assertFailsWith<ApiException> { purchasedPage("로그인", 0) }
    }
}
