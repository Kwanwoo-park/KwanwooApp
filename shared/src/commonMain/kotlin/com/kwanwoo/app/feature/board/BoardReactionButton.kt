package com.kwanwoo.app.feature.board

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.requestError

@Composable
internal fun BoardReactionButton(post: Post, actions: BoardActions) {
    var expanded by remember(post.id) { mutableStateOf(false) }
    Row {
        IconButton(onClick = { actions.onLikeChange(post.id, !post.liked) }) {
            if (post.liked) {
                Text(post.reaction, Modifier.semantics { contentDescription = "${post.reaction} 반응 취소" },
                    style = MaterialTheme.typography.titleLarge)
            } else {
                Icon(Icons.Outlined.FavoriteBorder, "좋아요")
            }
        }
        if (actions.onReact != null) IconButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.KeyboardArrowDown, "반응 선택")
        }
    }
    val react = actions.onReact ?: return
    if (!expanded) return
    var result by remember(post.id) { mutableStateOf<BoardReactions?>(null) }
    var error by remember(post.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(post.id, post.reaction) {
        try {
            result = actions.api.boardReactions(post.id)
        } catch (exception: Exception) {
            error = exception.requestError("반응을 불러오지 못했습니다", actions.onUnauthorized)
        }
    }
    AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text("반응 선택") },
        text = {
            Column {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (result == null && error == null) LinearProgressIndicator()
                result?.let { reactions ->
                    for (row in listOf("❤️", "👍", "😂", "😮", "😢", "👏").chunked(3)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            row.forEach { emoji ->
                                val selected = reactions.mine == emoji
                                FilterChip(selected, {
                                    expanded = false
                                    react(post.id, if (selected) "" else emoji)
                                }, { Text("$emoji ${reactions.counts[emoji] ?: 0}") })
                            }
                        }
                    }
                    Text("같은 이모지를 다시 누르면 취소됩니다.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        dismissButton = {
            if (post.authorId > 0 && post.memberEmail != actions.viewerEmail) {
                TextButton(onClick = { expanded = false; actions.onMute(post.authorId) }) { Text("작성자 숨기기") }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("닫기") } },
    )
}
