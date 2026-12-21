package com.kwanwoo.app.feature.admin

import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class WordRisk(val label: String) { LOW("낮음"), MIDDLE("보통"), HIGH("높음") }

internal enum class WordReview(val label: String, val risk: WordRisk? = null) {
    REVIEW("검토 중"), REJECT("반려"), LOW("승인 · 낮음", WordRisk.LOW),
    MIDDLE("승인 · 보통", WordRisk.MIDDLE), HIGH("승인 · 높음", WordRisk.HIGH),
}

internal suspend fun KwanwooApi.reviewRequestedWord(id: Long, review: WordReview, memo: String) {
    require(id > 0 && memo.length <= 2000)
    val data = buildJsonObject {
        put("status", when (review) {
            WordReview.REVIEW -> "REVIEWING"
            WordReview.REJECT -> "REJECTED"
            else -> "RESOLVED"
        })
        put("action", if (review.risk == null) "NONE" else "REGISTER_WORD")
        review.risk?.let { put("risk", it.name) }
        put("reportMemo", memo)
    }
    authorizedRequest("/api/admin/report/$id", HttpMethod.Patch) { setBody(data) }
}
