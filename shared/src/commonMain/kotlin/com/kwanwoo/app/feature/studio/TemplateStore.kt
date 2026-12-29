package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.ConfirmButton
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.feature.board.PurchaseAccount
import com.kwanwoo.app.feature.board.checkout
import com.kwanwoo.app.feature.member.ReportDialog
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.ui.requestError
import kotlinx.serialization.json.*

@Composable
private fun Studio.SettlementAccount(
    price: Long, selling: Boolean, valid: Boolean, action: String? = null, submit: (String) -> Unit,
) {
    var accounts by remember { mutableStateOf<List<PurchaseAccount>?>(null) }
    var selected by remember { mutableStateOf<PurchaseAccount?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        try {
            accounts = api.checkout().accounts
        } catch (failure: Exception) {
            error = failure.requestError("계좌를 불러오지 못했어요.", unauthorized)
        }
    }
    Text(if (selling) "모의 정산 계좌 선택" else "모의 결제 계좌 선택")
    if (error.isNotBlank()) Action("$error · 다시 시도") { error = ""; attempt++ }
    else if (accounts == null) LinearProgressIndicator()
    if (accounts?.isEmpty() == true) Text("본인의 활성 입출금 계좌가 필요해요.")
    accounts?.forEach { account ->
        FilterChip(selected == account, { selected = account }, enabled = !busy, label = {
            Text(account.name + " · 끝자리 " + account.account.takeLast(4) + " · " + account.amount.groupedDigits() + "원")
        })
    }
    selected?.let { account ->
        val amount = price.groupedDigits()+"원"
        if (!selling) Text(if (account.amount < price) "잔액이 부족해요."
            else "결제 후 잔액 " + (account.amount - price).groupedDigits()+"원")
        val confirm = if (action != null) "모의 계좌 끝자리 "+account.account.takeLast(4)+" · $amount · $action 진행할까요?"
            else if (selling) "기존 공유 링크를 만료하고 스토어에 $amount 가격으로 공개할까요?"
            else "모의 계좌 끝자리 " + account.account.takeLast(4) + "에서 $amount 결제할까요?"
        key(account.account, price) {
            ConfirmButton(action ?: if (selling) "판매 등록" else "$amount 결제", confirm,
                valid && !busy && price in 1L..1_000_000L && (selling || account.amount >= price)) {
                submit(account.account)
            }
        }
    }
}

@Composable
internal fun Studio.SellTemplate(t: JsonObject) {
    var show by remember { mutableStateOf(false) }
    Action(if (show) "설정 닫기" else "판매 등록", !busy) { show = !show }
    if (!show) return
    var preview by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    Input("판매 소개", preview) { preview = it.take(120) }
    Input("판매가 · 1원~100만 원", price) { price = it.filter { c -> c in '0'..'9' }.take(7) }
    Text("판매 종료 후에도 구매자는 구매한 버전을 사용할 수 있어요.")
    val amount = price.toLongOrNull() ?: 0L
    SettlementAccount(amount, true, preview.isNotBlank()) { account ->
        change("/templates/"+t.num("id")+"/sale", data = buildJsonObject {
            put("price", amount)
            put("preview", preview)
            put("payoutAccount", account)
            put("revision", t.num("revision"))
        }) { show = false }
    }
}

@Composable
internal fun Studio.BuyTemplate(code: String, doc: JsonObject) {
    Tile(doc.str("title")) {
        val price = doc.num("price")
        Text(doc.str("seller") + " · " + price.groupedDigits()+"원")
        Text(doc.str("preview"))
        if (!doc.flag("refunded") && !doc.flag("paused")) Text("현재 버전을 구매해요. 구매 내역에서 개인 프로젝트로 복제할 수 있어요.")
        Text("할 일 "+doc.num("tasks")+"개 · 메모 "+doc.num("noteLines")+"줄")
        if (doc.num("days")>0) Text("오늘 시작 시 마지막 마감까지 "+doc.num("days")+"일")
        TemplateInfo(code,doc)
        if (doc.flag("refunded")) Text("환불한 버전은 다시 구매할 수 없어요.")
        else if (doc.flag("paused")) Text("판매가 일시정지됐어요.")
        else SettlementAccount(price, false, true) { account ->
            change("/templates/shared/$code/purchase", "POST", buildJsonObject {
                put("account", account)
                put("expectedPrice", price)
            })
        }
    }
}

