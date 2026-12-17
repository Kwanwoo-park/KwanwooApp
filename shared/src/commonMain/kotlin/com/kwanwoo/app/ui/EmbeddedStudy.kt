package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.core.network.safeHttpLink
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.core.network.studyUrl
import com.kwanwoo.app.core.session.SessionToken
import com.kwanwoo.app.core.session.webRenewalDelayMs
import com.kwanwoo.app.data.DownloadedStudyFile
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.StudyFile
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.design.LocalDarkTheme
import io.ktor.http.Url
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class SitePrompt(
    val message: String,
    val confirm: (String) -> Unit,
    val cancel: () -> Unit,
    val initialText: String? = null,
    val canCancel: Boolean = false,
)

internal class SiteCallbacks(
    val onLoading: (Boolean) -> Unit,
    val onError: (String) -> Unit,
    val onPrompt: (SitePrompt) -> Unit,
    val onDownload: (StudyFile) -> Unit,
    val onLogin: () -> Unit,
    val onExternal: (String) -> Unit,
    val onBack: () -> Unit,
    val onRooftop: () -> Unit,
    val onBoardHome: () -> Unit,
    val onNavigate: (Url) -> Boolean = { true },
    val onSessionError: (String) -> Unit = onError,
    val onLimited: (ApiException) -> Unit = { onError(it.message.orEmpty()) },
    val onOrganizerLink: (String) -> Unit = {},
    val darkTheme: Boolean = false,
) {
    fun themeScript(): String = """
        document.body?.classList.toggle('dark-mode', $darkTheme);
        window.dispatchEvent(new CustomEvent('kwanwoo-theme', {detail: $darkTheme}));
    """.trimIndent()

    fun permitsPage(page: EmbeddedPage, url: String, userInitiated: Boolean): Boolean {
        val local = studyUrl(url)
        val path = local?.encodedPath
        if ((page == EmbeddedPage.GAMES || page == EmbeddedPage.ADMIN) && path == EmbeddedPage.ROOFTOP.path) {
            onRooftop()
            return false
        }
        if (page in setOf(EmbeddedPage.ROOFTOP, EmbeddedPage.ORGANIZER) && path == "/board/main") {
            onBoardHome()
            return false
        }
        if (page == EmbeddedPage.GAMES && path == "/") {
            onBack()
            return false
        }
        if (path == "/member/login") {
            onLogin()
            return false
        }
        val file = StudyFile.fromUrl(url, page)
        if (file != null) {
            onDownload(file)
            return false
        }
        if (page == EmbeddedPage.ORGANIZER && local != null && path in setOf("/chat/chatRoom", "/board/view", "/todo")) {
            onOrganizerLink(url)
            return false
        }
        if (local != null && page.permits(url)) return onNavigate(local)
        if (userInitiated) safeHttpLink(url)?.let(onExternal)
        return false
    }
}

internal fun upgradeStudyUrl(url: String): String =
    if (url.startsWith("http://", ignoreCase = true)) secureStudyUrl(url)?.toString() ?: url else url

internal const val dispatchPageHide = "window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: false }));"

internal val savePdfScript = """
    (() => {
        const button = document.getElementById('savePdfBtn');
        if (!button || button.dataset.appDownload) return;
        button.dataset.appDownload = 'true';
        button.addEventListener('click', event => {
            event.preventDefault();
            event.stopImmediatePropagation();
            window.location.assign('${StudyFile.portfolioPdf.path}');
        }, true);
    })();
""".trimIndent()

internal val retryRankingScript = """
    (() => {
        const retry = document.getElementById('game-ranking-retry');
        if (retry && !retry.hidden) retry.click();
    })();
""".trimIndent()

