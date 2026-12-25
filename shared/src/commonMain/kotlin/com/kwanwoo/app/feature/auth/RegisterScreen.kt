package com.kwanwoo.app.feature.auth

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
import com.kwanwoo.app.ui.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.kwanwoo.app.core.network.ApiException
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.time.Instant

internal fun validBirth(value: String) = value != "1900-01-01" && value.length == 10 &&
    Instant.parseOrNull("${value}T00:00:00Z")?.toString()?.take(10) == value

internal suspend fun EmailVerificationSession.completeRegistration(
    email: String, password: String, name: String, phone: String, birth: String,
) {
    val response = post("/api/member/register") {
        setBody(buildJsonObject {
            put("email", email.trim()); put("password", password); put("name", name.trim())
            put("phone", phone.trim()); put("birth", birth)
        }.toString())
    }.body<JsonObject>()
    if ((response["result"]?.jsonPrimitive?.longOrNull ?: 0) <= 0) throw ApiException("회원가입에 실패했습니다.")
}

private enum class Step { EMAIL, CODE, PROFILE, DONE }

@Composable
internal fun RegisterScreen(api: KwanwooApi, back: () -> Unit) {
    val session = remember(api) { EmailVerificationSession(api) }
    val panel = rememberPanel(api) {}
    var step by remember { mutableStateOf(Step.EMAIL) }
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var wait by remember { mutableIntStateOf(0) }
    LaunchedEffect(wait) { if (wait > 0) { delay(1000); wait-- } }
    fun send() = panel.submit("인증번호를 보냈습니다.", {
        code = ""
        wait = 60
        step = Step.CODE
    }) { session.registration("/send", email) }
    FeaturePage("회원가입", { if (!panel.busy) back() }) {
        panel.Status()
        FeatureForm {
            if (step == Step.DONE) {
                Text("회원가입이 완료되었습니다.", style = MaterialTheme.typography.headlineSmall)
                Button(back) { Text("로그인으로 돌아가기") }
                return@FeatureForm
            }
            LinearProgressIndicator({ (step.ordinal + 1) / 3f }, Modifier.fillMaxWidth())
            FeatureField(email, { email = it.trim() }, "이메일", 254, step == Step.EMAIL && !panel.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            when (step) {
                Step.EMAIL -> Button(::send, enabled = !panel.busy && '@' in email) { Text("인증번호 받기") }
                Step.CODE -> {
                    Text("인증번호는 5분간 유효합니다. 5회 틀리면 5분간 인증이 제한되며, 반복하면 15분, 최대 60분까지 늘어납니다.")
                    FeatureField(code, { code = it.trim() }, "인증번호 8자리", 8, !panel.busy)
                    Strip {
                        Button({ panel.submit("5분 이내에 회원가입을 완료해 주세요.", { code = ""; step = Step.PROFILE }) {
                            session.registration("", code)
                        } }, enabled = !panel.busy && code.length == 8) { Text("인증하기") }
                        Action(if (wait > 0) "다시 받기 · ${wait}초" else "다시 받기", wait == 0 && !panel.busy, ::send)
                    }
                }
                Step.PROFILE -> {
                    var name by remember { mutableStateOf("") }
                    var password by remember { mutableStateOf("") }
                    var check by remember { mutableStateOf("") }
                    var phone by remember { mutableStateOf("") }
                    var birth by remember { mutableStateOf("") }
                    FeatureField(name, { name = it }, "이름", 100, !panel.busy)
                    @Composable fun Password(value: String, label: String, edit: (String) -> Unit) {
                        OutlinedTextField(value, edit, Modifier.fillMaxWidth(), enabled = !panel.busy, label = { Text(label) },
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    }
                    Password(password, "비밀번호") { password = it }
                    Password(check, "비밀번호 확인") { check = it }
                    if (check.isNotEmpty() && check != password) FeatureError("비밀번호가 일치하지 않습니다.")
                    FeatureField(phone, { phone = it }, "휴대전화 번호", 13, !panel.busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    FeatureField(birth, { birth = it }, "생년월일 · YYYY-MM-DD", 10, !panel.busy)
                    val validPhone = Regex("01[016789]-?[0-9]{3,4}-?[0-9]{4}").matches(phone)
                    if (birth.length == 10 && !validBirth(birth)) FeatureError("생년월일을 확인해 주세요.")
                    if (phone.length >= 10 && !validPhone) FeatureError("휴대전화 번호를 확인해 주세요.")
                    Button({
                        panel.submit("", { password = ""; check = ""; step = Step.DONE }) {
                            session.completeRegistration(email, password, name, phone, birth)
                        }
                    }, enabled = !panel.busy && validPhone && validBirth(birth) && name.isNotBlank() &&
                        password.isNotBlank() && password == check) { Text("가입하기") }
                }
                Step.DONE -> Unit
            }
            if (step != Step.EMAIL) TextButton({
                panel.submit("", { step = Step.EMAIL; code = "" }) { session.registration("/restart") }
            }, enabled = !panel.busy) { Text("이메일 인증 다시 시작") }
        }
    }
}
