package com.kwanwoo.app.feature.chat

import kotlin.math.roundToInt

internal val chatIssueLabels = mapOf(
    "SYNC" to "동기화", "CALL" to "통화", "UPLOAD" to "파일", "NOTIFICATION" to "알림", "LOGIN" to "로그인",
)

internal fun callOutcomeLabel(outcome: String) = when (outcome) {
    "MISSED" -> "부재중"
    "CANCELED" -> "발신 취소"
    "REJECTED" -> "거절"
    "DIALING" -> "발신 중"
    "ACTIVE" -> "통화 중"
    "DISCONNECTED" -> "연결 끊김"
    "UNANSWERED" -> "응답 없음"
    "INVITED" -> "수신 중"
    "ENDED" -> "종료"
    else -> outcome.ifBlank { "상태 미상" }
}

internal fun callQualityLabel(rtt: Double?, loss: Double?): String? = buildList {
    if (rtt != null && rtt in 0.0..60000.0) add("왕복 ${rtt.roundToInt()}ms")
    if (loss != null && loss in 0.0..100.0) add("손실 ${(loss * 10).roundToInt() / 10.0}%")
}.takeIf { it.isNotEmpty() }?.joinToString(" · ")
