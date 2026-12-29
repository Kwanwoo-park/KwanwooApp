package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.koreanTime
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.navigation.traceFormat
import kotlinx.serialization.json.*
import kotlin.math.roundToInt
import kotlin.time.Instant

private val queueLabels = mapOf("CHAT" to "예약 메시지", "POST" to "예약 글", "MEETING" to "약속 알림",
    "RSVP" to "미응답 알림", "TASK" to "그룹 기한 알림", "TODO" to "개인 알림")

@Composable
internal fun StudioPanel.WorkReview() {
    Load("/admin/review") { result ->
        val data = result.jsonObject
        val waiting = data.list("waiting")
        var selectedKind by remember { mutableStateOf("") }
        var selectedState by remember { mutableStateOf("전체") }
        val items = waiting.filter {
            (selectedKind.isEmpty() || it.str("kind") == selectedKind) &&
                (selectedState == "전체" || it.flag("failed") == (selectedState == "실패"))
        }
        Tile("대기 · 실패 항목") {
            Strip {
                FilterChip(selectedKind.isEmpty(), { selectedKind = "" }, { Text("전체 유형") })
                queueLabels.forEach { (kind, label) ->
                    FilterChip(selectedKind == kind, { selectedKind = kind }, { Text(label) })
                }
            }
            Strip {
                listOf("전체", "실패", "대기").forEach { state ->
                    FilterChip(selectedState == state, { selectedState = state }, { Text(state) })
                }
            }
            if (items.isEmpty()) Text("해당하는 항목이 없어요.")
            else Text("전체 ${waiting.size}건 중 ${items.size}건 · 최장 대기 ${items.maxOf { it.num("seconds") }}초")
            for (item in items) key(item.str("kind"), item.str("id")) {
                val kind = item.str("kind")
                val id = item.str("id")
                val label = queueLabels[kind] ?: kind
                val state = if (item.flag("failed")) "실패" else "대기"
                Text("$label · $id · $state ${item.num("seconds")}초")
                Text(item.str("due").shortDate())
                ConfirmButton("재시도", "$label $id 한 건을 지금 재시도할까요?", !busy) {
                    change("/admin/review/${kind.encoded()}/${id.encoded()}", "POST")
                }
            }
        }
        Tile("반복된 미해결 오류") {
            val failures = data.list("failures")
            if (failures.isEmpty()) Text("반복된 오류가 없어요.")
            for (item in failures) {
                Text("${item.str("method")} ${item.str("path")} · ${item.str("status")} ${item.str("type")} · ${item.num("count")}건")
                Text("${item.str("first").shortDate()} ~ ${item.str("last").shortDate()}")
            }
        }
        Tile("데이터 점검") {
            (data["checks"] as? JsonObject)?.forEach { (name, count) -> Text("$name · ${count}건") }
        }
        val usage = data["usage"] as? JsonObject ?: return@Load
        fun ratio(part: String, total: String): String {
            val n = usage.num(total)
            return if (n == 0L) "표본 없음" else "${(100.0 * usage.num(part) / n).roundToInt()}%"
        }
        Tile("협업 이용 현황") {
            Text("모임 응답률 " + ratio("모임 응답", "모임 응답 대상"))
            Text("그룹 완료율 " + ratio("완료한 그룹 할 일", "전체 그룹 할 일"))
            Text("회의록 기한 내 완료율 " + ratio("기한 내 완료", "기한 지난 회의록 할 일"))
            usage.forEach { (name, count) -> Text("$name · ${count}건") }
        }
    }
}

private fun jobTime(utc: String) = runCatching { koreanTime(Instant.parse(utc).toEpochMilliseconds()) }.getOrDefault("—")

private fun JsonObject.lastFailed(): Boolean {
    val last = get("last") as? JsonObject ?: return false
    return last.str("error").isNotBlank() || last.num("failed") > 0
}

