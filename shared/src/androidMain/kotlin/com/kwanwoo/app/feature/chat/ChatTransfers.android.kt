package com.kwanwoo.app.feature.chat

import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import kotlinx.io.*

internal actual val chatPlatform = "ANDROID"
internal actual val chatOS get() = Build.VERSION.RELEASE ?: ""

@Composable internal actual fun rememberTransfers(
    upload: suspend (String, Long, Source) -> Unit,
    download: suspend (RoomFile, Sink) -> Unit,
    failure: (String) -> Unit,
): Transfers {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<RoomFile?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val (name, size) = withContext(Dispatchers.IO) {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                        check(it.moveToFirst())
                        it.getString(0) to it.getLong(1)
                    } ?: error("File unavailable")
                }
                resolver.openInputStream(uri)!!.asSource().buffered().use { upload(name, size, it) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure("전송 실패 · 파일 크기, 형식과 연결을 확인하세요.") }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val target = pending
        pending = null
        if (uri != null && target != null) scope.launch {
            try {
                resolver.openOutputStream(uri, "wt")!!.asSink().buffered().use { download(target, it) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure("파일을 저장하지 못했습니다. 만료 여부와 연결을 확인하세요.") }
        }
    }
    return Transfers({ open.launch(arrayOf("*/*")) }, { pending = it; save.launch(it.name) })
}

@Composable internal actual fun ApplyChatBadge(count: Int?) {
    val context = LocalContext.current
    LaunchedEffect(count) {
        if (count != 0) return@LaunchedEffect
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.category == android.app.Notification.CATEGORY_MESSAGE }
            .forEach { manager.cancel(it.tag, it.id) }
    }
}