@Composable
internal fun Studio.TemplateStore(target: String?) {
    var mode by remember(target) { mutableIntStateOf(when (target) {
        "sales" -> 2
        "purchases" -> 1
        else -> 0
    }) }
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    Strip {
        listOf("스토어", "구매 내역", "판매 내역").forEachIndexed { index, label ->
            FilterChip(mode == index, { mode = index; page = 0 }, label = { Text(label) })
        }
    }
    Text("모의 계좌로 거래하며 구매한 버전은 판매 종료 후에도 사용할 수 있어요.")
    if (mode == 0) {
        Input("템플릿 이름, 소개, 판매자", text) { text = it.take(80) }
        Strip {
            Action("검색") { query = text.trim(); page = 0 }
            Action("내 템플릿 판매하기") { navigate(FeatureRoute.Studio(StudioTab.TEMPLATES)) }
        }
    }
    if(mode==2) SalesDashboard()
    val path = if (mode == 0) "/templates/store?q=${query.encoded()}&page=$page"
        else "/templates/orders?sales=${mode == 2}&page=$page"
    Load(path, allowEmpty = true) { data ->
        val items = data.jsonArray
        if (items.isEmpty()) Text("표시할 템플릿이 없어요.")
        items.forEach { item ->
            val t = item.jsonObject
            Tile(t.str("title")) {
                Text(t.num("price").groupedDigits() + "원")
                if (mode == 0) {
                    Text(t.str("seller") + " · " + t.str("preview"))
                    if (t.flag("purchased")) Text("구매 완료")
                    if (t.flag("own")) Text("내 템플릿")
                } else key(t.str("transactionId"),mode) { OrderActions(t,mode==1) }
                if (mode != 2 && t.num("refundId")==0L) Action(if (mode == 1) "구매본 열기" else "상세 보기") {
                    navigate(FeatureRoute.Studio(StudioTab.TEMPLATES, target = t.str("key")))
                }
            }
        }
        PageControls(page, items.size == 20) { page = it }
    }
}

@Composable
internal fun Studio.SettlementSettings(t: JsonObject) {
    var settings by remember { mutableStateOf(false) }
    fun save(pause: Boolean,account: String?) {
        change("/templates/"+t.num("id")+"/settlement",data=buildJsonObject {
            put("pause",pause)
            put("account",account)
            put("revision",t.num("revision"))
        }) { settings=false }
    }
    Strip {
        if (!t.flag("paused")) Action("판매 일시정지",!busy) { save(true,null) }
        Action(if(t.flag("paused")) "계좌 선택 후 재개" else "정산 계좌 변경") { settings=!settings }
    }
    if (settings) SettlementAccount(t.num("price"),true,true,"정산 계좌 설정 및 판매") { save(false,it) }
}

@Composable
internal fun Studio.TemplateInfo(code: String,doc: JsonObject) {
    var reviews by remember(code) { mutableStateOf(false) }
    var report by remember(code) { mutableStateOf(false) }
    Strip {
        Action("구매자 리뷰") { reviews=!reviews }
        if (doc.num("sourceId")>0) Action("템플릿 신고") { report=true }
    }
    if (report) ReportDialog(api, ReportTarget(ReportTargetType.TEMPLATE,code,doc.str("title")),
        { report=false },{ report=false; message="신고를 접수했어요." },unauthorized)
    if (reviews) {
        var page by remember { mutableIntStateOf(0) }
        Load("/templates/shared/$code/reviews?page=$page",allowEmpty=true) { list ->
            if(list.jsonArray.isEmpty()) Text("리뷰가 없어요.")
            list.jsonArray.forEach { raw ->
                Text("★".repeat(raw.jsonObject.num("rating").toInt().coerceIn(0,5))+" · "+raw.jsonObject.str("text"))
            }
            PageControls(page,list.jsonArray.size==20) { page=it }
        }
    }
}

