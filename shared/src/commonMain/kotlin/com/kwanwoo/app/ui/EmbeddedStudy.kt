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
import com.kwanwoo.app.data.DownloadedStudyFile
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.StudyFile
import com.kwanwoo.app.data.safeHttpLink
import com.kwanwoo.app.data.secureStudyUrl
import com.kwanwoo.app.data.studyUrl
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
) {
    fun permitsPage(page: EmbeddedPage, url: String, userInitiated: Boolean): Boolean {
        if (studyUrl(url)?.encodedPath == "/member/login") {
            onLogin()
            return false
        }
        val file = StudyFile.fromUrl(url, page)
        if (file != null) {
            onDownload(file)
            return false
        }
        if (page.permits(url)) return true
        if (userInitiated) safeHttpLink(url)?.let(onExternal)
        return false
    }
}

internal fun embeddedNavigationUrl(url: String): String =
    if (url.startsWith("http://", ignoreCase = true)) secureStudyUrl(url)?.toString() ?: url else url

internal val portfolioSaveScript = """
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

@Composable
internal fun EmbeddedStudyScreen(
    api: KwanwooApi,
    page: EmbeddedPage,
    path: String = page.path,
    onBack: () -> Unit,
    openExternal: (String) -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val save = rememberStudyFileSaver()
    var token by remember(page) { mutableStateOf<String?>(null) }
    var revision by remember(page, path) { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var downloadStatus by remember { mutableStateOf<String?>(null) }
    var downloadInProgress by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<SitePrompt?>(null) }
    LaunchedEffect(api, page, revision) {
        failure = null
        loading = true
        if (page.authenticated) {
            token = null
            try {
                token = api.administratorWebAccessToken()
            } catch (exception: Exception) {
                failure = exception.requestError("관리자 세션을 준비하지 못했습니다", onUnauthorized)
                loading = false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { prompt?.cancel() } }
    fun download(file: StudyFile) {
        if (downloadInProgress) return
        downloadInProgress = true
        downloadStatus = "파일을 내려받는 중…"
        scope.launch {
            try {
                save(api.downloadStudyFile(file)) { result ->
                    downloadStatus = result
                    downloadInProgress = false
                }
            } catch (exception: Exception) {
                downloadStatus = exception.requestError("파일을 내려받지 못했습니다", onUnauthorized)
                downloadInProgress = false
            }
        }
    }
    val callbacks = SiteCallbacks(
        onLoading = { loading = it; if (it) failure = null },
        onError = { failure = it; loading = false },
        onPrompt = { next -> prompt?.cancel(); prompt = next },
        onDownload = ::download,
        onLogin = {
            if (page == EmbeddedPage.SIGN_UP) onBack()
            else {
                failure = "로그인 세션을 다시 연결해 주세요"
                loading = false
            }
        },
        onExternal = openExternal,
    )
    FeaturePage(page.title, onBack, trailing = {
        if (page == EmbeddedPage.PORTFOLIO) {
            TextButton(enabled = !downloadInProgress, onClick = { download(StudyFile.portfolioPdf) }) { Text("PDF 저장") }
        }
        TextButton(enabled = !downloadInProgress, onClick = { revision++ }) { Text("다시 연결") }
    }) {
        if (loading || downloadInProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failure != null || downloadStatus != null) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FeatureError(failure) { revision++ }
                downloadStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (!page.authenticated || token != null) key(page, path, revision) {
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
internal expect fun rememberStudyFileSaver(): (DownloadedStudyFile, (String?) -> Unit) -> Unit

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
