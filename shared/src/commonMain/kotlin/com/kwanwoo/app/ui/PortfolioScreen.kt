package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.kwanwoo.app.data.StudyFile
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.decodeHtml
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.coroutines.launch

internal class Slide(val name: String, val heading: String, val lines: List<String>)

// The portfolio is published as static articles. Render only their text and headings.
internal fun portfolioSlides(html: String): List<Slide> {
    val articles = Regex("""<article\b[^>]*data-title="([^"]+)"[^>]*>([\s\S]*?)</article>""")
    val heading = Regex("""<h[12][^>]*>([\s\S]*?)</h[12]>""")
    val breaks = Regex("""</(?:p|li|h[1-6]|div|tr|dd|ul|section|figure|pre|article)>|<br\s*/?>""")
    val tags = Regex("<[^>]+>")
    fun clean(line: String) = line.replace(tags, " ").decodeHtml().replace(Regex("""\s+"""), " ").trim()
    return articles.findAll(html).map { match ->
        val name = match.groupValues[1].decodeHtml()
        val article = match.groupValues[2]
        val title = heading.find(article)?.groupValues?.get(1)?.let(::clean) ?: name
        val lines = article.replace(heading, "").split(breaks).map(::clean).filter(String::isNotBlank)
        Slide(name, title, lines)
    }.toList()
}

@Composable
internal fun DownloadButton(api: KwanwooApi, file: StudyFile, label: String, unauthorized: () -> Unit = {}) {
    val save = rememberFileSaver()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    TextButton({
        busy = true
        status = null
        scope.launch {
            try {
                save(api.downloadStudyFile(file)) { status = it; busy = false }
            } catch (e: Exception) {
                busy = false
                status = e.requestError("파일을 내려받지 못했습니다.", unauthorized)
            }
        }
    }, enabled = !busy) { Text(if (busy) "준비 중…" else label) }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
internal fun PortfolioScreen(api: KwanwooApi, back: () -> Unit, external: (String) -> Unit) {
    val panel = rememberPanel(api) {}
    FeaturePage("개발 포트폴리오", back, trailing = { DownloadButton(api, StudyFile.portfolioPdf, "PDF 저장") }) {
        panel.Load("portfolio", {
            portfolioSlides(publicRequest("/portfolio/", HttpMethod.Get) {}.bodyAsText()).ifEmpty {
                throw ApiException("포트폴리오 내용을 확인할 수 없습니다.")
            }
        }) { slides ->
            val pager = rememberPagerState { slides.size }
            val scope = rememberCoroutineScope()
            LinearProgressIndicator({ (pager.currentPage + 1f) / slides.size }, Modifier.fillMaxWidth())
            HorizontalPager(pager, Modifier.weight(1f)) { index ->
                val slide = slides[index]
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("${index + 1} / ${slides.size}   ·   ${slide.name}", color = MaterialTheme.colorScheme.primary)
                    Text(slide.heading, style = MaterialTheme.typography.headlineMedium)
                    slide.lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    if (index == 0) Action("운영 서비스 보기") { external(KwanwooApi.BASE_URL) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Action("이전", pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
                Action("처음으로") { scope.launch { pager.scrollToPage(0) } }
                Action("다음", pager.currentPage < slides.lastIndex) { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
            }
        }
    }
}
