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

internal enum class FileArea { PORTFOLIO, ADMIN }

internal class StudyFile private constructor(val path: String, val fallbackName: String, val admin: Boolean) {
    companion object {
        val portfolioPdf = StudyFile("/api/portfolio/pdf", "study-portfolio.pdf", false)

        fun fromUrl(url: String, page: FileArea): StudyFile? {
            val path = studyUrl(url)?.encodedPath ?: return null
            return when {
                path == portfolioPdf.path -> portfolioPdf
                page == FileArea.ADMIN && path.matches(Regex("/api/admin/files/[a-zA-Z0-9_-]{1,128}/download")) ->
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
