package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.*
import kotlin.time.Instant

@Composable
internal fun MaintenanceNotice(api: KwanwooApi, foreground: Boolean, memberId: Long?, unauthorized: () -> Unit) {
    val features by api.serverFeatures.collectAsState()
    if (MobileFeature.STUDIO.key !in features || memberId == null) return
    var plan by remember(memberId) { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(api, foreground, memberId) {
        if (!foreground) return@LaunchedEffect
        while (isActive) {
            try {
                plan = (api.studio("/maintenance") as? JsonObject)?.takeIf { it.str("end").isNotBlank() }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                plan = null
                when ((error as? ApiException)?.statusCode) {
                    401 -> { unauthorized(); break }
                    403, 404 -> break
                }
            }
            delay(60_000)
        }
    }
    plan?.let {
        val title = if (it.flag("active")) "점검 중" else "점검 예정"
        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
            Text("$title · ${it.str("message")}\n${it.str("start").shortDate()} ~ ${it.str("end").shortDate()} (한국)",
                Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal fun maintenancePayload(message: String, start: String, end: String): JsonObject? {
    fun local(value: String): String? {
        val time = value.trim().replace(' ', 'T')
        if (time.length != 16 || runCatching { Instant.parse("$time:00+09:00") }.isFailure) return null
        return time
    }
    val from = local(start) ?: return null
    val to = local(end) ?: return null
    if (from >= to || message.isBlank() || message.length > 200) return null
    return buildJsonObject {
        put("message", message.trim())
        put("start", from)
        put("end", to)
    }
}

@Composable
internal fun StudioPanel.MaintenanceEditor(plan: JsonObject?) {
    val scheduled = !plan?.str("end").isNullOrBlank()
    val active = plan?.flag("active") == true
    val path = "/admin/maintenance"
    var start by remember(plan) { mutableStateOf(plan?.str("start").orEmpty().shortDate()) }
    var end by remember(plan) { mutableStateOf(plan?.str("end").orEmpty().shortDate()) }
    var notice by remember(plan) { mutableStateOf(plan?.str("message").orEmpty()) }
    Tile(if (active) "점검 중" else if (scheduled) "예약된 점검" else "점검 예약") {
        Text("점검 중에는 일반 회원의 변경 요청과 채팅 전송이 중지됩니다. 한국 시간 기준입니다.")
        Input("시작 YYYY-MM-DD HH:mm", start) { start = it }
        Input("종료 YYYY-MM-DD HH:mm", end) { end = it }
        Input("안내문 (200자 이내)", notice) { notice = it.take(200) }
        val data = maintenancePayload(notice, start, end)
        ConfirmButton("점검 예약", "$start ~ $end 점검을 공지하고 쓰기를 중지할까요?", !busy && data != null) {
            change(path, data = requireNotNull(data))
        }
        if (scheduled) ConfirmButton(if (active) "점검 종료" else "예약 취소", "현재 점검 일정을 해제할까요?", !busy) {
            change(path, "DELETE")
        }
    }
}
