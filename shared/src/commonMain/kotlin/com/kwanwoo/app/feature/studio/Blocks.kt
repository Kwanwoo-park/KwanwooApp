package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import com.kwanwoo.app.core.navigation.traceFormat
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private val check = Regex("""^(\s*- \[)([ xX])(]\s+)(.*)$""")
private val boardLink = Regex("""\[게시글] (/board/view\?id=[1-9]\d*)""")
private val webLink = Regex("""(!?)\[([^]]*)]\((https?://[^\s]+)\)""")
private const val CHALLENGE = "[챌린지] /studio#challenges/"
private const val TEMPLATE = "[템플릿] /studio#templates/"
private val marker = Regex("""(?m)^(#{1,3} |> |```|---$|\||\s*- \[[ xX]] |!?\[)""")

internal fun hasBlocks(text: String) = marker.containsMatchIn(text)
internal fun challengeCode(line: String): String? =
    line.takeIf { it.startsWith(CHALLENGE) }?.removePrefix(CHALLENGE)?.takeIf(traceFormat::matches)

internal fun templateCode(line: String): String? =
    line.takeIf { it.startsWith(TEMPLATE) }?.removePrefix(TEMPLATE)?.takeIf(traceFormat::matches)

internal fun splitBlocks(text: String): List<String> {
    val rows = text.lines()
    val blocks = mutableListOf<String>()
    var next = 0
    while (next < rows.size) {
        val start = next
        val first = rows[next++]
        if (first.trimStart().startsWith("```")) {
            while (next < rows.size) {
                if (rows[next++].trimStart().startsWith("```")) break
            }
        } else if (first.startsWith("|") && first.endsWith("|")) {
            while (next < rows.size && rows[next].startsWith("|") && rows[next].endsWith("|")) next++
        }
        blocks += rows.subList(start, next).joinToString("\n")
    }
    return blocks
}

internal fun toggleBlock(line: String, done: Boolean) = check.replace(line) { match ->
    match.groupValues[1] + (if (done) "x" else " ") + match.groupValues[3] + match.groupValues[4]
}

internal fun tableRows(block: String): List<List<String>> = block.lines()
    .filterNot { it.matches(Regex("[| :\\-]+")) }
    .map { row -> row.drop(1).dropLast(1).split('|').map { it.trim() } }