@Composable
internal fun EmbeddedStudyScreen(
    api: KwanwooApi,
    route: FeatureRoute.Web,
    onBack: () -> Unit,
    openExternal: (String) -> Unit,
    onUnauthorized: () -> Unit,
    onVideo: (FeatureRoute.Web) -> Unit,
    onRooftop: () -> Unit,
    onBoardHome: () -> Unit,
    signedIn: Boolean = false,
    onOrganizerLink: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val save = rememberFileSaver()
    val page = route.page
    var revision by remember(route) { mutableIntStateOf(0) }
    val path = remember(route, revision) { route.path }
    val requiresSession = page.authenticated || (page == EmbeddedPage.GAMES && signedIn)
    var pageToken by remember(page, revision) { mutableStateOf<String?>(null) }
    var webSession by remember(page, requiresSession, revision) { mutableStateOf<SessionToken?>(null) }
    val token = webSession?.token ?: pageToken
    var renewing by remember(page, requiresSession, revision) { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var pageFailed by remember(page, path, revision) { mutableStateOf(false) }
    var limit by remember(page, path, revision) { mutableStateOf<ApiException?>(null) }
    val canRetry = canRetryRequest(limit)
    var failure by remember { mutableStateOf<String?>(null) }
    var downloadStatus by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<SitePrompt?>(null) }
    LaunchedEffect(api, page, requiresSession, revision) {
        failure = null
        loading = true
        if (requiresSession) {
            try {
                if (page == EmbeddedPage.ADMIN) pageToken = api.adminWebToken()
                else webSession = api.openWebSession()
            } catch (exception: Exception) {
                limit = exception as? ApiException
                failure = exception.requestError("로그인 세션을 준비하지 못했습니다", onUnauthorized)
                loading = false
            }
        }
    }
    suspend fun renewSession(session: SessionToken): Long? {
        if (webSession !== session) return null
        if (renewing) return 30_000L
        renewing = true
        return try {
            webSession = api.renewWebSession(session)
            failure = null
            null
        } catch (exception: Exception) {
            limit = exception as? ApiException
            failure = exception.requestError("로그인 세션을 갱신하지 못했습니다") {}
            if (exception is ApiException && exception.statusCode in setOf(401, 403)) null else exception.retryDelayMillis(30_000)
        } finally {
            renewing = false
        }
    }

    val activeSession = webSession.takeUnless { pageFailed }
    LaunchedEffect(api, activeSession) {
        val session = activeSession ?: return@LaunchedEffect
        delay(webRenewalDelayMs(session.token, Clock.System.now().epochSeconds))
        while (webSession === session) {
            val retryIn = renewSession(session) ?: break
            delay(retryIn)
        }
    }

    fun reconnect() {
        if (!canRetry) return
        val session = webSession
        if (page == EmbeddedPage.GAMES && session != null && !pageFailed) scope.launch { renewSession(session) }
        else revision++
    }

    fun goBack() {
        if (route.backToList()) revision++ else onBack()
    }

    DisposableEffect(Unit) { onDispose { prompt?.cancel() } }
    fun download(file: StudyFile) {
        if (downloading) return
        downloading = true
        downloadStatus = "파일을 내려받는 중…"
        scope.launch {
            try {
                save(api.downloadStudyFile(file)) { result ->
                    downloadStatus = result
                    downloading = false
                }
            } catch (exception: Exception) {
                downloadStatus = exception.requestError("파일을 내려받지 못했습니다", onUnauthorized)
                downloading = false
            }
        }
    }
    val callbacks = SiteCallbacks(
        darkTheme = LocalDarkTheme.current,
        onLoading = { loading = it; if (it) failure = null },
        onError = { failure = it; loading = false; pageFailed = true },
        onPrompt = { next -> prompt?.cancel(); prompt = next },
        onDownload = ::download,
        onLogin = {
            if (page == EmbeddedPage.SIGN_UP || (page == EmbeddedPage.GAMES && !signedIn)) onBack()
            else {
                failure = "로그인 세션을 다시 연결해 주세요"
                loading = false
                pageFailed = true
            }
        },
        onExternal = openExternal,
        onBack = onBack,
        onRooftop = onRooftop,
        onBoardHome = onBoardHome,
        onNavigate = { route.follow(it, onVideo) },
        onOrganizerLink = onOrganizerLink,
        onSessionError = { failure = it },
        onLimited = { error ->
            limit = error
            failure = error.message
            loading = false
            pageFailed = true
        },
    )
    FeaturePage(page.title, ::goBack, trailing = {
        if (page == EmbeddedPage.PORTFOLIO) {
            TextButton(enabled = !downloading, onClick = { download(StudyFile.portfolioPdf) }) { Text("PDF 저장") }
        }
        TextButton(enabled = !downloading && !renewing && canRetry, onClick = ::reconnect) { Text("다시 연결") }
    }) {
        if (loading || downloading || renewing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failure != null || downloadStatus != null) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FeatureError(failure, if (canRetry) ::reconnect else null)
                downloadStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (!pageFailed && (!requiresSession || token != null)) key(page, path, requiresSession, revision) {
            EmbeddedStudyContent(page, KwanwooApi.BASE_URL + path, token, callbacks, Modifier.fillMaxSize())
        }
    }
    prompt?.let { request ->
        var input by remember(request) { mutableStateOf(request.initialText.orEmpty()) }
        fun cancel() {
            prompt = null
            request.cancel()
        }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(page.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(request.message)
                    if (request.initialText != null) FeatureField(input, { input = it }, "입력", 2000)
                }
            },
            confirmButton = { TextButton(onClick = { prompt = null; request.confirm(input) }) { Text("확인") } },
            dismissButton = if (request.canCancel) ({ TextButton(onClick = ::cancel) { Text("취소") } }) else null,
        )
    }
}

@Composable
internal expect fun EmbeddedStudyContent(
    page: EmbeddedPage, address: String, token: String?, callbacks: SiteCallbacks, modifier: Modifier,
)

@Composable
internal expect fun rememberFileSaver(): (DownloadedStudyFile, (String?) -> Unit) -> Unit

@Composable
internal fun PublicDemoScreen(onBack: () -> Unit) {
    var comments by remember { mutableStateOf(false) }
    FeaturePage("가입 없이 체험하기", onBack) {
        FeatureForm {
            Text("가상 데이터로 보는 독서 모임", style = MaterialTheme.typography.titleLarge)
            Text("피드", style = MaterialTheme.typography.titleMedium)
            Text("하늘 · 이번 주말에 같이 책 읽을 분?")
            TextButton(onClick = { comments = !comments }) { Text(if (comments) "댓글 접기" else "예시 댓글 보기") }
            if (comments) Text("다온 · 좋아요! 토요일 오후는 어때요?")
            Text("채팅", style = MaterialTheme.typography.titleMedium)
            Text("하늘 · 토요일 오후에 만나요. 읽을 책은 각자 하나씩 골라 와요!")
            Text("다온 · 좋아요. 오늘 저녁에 책을 골라 둘게요.")
            Text("나만의 할 일", style = MaterialTheme.typography.titleMedium)
            Text("미완료 · 읽을 책 고르기")
            Text("완료 · 모임 시간 확인하기")
        }
    }
}
