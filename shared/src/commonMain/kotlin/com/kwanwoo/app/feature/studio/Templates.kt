package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.ui.requestError
import kotlin.uuid.Uuid
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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
    val current = doc == null || revision == doc.num("revision")
    val writes = remember { Mutex() }
    val changed = title != initial?.str("title").orEmpty() || body != initial?.str("body").orEmpty()
    SideEffect { dirtyNote = changed }
    DisposableEffect(path) { onDispose { dirtyNote = false } }
    if (canRename) Input("이름", title, enabled = !busy) { title = it.take(120) }
    if (template) Text("체크 항목은 복제 시 할 일이 돼요. 끝에 @+2를 적으면 시작일 이틀 뒤가 마감일이에요.")
    key(key) { BlockInput("내용", body, enabled = !busy) { body = it } }
    fun draft() = buildJsonObject {
        put("title",title)
        put("body",body)
        put("revision",revision)
        put("key",key)
    }
    if (!template) {
        LaunchedEffect(title,body,key,busy,revision,current) {
            if (!changed || busy) return@LaunchedEffect
            val snapshot = draft()
            status = "초안 저장 대기 중"
            delay(1200)
            try {
                // Finish each started request before a newer draft or final save takes the lock.
                withContext(NonCancellable) {
                    writes.withLock { api.studio("$path/drafts","PUT",snapshot) }
                }
                if (snapshot == draft()) status = "내 초안 저장됨"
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
                    ConfirmButton("복구", if (changed) "현재 내용을 초안으로 저장한 뒤 불러올까요?" else "이 초안을 불러올까요?", !busy) {
                        val before = draft()
                        perform {
                            if (changed) writes.withLock { studio("$path/drafts","PUT",before) }
                            // An older snapshot of the open draft must not overwrite the saved input.
                            key = if (changed && key == item.str("key")) Uuid.random().toString() else item.str("key")
                            if (canRename) title = item.str("title")
                            body = item.str("body")
                            revision = item.num("revision")
                            recover = false
                            status = "불러온 초안을 확인하고 저장하세요."
                            status
                        }
                    }
                    ConfirmButton("폐기","이 초안을 삭제할까요?",!busy) {
                        change("$path/drafts/"+item.str("key"),"DELETE")
                    }
                }
            }
        }
    }
    if (!current) {
        Tile("최신 저장본 · 위에는 내 입력이 남아 있어요") {
            Text(doc.str("title"))
            val latest = doc.str("body")
            val diff = remember(latest, body) { compareLines(latest,body) }
            Differences(diff,"최신 저장본","내 초안")
            if (diff.merged.length > 20000) Text("합친 내용이 20,000자를 넘어요. 초안을 줄여 주세요.")
            fun accept() {
                if (!canRename) title=doc.str("title")
                revision=doc.num("revision")
            }
            Strip {
                Action("합치기", !busy && diff.merged.length <= 20000) {
                    body=diff.merged
                    accept()
                }
                Action("내 내용 유지", !busy) { accept() }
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
        Action("닫기", !busy) { leave(close) }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun Studio.Templates(route: FeatureRoute.Studio) {
    val code = route.templateKey
    if (code.isNotEmpty()) {
        Action("내 템플릿") { route.templateKey = "" }
        Load("/templates/shared/$code") { doc ->
            val item = doc.jsonObject
            if (item.flag("locked")) BuyTemplate(code, item)
            else {
                if (item.flag("purchased")) {
                    Text("구매한 버전")
                    TemplateInfo(code,item)
                }
                Clone(route, item, shareKey = code)
            }
        }
        return
    }
    var creating by remember { mutableStateOf<JsonObject?>(null) }
    var selected by remember { mutableLongStateOf(0L) }
    var editing by remember { mutableStateOf(false) }
    creating?.let { seed ->
        Tile("새 템플릿") { DocumentEditor(seed, "/templates", true) { creating = null } }
        return
    }
    if (selected > 0) {
        val path = "/templates/$selected"
        Action("목록으로") { leave { selected = 0L } }
        Load(path) { doc ->
            if (editing) DocumentEditor(doc.jsonObject, path, true) { selected = 0L }
            else Clone(route, doc.jsonObject, templateId = selected)
        }
        return
    }
    val store = MobileFeature.TEMPLATE_STORE.key in api.serverFeatures.collectAsState().value
    Strip {
        Action("예시로 시작") {
            creating = buildJsonObject {
                put("title", "일주일 프로젝트")
                put("body", """
                    # 이번 주 목표
                    목표를 한 문장으로 정리해 보세요.
                    - [ ] 범위 정하기 @+0
                    - [ ] 중간 점검 @+3
                    - [ ] 결과 정리 @+6
                    # 회고
                    다음에는 무엇을 바꿀까요?
                """.trimIndent())
            }
        }
        Action("비공개 템플릿 만들기") { creating = buildJsonObject {} }
    }
    Text("링크를 공유하면 회원이 볼 수 있고 게시글에도 첨부할 수 있어요.")
    val clipboard = LocalClipboardManager.current
    var query by remember { mutableStateOf("") }
    Input("이름·태그 검색",query) { query=it }
    Load("/templates") { result ->
        result.jsonArray.filter { (it.jsonObject.str("title")+" "+it.jsonObject.str("tags")).contains(query.trim(),true) }.forEach { value ->
            val t = value.jsonObject
            val id = t.num("id")
            val path = "/templates/$id"
            val token = t.str("shareKey")
            val shared = token.isNotBlank()
            key(id) {
                Tile((if(t.flag("starred")) "★ " else "")+t.str("title")) {
                    val price = t.num("price")
                    Text(if (t.flag("restricted")) "운영 정책으로 이 버전의 공유 및 판매가 제한됐어요" else if (t.flag("paused")) "판매 일시정지" else if (price > 0) "판매 중 · ${price}원" else if (shared) "링크 공유 중" else "비공개")
                    if (store && !t.flag("restricted") && price == 0L) SellTemplate(t)
                    if (store && price > 0L) SettlementSettings(t)
                    TemplateSettings(path,t)
                    Strip {
                        Action("열기 · 복제") { editing = false; selected = id }
                        Action("수정") { editing = true; selected = id }
                        ConfirmButton("삭제", "템플릿과 공유 링크를 삭제할까요?", !busy) { change(path, "DELETE") }
                    }
                    Strip {
                        if (shared) Action("링크 복사") {
                            clipboard.setText(AnnotatedString(KwanwooApi.BASE_URL + "/studio#templates/$token"))
                            message = "링크를 복사했어요."
                        }
                        if (shared || !t.flag("restricted")) ConfirmButton(if (price > 0) "판매 종료" else if (shared) "공유 중지" else "링크 공유",
                            if (shared) "기존 링크를 만료할까요? 구매본과 복제본은 유지돼요." else "링크가 있는 모든 회원이 보고 복제할 수 있도록 공유할까요?",
                            !busy) {
                            change("$path/share", data = buildJsonObject {
                                put("shared", !shared)
                                put("revision", t.num("revision"))
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Studio.Clone(route: FeatureRoute.Studio, doc: JsonObject, templateId: Long? = null, shareKey: String? = null) {
    var start by remember { mutableStateOf<String?>(serviceDay()) }
    Tile(doc.str("title")) {
        BlockView(doc.str("body"), source)
        Text("체크 표시를 초기화한 개인 할 일과 프로젝트 메모로 복사해요.")
        DateChoice("시작일", start, busy) { start = it ?: serviceDay() }
        var show by remember { mutableStateOf(false) }
        Action("복제 결과 미리보기") { show=!show }
        if (show) {
            val target = if (templateId == null) "key=$shareKey" else "templateId=$templateId&templateRevision="+doc.num("revision")
            Load("/templates/preview?start=$start&$target",allowEmpty=true) { list ->
                Text("할 일 "+list.jsonArray.size+"개")
                list.jsonArray.forEach { raw ->
                    Text(raw.jsonObject.str("body")+" · "+raw.jsonObject.str("due").ifBlank { "마감일 없음" })
                }
            }
        }
        CreateProject(route, "내 프로젝트로 복제", true, buildJsonObject {
            put("start", start)
            if (templateId != null) {
                put("templateId", templateId)
                put("templateRevision", doc.num("revision"))
            }
            if (shareKey != null) put("shareKey", shareKey)
        })
    }
}

@Composable
private fun Studio.TemplateSettings(path: String,t: JsonObject) {
    var open by remember { mutableStateOf(false) }
    Text(t.str("tags")+" · 복제 "+t.num("copies")+"회")
    Action("태그 · 즐겨찾기 · 이전 버전") { open=!open }
    if(!open)return
    var tags by remember(t) { mutableStateOf(t.str("tags")) }
    var starred by remember(t) { mutableStateOf(t.flag("starred")) }
    Input("카테고리·태그",tags) { tags=it.take(120) }
    Strip {
        FilterChip(starred,{starred=!starred},label={Text("즐겨찾기")})
        Action("설정 저장",!busy) {
            change("$path/settings",data=buildJsonObject {
                put("tags",tags)
                put("starred",starred)
                put("revision",t.num("revision"))
            }) { open=false }
        }
    }
    var previous by remember { mutableStateOf("") }
    Load("$path/versions",allowEmpty=true) { list ->
        list.jsonArray.forEach { row ->
            Action(row.jsonObject.str("savedAt").shortDate()+" · "+row.jsonObject.str("title")) {
                previous=row.jsonObject.str("id")
            }
        }
    }
    if(previous.isNotBlank()) Load("$path/versions/$previous") { data ->
        Load(path) { saved ->
            val current = saved.jsonObject
            val old = data.jsonObject
            val matches = current.num("revision") == old.num("revision")
            Text("현재 버전 · "+current.str("title")+" → 복원할 버전 · "+old.str("title"))
            Differences(remember(current,old) { compareLines(current.str("body"),old.str("body")) },
                "현재 버전","복원할 버전")
            if (!matches) Action("버전이 바뀌었어요. 다시 불러오기") { refresh() }
            ConfirmButton("비공개로 복원","현재 판매와 기존 링크를 종료하고 이전 내용으로 복원할까요?",matches && !busy) {
                change(path,data=old) { open=false }
            }
        }
    }
}