@Composable
private fun BlockTable(block: String) {
    val rows = remember(block) { tableRows(block) }
    val columns = rows.maxOfOrNull { it.size } ?: 0
    if (columns == 0 || columns > 32 || rows.size * columns > 1000) {
        Text(block, Modifier.horizontalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace)
        return
    }
    Column(Modifier.horizontalScroll(rememberScrollState()).width((columns * 148).dp)) {
        rows.forEachIndexed { index, cells ->
            val header = index == 0
            Row(if (header) Modifier.background(MaterialTheme.colorScheme.surfaceVariant) else Modifier) {
                repeat(columns) { column ->
                    Text(cells.getOrNull(column).orEmpty(), Modifier.width(148.dp).padding(8.dp),
                        style = if (header) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                }
            }
            HorizontalDivider()
        }
    }
}

internal fun headingParents(rows: List<String>): Map<Int,List<Int>> {
    val parents = mutableListOf<Int>()
    val result = mutableMapOf<Int,List<Int>>()
    val heading = Regex("#{1,3} .*")
    rows.forEachIndexed { index, line ->
        if (heading.matches(line)) {
            val level = line.indexOf(' ')
            while (parents.isNotEmpty() && rows[parents.last()].indexOf(' ') >= level) parents.removeAt(parents.lastIndex)
            result[index] = parents.toList()
            parents.add(index)
        }
    }
    return result
}

@Composable
internal fun BlockView(text: String, open: ((String) -> Unit)? = null, collapsed: Boolean = false,
                       onCheck: ((String) -> Unit)? = null, update: ((String) -> Unit)? = null) {
    val all = remember(text) { splitBlocks(text) }
    if (all.size > 500) {
        Text(if (collapsed) text.take(300) else text)
        if (update != null) Text("500블록을 넘는 글은 본문에서 직접 편집해 주세요.")
        return
    }
    var editing by remember(text) { mutableStateOf<Int?>(null) }
    val shown = if (collapsed) all.take(6) else all
    val uri = LocalUriHandler.current
    fun move(i: Int, into: Int) {
        val rows = all.toMutableList()
        rows.add(into, rows.removeAt(i))
        update?.invoke(rows.joinToString("\n"))
    }
    val folded = remember(text) { mutableStateListOf<Int>() }
    val headings = remember(text) { headingParents(all) }
    val anchors = remember(text) { headings.keys.associateWith { BringIntoViewRequester() } }
    val scope = rememberCoroutineScope()
    val positions = remember(text) { mutableMapOf<Int, Float>() }
    if (update == null && !collapsed && headings.size > 1) {
        var menu by remember { mutableStateOf(false) }
        Action("목차") { menu = !menu }
        if (menu) {
            Action("모두 펼치기") { folded.clear() }
            headings.forEach { (target, parents) ->
                Action(all[target].substringAfter(' ')) {
                    folded.removeAll(parents.toSet())
                    folded.remove(target)
                    menu = false
                    scope.launch {
                        withFrameNanos { }
                        anchors.getValue(target).bringIntoView()
                    }
                }
            }
        }
    }
    var hidden = false
    shown.forEachIndexed { index, line ->
        if (!collapsed && update == null && index in headings) {
            val inside = headings.getValue(index).any { it in folded }
            val closed = index in folded
            hidden = inside || closed
            if (inside) return@forEachIndexed
            TextButton(modifier = Modifier.bringIntoViewRequester(anchors.getValue(index)),
                onClick = { if (closed) folded.remove(index) else folded.add(index) }) {
                Text((if (closed) "▸ " else "▾ ") + line.substringAfter(' '), style = MaterialTheme.typography.titleLarge)
            }
            return@forEachIndexed
        }
        if (hidden) return@forEachIndexed
        val task = check.matchEntire(line)
        val code = templateCode(line)
        val invite = challengeCode(line)
        val board = boardLink.matchEntire(line)?.groupValues?.get(1)
        val web = webLink.matchEntire(line)?.groupValues
        val display = if (collapsed) line.take(300) else line
        when {
            task != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                val done = task.groupValues[2] != " "
                val toggle = update ?: onCheck
                Checkbox(done, if (toggle == null) null else { checked ->
                    val rows = all.toMutableList()
                    rows[index] = toggleBlock(line, checked)
                    toggle(rows.joinToString("\n"))
                })
                Text(task.groupValues[4], textDecoration = if (done) TextDecoration.LineThrough else null)
            }
            code != null && open != null -> Action("템플릿 열기 · 내 작업실에 복제") { open("/studio#templates/$code") }
            invite != null && open != null -> Action("챌린지 보기 · 참여하기") { open("/studio#challenges/$invite") }
            board != null && open != null -> Action("게시글 열기") { open(board) }
            web != null -> TextButton(onClick = { runCatching { uri.openUri(web[3]) } }) {
                Text((if (web[1] == "!") "사진 · " else "") + web[2].ifBlank { web[3] })
            }
            line.startsWith("# ") || line.startsWith("## ") || line.startsWith("### ") ->
                Text(display.substringAfter(' '), style = MaterialTheme.typography.titleLarge)
            line.startsWith("> ") -> Text("│ " + display.drop(2), color = MaterialTheme.colorScheme.primary)
            line == "---" -> HorizontalDivider()
            !collapsed && line.startsWith("|") && line.endsWith("|") && line.length > 1 -> BlockTable(line)
            line.trimStart().startsWith("```") || line.startsWith("|") -> Text(
                display.removePrefix("```\n").removeSuffix("\n```"),
                modifier = Modifier.horizontalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace)
            else -> Text(display)
        }
        if (update != null) Strip {
            Text("↕", Modifier.onGloballyPositioned { positions[index] = it.positionInRoot().y }
                .pointerInput(all, index) {
                    var delta = 0f
                    detectDragGesturesAfterLongPress(
                        onDragStart = { delta = 0f },
                        onDrag = { change, amount -> change.consume(); delta += amount.y },
                        onDragEnd = {
                            val target = (positions[index] ?: 0f) + delta
                            positions.keys.minByOrNull { kotlin.math.abs(positions.getValue(it) - target) }?.let {
                                if (it != index) move(index,it)
                            }
                        },
                    )
                }.padding(12.dp))
            Action("편집") { editing = index }
            Action("복제", all.size < 500) {
                update(all.toMutableList().apply { add(index,line) }.joinToString("\n"))
            }
            if (index > 0) Action("위") { move(index, index - 1) }
            if (index < all.lastIndex) Action("아래") { move(index, index + 1) }
            Action("삭제") { update(all.filterIndexed { i, _ -> i != index }.joinToString("\n")) }
        }
    }
    if (collapsed && all.size > shown.size) Text("…")
    if (update != null) editing?.let { index ->
        var replacement by remember(index) { mutableStateOf(all[index]) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("블록 내용 수정") },
            text = { Input("블록 내용", replacement, true) { replacement = it } },
            confirmButton = {
                TextButton(onClick = {
                    val rows = all.toMutableList()
                    rows[index] = replacement
                    update(rows.joinToString("\n"))
                    editing = null
                }) { Text("확인") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("취소") } },
        )
    }
}

