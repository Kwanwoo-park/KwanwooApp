package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.ui.requestError
import kotlin.uuid.Uuid
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun Studio.DocumentEditor(doc: JsonObject?, path: String, canRename: Boolean, close: () -> Unit) {
    val initial = remember { doc }
    var title by remember { mutableStateOf(initial?.str("title").orEmpty()) }
    var body by remember { mutableStateOf(initial?.str("body").orEmpty()) }
    val template = path.startsWith("/templates")
    val new = path == "/templates"
    var revision by remember { mutableLongStateOf(initial?.num("revision") ?: 0) }
    var key by remember { mutableStateOf(Uuid.random().toString()) }
    var status by remember { mutableStateOf("") }
    var recover by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    val writes = remember { Mutex() }
    val changed = title != initial?.str("title").orEmpty() || body != initial?.str("body").orEmpty()
    SideEffect { dirtyNote = changed }
    DisposableEffect(path) { onDispose { dirtyNote = false } }
    if (canRename) Input("이름", title) { title = it.take(120) }
    if (template) Text("체크 항목은 복제 시 할 일이 돼요. 끝에 @+2를 적으면 시작일 이틀 뒤가 마감일이에요.")
    BlockInput("내용", body) { body = it }
    fun draft() = buildJsonObject {
        put("title",title)
        put("body",body)
        put("revision",revision)
        put("key",key)
    }
    if (!template) {
        LaunchedEffect(title,body,key,busy) {
            if (!changed || busy) return@LaunchedEffect
            status = "초안 저장 대기 중"
            delay(1200)
            try {
                writes.withLock { api.studio("$path/drafts","PUT",draft()) }
                status = "내 초안 저장됨"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { status = failure.requestError("임시저장에 실패했어요.",unauthorized) }
        }
        if (status.isNotBlank()) Text(status)
        Strip {
            Action("내 초안 복구",!busy) { recover = !recover }
            Action("초안 저장 후 닫기",changed && !busy) {
                perform(close) {
                    writes.withLock { studio("$path/drafts","PUT",draft()) }
                    "나만 보는 초안을 저장했어요."
                }
            }
        }
        if (recover) Load("$path/drafts",allowEmpty=true) { rows ->
            if (rows.jsonArray.isEmpty()) Text("저장된 초안이 없어요.")
            rows.jsonArray.forEach { raw ->
                val item = raw.jsonObject
                Text(item.str("savedAt").shortDate()+" · "+item.str("body").take(80))
                Strip {
                    ConfirmAction("복구","편집창에 이 초안을 불러올까요?",!busy) {
                        key = item.str("key")
                        if (canRename) title = item.str("title")
                        body = item.str("body")
                        conflict = revision != item.num("revision")
                        recover = false
                    }
                    ConfirmAction("폐기","이 초안을 삭제할까요?",!busy) {
                        change("$path/drafts/"+item.str("key"),"DELETE")
                    }
                }
            }
        }
    }
    val current = !conflict && (doc == null || revision == doc.num("revision"))
    if (!current && doc != null) {
        Tile("최신 저장본 · 위에는 내 입력이 남아 있어요") {
            Text(doc.str("title"))
            Text(doc.str("body"))
            fun accept() {
                if (!canRename) title=doc.str("title")
                revision=doc.num("revision")
                conflict=false
            }
            Strip {
                Action("합치기",body.length+doc.str("body").length+2<=20000) {
                    body=doc.str("body")+"\n\n"+body
                    accept()
                }
                Action("내 내용 유지") { accept() }
            }
        }
    }
    if (template && !new) Text("수정하면 기존 링크와 판매가 종료돼요. 기존 구매자는 구매한 버전을 계속 사용해요.")
    Strip {
        Action(if (template) "비공개로 저장" else "저장", current && !busy && title.isNotBlank() && (!template || body.isNotBlank())) {
            val data = buildJsonObject {
                put("title", title)
                put("body", body)
                put("revision", revision)
                if (!template) put("draftKey",key)
            }
            perform(close) {
                writes.withLock { studio(path,if (new) "POST" else "PUT",data) }
                "저장했어요."
            }
        }
        Action("닫기") { leave(close) }
    }
}
