package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.kwanwoo.app.LocalWindowsFrame
import com.kwanwoo.app.ui.chooseFiles
import com.kwanwoo.app.ui.saveDestination
import com.kwanwoo.app.ui.saveDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered

@Composable
internal actual fun rememberTransfers(
    upload: suspend (String, Long, Source) -> Unit,
    download: suspend (RoomFile, Sink) -> Unit,
    failure: (String) -> Unit,
): Transfers {
    val owner = LocalWindowsFrame.current
    val scope = rememberCoroutineScope()
    fun transfer(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure("파일을 전송하지 못했습니다. 크기와 형식, 만료 여부, 연결을 확인하세요.")
            }
        }
    }
    return Transfers(
        choose = {
            transfer {
                val file = owner.chooseFiles("보낼 파일 선택").singleOrNull() ?: return@transfer
                file.inputStream().asSource().buffered().use { upload(file.name, file.length(), it) }
            }
        },
        save = { item ->
            transfer {
                owner.saveDestination(item.name)?.saveDownload { temp ->
                    temp.outputStream().asSink().buffered().use { download(item, it) }
                }
            }
        },
    )
}