internal data class BlockInsertion(val text: String, val cursor: Int)

internal fun formatBlock(command: String, snippet: String, selected: String): String {
    if (selected.isEmpty()) return snippet
    return when (command) {
        "텍스트" -> selected
        "제목" -> "# $selected"
        "인용문" -> selected.lines().joinToString("\n") { "> $it" }
        "체크리스트" -> selected.lines().joinToString("\n") { "- [ ] $it" }
        "할 일", "일정" -> selected.lines().joinToString("\n") { "- [ ] $it @" + snippet.substringAfterLast('@') }
        "코드" -> "```\n$selected\n```"
        "링크" -> "[$selected](https://)"
        "이미지" -> "![$selected](https://)"
        else -> snippet
    }
}

internal fun insertAt(text: String, range: TextRange, block: String): BlockInsertion {
    val left = text.take(range.min)
    val before = if (left.substringAfterLast('\n') == "/") left.dropLast(1) else left
    val after = text.drop(range.max)
    val inserted = before + (if (before.isEmpty() || before.endsWith('\n')) "" else "\n") + block
    return BlockInsertion(inserted + (if (after.isEmpty() || after.startsWith('\n')) "" else "\n") + after, inserted.length)
}

internal fun insertBlock(text: String, value: String) = insertAt(text, TextRange(text.length), value).text

internal class BlockHistory(initial: String) {
    private val past = mutableStateListOf<String>()
    private val future = mutableStateListOf<String>()
    private var last = initial
    private var typedAt: kotlin.time.TimeMark? = null
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(text: String, typing: Boolean = false) {
        if (last == text) return
        if (!typing || typedAt?.elapsedNow()?.inWholeMilliseconds?.let { it < 800 } != true) {
            past.add(last)
            if (past.size > 50) past.removeAt(0)
        }
        typedAt = if (typing) kotlin.time.TimeSource.Monotonic.markNow() else null
        future.clear()
        last = text
    }

    private fun step(from: MutableList<String>, to: MutableList<String>): String {
        if (from.isEmpty()) return last
        typedAt = null
        to.add(last)
        last = from.removeAt(from.lastIndex)
        return last
    }
    fun undo() = step(past, future)
    fun redo() = step(future, past)
}

@Composable
internal fun BlockInput(
    name: String, value: String, api: KwanwooApi? = null, post: Boolean = false,
    enabled: Boolean = true, showTools: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(),
    unauthorized: () -> Unit = {}, update: (String) -> Unit,
) {
    var editor by remember { mutableStateOf(TextFieldValue(value,TextRange(value.length))) }
    val current = if (editor.text == value) editor else TextFieldValue(value,TextRange(value.length))
    OutlinedTextField(
        value = current, enabled = enabled, modifier = modifier, label = { Text(name) }, minLines = 4, maxLines = 12,
        onValueChange = { next ->
            if (next.text.length <= (if (post) 8000 else 20000) || next.text.length <= value.length) {
                editor = next
                if (next.text != value) update(next.text)
            }
        },
    )
    val history = remember { BlockHistory(value) }
    if (enabled && showTools) BlockTools(value, api, history = history, post = post, selection = current.selection,
        unauthorized = unauthorized, onCursor = { text, at -> editor = TextFieldValue(text,TextRange(at)) }) { text ->
        editor = TextFieldValue(text,TextRange(text.length))
        update(text)
    }
}