private fun JsonObject.jobStatus(): String {
    val last = get("last") as? JsonObject
    return when {
        flag("running") -> "실행 중"
        last == null -> "대기"
        !lastFailed() -> "성공"
        last.num("failed") > 0 && last.num("succeeded") > 0 -> "부분 실패"
        else -> "실패"
    }
}

@Composable
internal fun StudioPanel.Jobs() {
    var term by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("전체") }
    val failed = "직전 실패·부분 실패"
    Text("서버 기동 이후의 실행 내역 · 한국 시간")
    Input("작업 이름 검색", term) { term = it }
    Strip {
        listOf("전체", failed, "실행 중", "실패", "부분 실패", "성공", "대기").forEach { state ->
            FilterChip(selected == state, { selected = state }, { Text(state) })
        }
    }
    Load("/admin/jobs") { result ->
        val jobs = result.jsonArray.map { it.jsonObject }.filter { job ->
            job.str("name").contains(term.trim(), ignoreCase = true) &&
                when (selected) {
                    "전체" -> true
                    failed -> job.lastFailed()
                    else -> job.jobStatus() == selected
                }
        }
        Text("전체 ${result.jsonArray.size}개 중 ${jobs.size}개")
        if (jobs.isEmpty()) Text("조건에 맞는 작업이 없습니다.")
        jobs.forEach { job ->
            val name = job.str("name")
            val last = job["last"] as? JsonObject
            val status = job.jobStatus()
            key(name) {
                Tile("$name · $status") {
                    Text("다음 실행 " + jobTime(job.str("next")))
                    if (last != null) {
                        Text("최근 실행 ${jobTime(last.str("at"))} · ${last.num("millis")}ms")
                        Text("대상 ${last.num("total")} · 성공 ${last.num("succeeded")} · 실패 ${last.num("failed")}")
                    }
                    if (job.flag("manual")) ConfirmButton("지금 실행", "$name 작업을 지금 실행할까요?", !busy && !job.flag("running")) {
                        change("/admin/jobs/${name.encoded()}", "POST")
                    }
                    for (run in job.list("failures")) Text(jobTime(run.str("at")) + " · " + run.str("error"),
                        color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
internal fun StudioPanel.Traces(initial: String) {
    var id by remember { mutableStateOf(initial.takeIf(traceFormat::matches).orEmpty()) }
    var query by remember { mutableStateOf(id) }
    Input("요청 ID · X-Study-Request", id) { id = it.trim().take(36) }
    Strip {
        Action("조회", traceFormat.matches(id)) { if (query == id) refresh() else query = id }
        Action("최근 50단계") { id = ""; query = "" }
    }
    Text("최근 24시간 · 한국 시간 · 요청을 선택하면 단계별 소요 시간을 볼 수 있습니다.")
    Load("/admin/traces" + if (query.isEmpty()) "" else "?id=" + query.encoded()) { result ->
        val timeline = result.jsonObject
        Text("버퍼 초과 ${timeline.num("dropped")}건 · 저장 실패 ${timeline.num("storageErrors")}단계")
        val steps = timeline.list("steps")
        val start = steps.firstOrNull()?.num("startedAt") ?: 0
        if (steps.isEmpty()) Text("기록이 없습니다. 저장에 15초 이상 걸릴 수 있습니다.")
        var limit by remember(query) { mutableIntStateOf(50) }
        steps.take(limit).forEach { step ->
            val time = step.num("startedAt")
            val trace = step.str("traceId")
            val label = if (query.isBlank()) koreanTime(time) else "+${time - start}ms"
            Tile("$label · " + step.str("stage")) {
                Text("${step.str("result")} · ${step.num("elapsedMs")}ms")
                if (query.isBlank()) TextButton({ id = trace; query = trace }, enabled = traceFormat.matches(trace)) { Text(trace) }
            }
        }
        if (steps.size > limit) Action("더 보기") { limit += 50 }
    }
}