@Composable
private fun Studio.OrderActions(order: JsonObject, buyer: Boolean) {
    val id=order.str("transactionId")
    val price=order.num("price")
    Text(order.str("boughtAt").shortDate()+" · 거래번호 "+id)
    var history by remember { mutableStateOf(false) }
    Action(if (history) "이력 닫기" else "환불 처리 이력") { history = !history }
    if (history) Load("/templates/orders/$id/refund", allowEmpty = true) { data ->
        val labels = mapOf("REQUEST" to "요청", "CANCEL" to "취소", "APPROVE" to "승인", "DECLINE" to "거절")
        if (data.jsonArray.isEmpty()) Text("처리 이력이 없어요.")
        data.jsonArray.forEach {
            val e = it.jsonObject
            Text(e.str("happenedAt").shortDate()+" · "+labels[e.str("action")]+" "+e.str("reason"))
        }
    }
    if (order.num("refundId")>0) {
        Text("환불 완료 · 거래번호 "+order.str("refundId"))
        return
    }
    var reviewing by remember { mutableStateOf(false) }
    var requesting by remember { mutableStateOf(false) }
    var approving by remember { mutableStateOf(false) }
    var declining by remember { mutableStateOf(false) }
    val pending=order.str("refundReason")
    fun refund(action: String,account: String?=null,reason: String?=null) {
        change("/templates/orders/$id/refund","POST",buildJsonObject {
            put("action",action)
            put("account",account)
            put("reason",reason)
        }) { requesting=false; approving=false; declining=false }
    }
    if(buyer) {
        Strip {
            Action(if(order.num("rating")>0) "리뷰 수정" else "리뷰 작성") { reviewing=!reviewing }
            if(pending.isBlank()) Action("환불 요청") { requesting=!requesting }
        }
        if(order.str("updateKey").isNotBlank()) Action("새 버전 보기 · 별도 구매") {
            navigate(FeatureRoute.Studio(StudioTab.TEMPLATES,target=order.str("updateKey")))
        }
        if(reviewing) {
            var rating by remember { mutableIntStateOf(order.num("rating").toInt().takeIf { it>0 } ?: 5) }
            var content by remember { mutableStateOf(order.str("review")) }
            fun submit(score: Int) {
                change("/templates/orders/$id/review",data=buildJsonObject {
                    put("rating",score)
                    put("text",content)
                }) { reviewing=false }
            }
            Strip { (1..5).forEach { n -> FilterChip(n==rating,{ rating=n },label={Text("$n 점")}) } }
            Input("리뷰 내용",content,true) { content=it.take(400) }
            Strip {
                Action("리뷰 등록",!busy && content.isNotBlank()) { submit(rating) }
                if(order.num("rating")>0) ConfirmButton("삭제","리뷰를 지울까요?",!busy) { submit(0) }
            }
        }
        if(requesting) {
            var reason by remember { mutableStateOf("") }
            Text("승인되면 구매본을 더 이상 사용할 수 없어요. 이미 복제한 프로젝트는 유지돼요.")
            Input("환불 사유",reason) { reason=it.take(200) }
            SettlementAccount(price,true,reason.isNotBlank(),"환불 요청") { refund("REQUEST",it,reason) }
        }
    }
    if (pending.isNotBlank()) {
        Text("환불 요청 · $pending")
        if(buyer) Action("요청 취소",!busy) { refund("CANCEL") }
        else {
            Strip {
                Action("환불 승인") { approving=!approving; declining=false }
                Action("거절") { declining=!declining; approving=false }
            }
            if (declining) {
                var reason by remember { mutableStateOf("") }
                Input("거절 사유",reason) { reason=it.take(200) }
                ConfirmButton("거절 확정","환불 요청을 거절할까요?",!busy && reason.isNotBlank()) {
                    refund("DECLINE",reason=reason)
                }
            }
            if (approving) SettlementAccount(price,false,true,"구매자에게 환불") { refund("APPROVE",it) }
        }
    }
}

@Composable
private fun Studio.SalesDashboard() {
    var open by remember { mutableStateOf(false) }
    Action("결제일 기준 판매 요약") { open=!open }
    if(!open)return
    var from by remember { mutableStateOf(serviceDay().take(8)+"01") }
    var to by remember { mutableStateOf(serviceDay()) }
    DateChoice("시작일",from,busy) { if(it!=null) from=it }
    DateChoice("종료일",to,busy) { if(it!=null) to=it }
    if (from>to) { Text("기간을 확인해 주세요."); return }
    Load("/templates/sales?from=$from&to=$to") { result ->
        val summary=result.jsonObject.getValue("total").jsonObject
        Text("순판매 "+summary.num("sales")+"건 · "+summary.num("revenue").groupedDigits()+"원")
        Text("환불 "+summary.num("refunds").groupedDigits()+"원")
        result.jsonObject.list("products").forEach { item ->
            Text(item.str("title")+" · "+item.num("sales")+"건 · "+item.num("revenue").groupedDigits()+"원")
        }
    }
}
