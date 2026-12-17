package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.studyUrl
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

internal enum class EmbeddedPage(val title: String, val path: String, val authenticated: Boolean = false) {
    SIGN_UP("회원가입", "/member/register"),
    PORTFOLIO("개발 포트폴리오", "/portfolio/"),
    GAMES("미니게임", "/games"),
    ORGANIZER("일정과 보관함", "/organizer", authenticated = true),
    ROOFTOP("옥상 놀이터", "/playground", authenticated = true),
    RECOMMENDATION("관리자의 추천", "/recommendation", authenticated = true),
    ADMIN("서비스 관리", "/admin/administrator", authenticated = true);

    val isGame: Boolean get() = this == GAMES || this == ROOFTOP

    fun permits(url: String): Boolean {
        val path = studyUrl(url)?.encodedPath ?: return false
        return when (this) {
            SIGN_UP -> path == "/member/register" || path.startsWith("/member/register/")
            PORTFOLIO -> path == "/portfolio" || path.startsWith("/portfolio/")
            ORGANIZER, GAMES, ROOFTOP, RECOMMENDATION -> path == this.path
            ADMIN -> path == "/admin" || path.startsWith("/admin/") ||
                path in setOf("/board/all", "/board/main", "/board/search", "/board/view", "/comment", "/chat/chatList", "/chat/chatRoom",
                    "/member/detail", "/member/search", "/member/search/detail", "/memos", "/portfolio", "/portfolio/", RECOMMENDATION.path)
        }
    }
}

internal class StudyFile private constructor(val path: String, val fallbackName: String, val admin: Boolean) {
    companion object {
        val portfolioPdf = StudyFile("/api/portfolio/pdf", "study-portfolio.pdf", false)

        fun fromUrl(url: String, page: EmbeddedPage): StudyFile? {
            val path = studyUrl(url)?.encodedPath ?: return null
            return when {
                path == portfolioPdf.path && page in setOf(EmbeddedPage.PORTFOLIO, EmbeddedPage.ADMIN) -> portfolioPdf
                page == EmbeddedPage.ADMIN && path.matches(Regex("/api/admin/files/[a-zA-Z0-9_-]{1,128}/download")) ->
                    StudyFile(path, "study-file", true)
                else -> null
            }
        }
    }
}

internal data class DownloadedStudyFile(val localPath: Path, val directory: Path, val name: String) {
    fun discard() {
        runCatching {
            SystemFileSystem.delete(localPath, mustExist = false)
            SystemFileSystem.delete(directory, mustExist = false)
        }
    }
}

internal fun safeDownloadName(name: String?, fallback: String): String = name.orEmpty()
    .substringAfterLast('/').substringAfterLast('\\').filterNot(Char::isISOControl).trim().take(160)
    .takeIf { it.isNotBlank() && it != "." && it != ".." } ?: fallback

internal suspend fun HttpResponse.cacheStudyFile(file: StudyFile): DownloadedStudyFile = withContext(Dispatchers.Default) {
    val suggestedName = headers[HttpHeaders.ContentDisposition]?.let {
        runCatching { ContentDisposition.parse(it).parameter(ContentDisposition.Parameters.FileName) }.getOrNull()
    }
    val name = safeDownloadName(suggestedName, file.fallbackName)
    val directory = Path(SystemTemporaryDirectory, "study-download-" + Uuid.random())
    val downloaded = DownloadedStudyFile(Path(directory, name), directory, name)
    try {
        SystemFileSystem.createDirectories(directory)
        val input = bodyAsChannel()
        val buffer = ByteArray(16_384)
        SystemFileSystem.sink(downloaded.localPath).buffered().use { output ->
            while (true) {
                val count = input.readAvailable(buffer, 0, buffer.size)
                if (count < 0) break
                output.write(buffer, endIndex = count)
            }
        }
        downloaded
    } catch (error: Exception) {
        downloaded.discard()
        throw error
    }
}
