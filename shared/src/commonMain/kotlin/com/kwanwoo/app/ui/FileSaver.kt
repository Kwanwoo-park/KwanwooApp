package com.kwanwoo.app.ui

import androidx.compose.runtime.*
import com.kwanwoo.app.data.DownloadedStudyFile
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage

@Composable
internal expect fun rememberFileSaver(): (DownloadedStudyFile, (String?) -> Unit) -> Unit

@Composable
internal fun PublicDemoScreen(onBack: () -> Unit) {
    var comments by remember { mutableStateOf(false) }
    FeaturePage("가입 없이 체험하기", onBack) {
        FeatureForm {
            Text("가상 데이터로 보는 독서 모임", style = MaterialTheme.typography.titleLarge)
            Text("피드", style = MaterialTheme.typography.titleMedium)
            Text("하늘 · 이번 주말에 같이 책 읽을 분?")
            TextButton(onClick = { comments = !comments }) { Text(if (comments) "댓글 접기" else "예시 댓글 보기") }
            if (comments) Text("다온 · 좋아요! 토요일 오후는 어때요?")
            Text("채팅", style = MaterialTheme.typography.titleMedium)
            Text("하늘 · 토요일 오후에 만나요. 읽을 책은 각자 하나씩 골라 와요!")
            Text("다온 · 좋아요. 오늘 저녁에 책을 골라 둘게요.")
            Text("나만의 할 일", style = MaterialTheme.typography.titleMedium)
            Text("미완료 · 읽을 책 고르기")
            Text("완료 · 모임 시간 확인하기")
        }
    }
}