@Composable
internal fun BlockTools(value: String, api: KwanwooApi? = null, post: Boolean = false, memoTitle: String? = null,
                        selected: String = "", history: BlockHistory = remember { BlockHistory(value) }, unauthorized: () -> Unit = {},
                        selection: TextRange = TextRange(value.length), onCursor: (String, Int) -> Unit = { _, _ -> },
                        update: (String) -> Unit) {
    var expand by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    var attachment by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    SideEffect { history.record(value, typing = true) }
    fun applyChange(text: String) {
        if (text == value) return
        history.record(text)
        update(text)
    }
    fun insert(block: String) {
        val result = insertAt(value, selection, block)
        val next = result.text
        if (next.length > (if (post) 8000 else 20000)) {
            message = "본문 길이를 확인해 주세요."
            return
        }
        applyChange(next)
        onCursor(next,result.cursor)
        message = ""
        expand = false
        attachment = null
    }
    Strip {
        Action("＋ 블록") { expand = !expand }
        if (history.canUndo) Action("실행 취소") { update(history.undo()) }
        if (history.canRedo) Action("다시 실행") { update(history.redo()) }
        Action("미리보기 · 체크", value.isNotBlank()) { preview = !preview }
        if (post && api != null) {
            Action("템플릿 첨부") { attachment = if (attachment == TEMPLATE) null else TEMPLATE }
            if (MobileFeature.ACTIVITY.key in api.serverFeatures.collectAsState().value)
                Action("챌린지 첨부") { attachment = if (attachment == CHALLENGE) null else CHALLENGE }
        }
        if (memoTitle != null && api != null) Action("템플릿 저장") { creating = !creating }
    }
    if (expand || value.take(selection.min).substringAfterLast('\n') == "/") {
        val commands = listOf("텍스트" to "텍스트", "제목" to "# 제목", "체크리스트" to "- [ ] 확인할 내용",
            "할 일" to "- [ ] 할 일 @+0", "일정" to "- [ ] 일정 @"+serviceDay(), "인용문" to "> 인용문",
            "이미지" to "![사진 설명](https://)", "코드" to "```\n코드\n```", "구분선" to "---",
            "표" to "| 항목 | 내용 |\n| --- | --- |\n| 이름 | 값 |", "링크" to "[링크 이름](https://)",
            "게시글 첨부" to "[게시글] /board/view?id=번호")
        Strip {
            commands.forEach { (key, snippet) ->
                Action(key) { insert(formatBlock(key, snippet, value.substring(selection.min, selection.max))) }
            }
        }
    }
    if (preview && value.isNotEmpty()) Tile("블록 편집") {
        BlockView(value, update = { next ->
            if (next.length > (if (post) 8000 else 20000)) message = "본문 길이를 확인해 주세요."
            else {
                message = ""
                applyChange(next)
            }
        })
    }
    val prefix = attachment
    if (prefix != null && api != null) {
        val challenge = prefix == CHALLENGE
        var list by remember(prefix) { mutableStateOf<List<JsonObject>?>(null) }
        LaunchedEffect(api, prefix) {
            message = ""
            try {
                val path = if (challenge) "/challenges" else "/templates"
                list = api.studio(path).jsonArray.map { it.jsonObject }.filter {
                    if (challenge) it.flag("owner") && it.str("scope") == "LINK" && !it.flag("ended")
                    else it.str("shareKey").isNotBlank()
                }
            } catch (failure: Exception) { message = failure.requestError("첨부 목록을 불러오지 못했어요.", unauthorized) }
        }
        if (list?.isEmpty() == true) Text(if (challenge) "내 작업실에서 링크 초대 챌린지를 만들어 주세요."
            else "내 작업실에서 먼저 템플릿 링크를 공유해 주세요.")
        list?.forEach { item ->
            val label = if (!challenge && item.num("price") > 0) "유료 · " else ""
            Action(label + item.str("title")) { insert(prefix + item.str(if (challenge) "code" else "shareKey")) }
        }
    }
    if (creating && memoTitle != null && api != null) {
        val scope = rememberCoroutineScope()
        var title by remember { mutableStateOf(memoTitle) }
        val body = remember { selected.ifBlank { value } }
        var busy by remember { mutableStateOf(false) }
        Tile("비공개 템플릿") {
            Input("이름", title) { title = it.take(120) }
            Text(body)
            Action("사본 저장", !busy && title.isNotBlank() && body.isNotBlank()) {
                busy = true
                scope.launch {
                    try {
                        api.studio("/templates", "POST", buildJsonObject {
                            put("title", title)
                            put("body", body)
                            put("revision", 0)
                        })
                        message = "내 템플릿에 저장했어요."
                        creating = false
                    } catch (failure: Exception) { message = failure.requestError("저장하지 못했어요.", unauthorized) }
                    finally { busy = false }
                }
            }
        }
    }
    if (message.isNotBlank()) Text(message)
}
