package com.kwanwoo.app.feature.admin

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.ui.RemotePanel
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

private const val AUTHENTICATOR = "/api/admin/authenticator"

// The status endpoint never returns credentials. Keep one-time values only in this composition.
@Composable
internal fun RecoverySettings(
    panel: RemotePanel, logout: () -> Unit, signedOut: () -> Unit, confirm: (Confirmation) -> Unit,
) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var codes by remember { mutableStateOf<List<String>>(emptyList()) }
    var manualKey by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val route = Section.RECOVERY
    val ready = !panel.busy
    suspend fun change(action: suspend () -> Unit) {
        try {
            action()
        } catch (failure: ApiException) {
            if (failure.code == "ADMIN_RELOGIN_REQUIRED" || failure.statusCode == 409) {
                manualKey = ""
                if (failure.statusCode != 409) panel.reload()
            }
            throw failure
        } finally {
            code = ""
        }
    }
    LaunchedEffect(manualKey) {
        if (manualKey.isNotEmpty()) {
            delay(300_000)
            code = ""
            manualKey = ""
            panel.message = "등록 시간이 지났습니다. 처음부터 다시 시도하세요."
        }
    }
    if (!lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return
    key(codes.isNotEmpty(), manualKey.isNotEmpty()) {
        FeatureForm {
            if (codes.isNotEmpty()) {
                Tile("새 복구 코드를 지금 보관하세요") {
                    Text("이 화면을 닫으면 다시 볼 수 없습니다. 이전 코드는 폐기됐습니다. 각 코드는 한 번만 사용할 수 있습니다.")
                    SelectionContainer {
                        Text(codes.joinToString("\n\n"), fontFamily = FontFamily.Monospace)
                    }
                    Action("보관 완료") { codes = emptyList() }
                }
            } else if (manualKey.isNotEmpty()) {
                Tile("인증 앱에 계정 추가") {
                    Text("인증 앱에서 설정 키 직접 입력을 선택하고 Kwanwoo Study를 시간 기준(TOTP)으로 등록하세요.")
                    SelectionContainer { Text(manualKey, fontFamily = FontFamily.Monospace) }
                    Text("키를 공유하지 마세요. 5분 안에 인증 앱의 번호를 입력해 주세요.")
                    FeatureField(code, { code = it.filter { digit -> digit in '0'..'9' } },
                        "인증번호 6자리", 6, ready, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Text("등록하면 모든 기기에서 로그아웃됩니다. 다음 번호로 다시 로그인하세요.")
                    Strip {
                        Action("등록하고 다시 로그인", ready && code.length == 6) {
                            val input = code
                            panel.submit("", after = signedOut) {
                                change { endSession(AUTHENTICATOR, HttpMethod.Post) { setBody(mapOf("code" to input)) } }
                            }
                        }
                        Action("취소", ready) { manualKey = ""; code = "" }
                    }
                }
            } else panel.Load(route, { adminPage(AdminQuery(route)) }) { page ->
                val status = page.data
                val recent = status.flag("recent")
                val remaining = status.num("remaining")
                if (!recent) Tile("다시 로그인해 주세요") {
                    Text("보안 설정은 관리자 로그인 후 10분 동안 변경할 수 있습니다.")
                    Action("로그아웃하고 다시 로그인", ready, logout)
                }
                Tile("복구 코드 · ${remaining}개 남음") {
                    status.str("issuedAt").takeIf(String::isNotBlank)?.let { Text("발급 $it") }
                    status.str("lastUsedAt").takeIf(String::isNotBlank)?.let { Text("최근 사용 $it") }
                    if (recent) Strip {
                        Action(if (remaining > 0) "재발급" else "발급", ready) {
                            confirm(Confirmation("이전 복구 코드를 모두 폐기하고 새 코드를 발급할까요? 새 코드는 한 번만 표시됩니다.") {
                                change {
                                    val batch = authorizedRequest(route.path, HttpMethod.Post).body<JsonObject>()
                                    codes = (batch["codes"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                                    if (codes.isEmpty()) throw ApiException("복구 코드를 확인하지 못했습니다. 다시 발급해 주세요.")
                                }
                            })
                        }
                        if (remaining > 0) Action("모두 폐기", ready) {
                            confirm(Confirmation("복구 코드를 모두 폐기할까요? 인증 수단을 잃어버리면 로그인하지 못할 수 있습니다.") {
                                change { authorizedRequest(route.path, HttpMethod.Delete) }
                            })
                        }
                    }
                }
                val enabled = status.flag("totpEnabled")
                Tile(if (enabled) "인증 앱 사용 중" else "인증 앱 등록") {
                    when {
                        enabled -> {
                            Text("새 로그인에 인증 앱의 6자리 번호를 사용합니다.")
                            if (recent) Action("해제하고 이메일 인증 사용", ready) {
                                confirm(Confirmation("인증 앱을 해제하고 모든 기기에서 로그아웃할까요?") {
                                    change { endSession(AUTHENTICATOR, HttpMethod.Delete) }
                                    signedOut()
                                })
                            }
                        }
                        !status.flag("totpConfigured") -> Text("이 서버에서는 현재 이메일 인증만 지원합니다.")
                        remaining <= 0 -> Text("먼저 복구 코드를 발급하고 안전한 곳에 보관하세요.")
                        else -> {
                            Text("등록 후 이메일 대신 인증 앱으로 로그인합니다. 등록 시 모든 기기에서 로그아웃됩니다.")
                            if (recent) Action("등록 시작", ready) {
                                panel.submit("") {
                                    change {
                                        val setup = authorizedRequest("$AUTHENTICATOR/setup", HttpMethod.Post).body<JsonObject>()
                                        manualKey = setup.str("manualKey").ifBlank { throw ApiException("설정 키를 받지 못했습니다.") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LoginStats(data: JsonObject, blocks: () -> Unit) {
    val stats = data.getValue("stats").jsonObject
    val totals = stats.getValue("totals").jsonObject
    Tile("로그인 시도 · 최근 24시간") {
        Text("웹과 앱의 비밀번호 확인 결과입니다. 관리자 추가 인증은 제외합니다.")
        Text("일치 ${totals.num("success")}건 · 불일치 ${totals.num("failure")}건")
        Text("새 잠금 ${totals.num("locked")}건 · 잠금 중 재시도 ${totals.num("accountLimit")}건")
        Text("IP 한도 초과 ${totals.num("ipLimit")}건 · 급증 감지 ${totals.num("alerts")}건")
        Text("5분간 ${stats.num("threshold")}회 이상 실패하면 15분에 한 번 관리자에게 알립니다.")
        if (data.num("failedMail") > 0) Text("7일간 보안 메일 전송 실패 ${data.num("failedMail")}건",
            color = MaterialTheme.colorScheme.error)
        if ("overflow" in totals) Text("상세 집계 한도에 도달했습니다. 전체 건수에는 모든 시도가 포함됩니다.")
    }
    val locks = stats.list("locks")
    Tile("현재 잠금 · ${locks.size}건") {
        var expanded by remember { mutableStateOf(false) }
        if (locks.isEmpty()) Text("잠긴 계정이 없습니다.")
        locks.take(if (expanded) locks.size else 5).forEach {
            Text("${it.str("label")} · 조회 시점에 ${it.num("seconds")}초 남음")
        }
        if (locks.size > 5) Action(if (expanded) "접기" else "더 보기") { expanded = !expanded }
    }
    for (source in listOf("accounts", "sources")) {
        val entries = stats.list(source)
        val other = if (source == "accounts") "IP" else "계정"
        Tile(if (source == "accounts") "계정별 실패 상위 15개" else "접속 IP별 실패 상위 15개") {
            if (entries.isEmpty()) Text("기록이 없습니다.")
            entries.forEach {
                Text("${it.str("label")}\n실패 ${it.num("failures")} · 제한 ${it.num("limits")} · $other ${it.num("sources")}개")
            }
        }
    }
    Tile("로그인 요청 경로") {
        Text("신뢰 프록시 ${totals.num("PROXY")}건 · 직접 연결 ${totals.num("DIRECT")}건")
        Text("전달 헤더 무시 ${totals.num("IGNORED_HEADER")}건 (${data.str("ignoredHeaderRate")})")
        Text("주소 오류 ${totals.num("INVALID_PROXY")}건 · 직접 거절 ${totals.num("DIRECT_DENIED")}건 · 확인 불가 ${totals.num("UNKNOWN")}건")
        Action("IP · 이메일 차단 관리", run = blocks)
    }
}
