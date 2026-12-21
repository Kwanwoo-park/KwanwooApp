package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.WebLink
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.core.network.webLinks
import com.kwanwoo.app.data.BoardPreview
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.feature.board.SharedBoardCard
import com.kwanwoo.app.feature.member.ReportTarget
import com.kwanwoo.app.feature.member.ReportTargetType
import com.kwanwoo.app.feature.studio.VideoPreview
import com.kwanwoo.app.feature.studio.sharedVideo
import com.kwanwoo.app.ui.model.ChatMessage
import kotlin.time.Instant

// Only navigation out of the message list crosses the feature boundary.
internal class ChatMessageLinks(
    val onWeb: (String) -> Unit,
    val onOpenBoard: (Long) -> Unit,
    val onRooftop: () -> Unit,
    val onMember: (RemoteMember) -> Unit,
    val onReport: (ReportTarget) -> Unit,
    val onFilm: ((Long, Int) -> Unit)? = null,
    val onReact: ((String) -> Unit)? = null,
)

@Composable
internal fun MessageBubble(
    api: KwanwooApi,
    message: ChatMessage,
    quoted: ChatMessage?,
    boardPreviews: Map<Long, BoardPreview?>,
    highlighted: Boolean,
    isAdmin: Boolean,
    serverNow: () -> Instant?,
    links: ChatMessageLinks,
    onQuote: () -> Unit,
    showDialog: (RoomDialog) -> Unit,
) {
    if (message.deleted || message.type == "ENTER" || message.type == "QUIT") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Text(message.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val urls = remember(message.body, message.type, message.censored, message.sharedBoardId) {
        if (message.type == "TALK" && !message.censored && message.sharedBoardId == null) webLinks(message.body)
        else emptyList()
    }
    val only = urls.singleOrNull()?.takeIf { it.endExclusive - it.start == message.body.trim().length }
    val openLink = if (only == null) Modifier else Modifier.clickable(onClickLabel = "링크 열기") {
        links.onWeb(only.url)
    }
    val row = Modifier.fillMaxWidth().then(
        if (highlighted) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp)) else Modifier,
    )
    val author = message.author?.takeIf { it.id > 0 && it.email.isNotBlank() }
    val profileClick = if (author == null) Modifier else Modifier.clickable(onClickLabel = "프로필 열기") {
        links.onMember(author)
    }
    Row(row, horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start) {
        if (!message.mine) Avatar(message.sender, Modifier.size(32.dp).then(profileClick), imageUrl = message.author?.profile?.absoluteServerUrl())
        Column(
            modifier = Modifier.padding(horizontal = 7.dp).fillMaxWidth(0.72f),
            horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start,
        ) {
            if (!message.mine) Text(message.sender, profileClick, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Surface(
                color = if (message.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (message.mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(openLink.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    message.replyToId?.let { id ->
                        MessageQuote(quoted) { showDialog(RoomDialog.Reference(id)) }
                        HorizontalDivider()
                    }
                    MessageContent(api, message, boardPreviews, links, urls, only != null) { index ->
                        showDialog(RoomDialog.Photo(message.id, index))
                    }
                }
            }
            val editLabel = when {
                message.editedByAdmin -> " · 관리자에 의해 수정됨"
                message.edited -> " · 수정됨"
                else -> ""
            }
            Text(message.time + editLabel, style = MaterialTheme.typography.labelSmall)
        }
        MessageMenu(message, isAdmin, serverNow, links, onQuote, showDialog)
    }
}

@Composable
private fun MessageQuote(quoted: ChatMessage?, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 2.dp)) {
        Text(quoted?.sender?.takeIf { it.isNotBlank() } ?: "인용한 메시지", style = MaterialTheme.typography.labelMedium)
        Text(quoted?.body ?: "원본 보기", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun MessageContent(
    api: KwanwooApi,
    message: ChatMessage,
    boardPreviews: Map<Long, BoardPreview?>,
    links: ChatMessageLinks,
    urls: List<WebLink>,
    linkOnly: Boolean,
    openPhoto: (Int) -> Unit,
) {
    val film = links.onFilm
    val video = if (film != null && !message.censored) sharedVideo(message.body) else null
    when {
        video != null && film != null -> VideoPreview(api, video.first, video.second, film)
        message.sharedBoardId != null -> SharedBoardCard(message.sharedBoardId, boardPreviews, links.onOpenBoard)
        !message.censored && message.body == "옥상 놀이터에 초대합니다.\n/playground" ->
            TextButton(onClick = links.onRooftop) { Text("옥상 놀이터에 초대합니다 · 입장하기") }
        linkOnly -> Text(message.body, textDecoration = TextDecoration.Underline)
        urls.isNotEmpty() -> {
            val style = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
            Text(buildAnnotatedString {
                append(message.body)
                for (url in urls) {
                    val link = LinkAnnotation.Url(url.url, style) { links.onWeb(url.url) }
                    addLink(link, url.start, url.endExclusive)
                }
            })
        }
        message.images.isEmpty() -> Text(message.body)
    }
    message.images.forEachIndexed { index, url ->
        AsyncImage(
            url, "채팅 사진 ${index + 1}",
            Modifier.fillMaxWidth().aspectRatio(1.2f).clip(RoundedCornerShape(8.dp)).clickable { openPhoto(index) },
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun MessageMenu(
    message: ChatMessage,
    isAdmin: Boolean,
    serverNow: () -> Instant?,
    links: ChatMessageLinks,
    onQuote: () -> Unit,
    showDialog: (RoomDialog) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.MoreVert, "메시지 메뉴")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val actions = message.availableActions(isAdmin, serverNow())
            @Composable
            fun item(label: String, action: () -> Unit) {
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    expanded = false
                    action()
                })
            }
            links.onReact?.let { react -> item("반응 · 고정 · 저장") { react(message.id) } }
            item("인용 답장", onQuote)
            item("할 일로 저장") { showDialog(RoomDialog.Task(message.id)) }
            if (actions.canEdit) item("수정") { showDialog(MessageAction.Edit(message)) }
            item("나에게서 삭제") { showDialog(MessageAction.Delete(message, false)) }
            if (actions.canDeleteForAll) item("모두에게서 삭제") { showDialog(MessageAction.Delete(message, true)) }
            if (!message.mine) item("신고") {
                links.onReport(ReportTarget(ReportTargetType.CHAT_MESSAGE, message.id, message.body))
            }
        }
    }
}
