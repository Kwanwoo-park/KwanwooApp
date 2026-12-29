package com.kwanwoo.app.feature.roof

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.obj
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.chat.AudioDevicePicker
import com.kwanwoo.app.design.*
import com.kwanwoo.app.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.ImageBitmap

@Composable
internal fun RoofScreen(
    api: KwanwooApi, watch: Boolean, active: Boolean, back: () -> Unit, unauthorized: () -> Unit, club: () -> Unit,
    external: (String) -> Unit, photo: suspend (String) -> String?,
) {
    val room = remember { RoofRoom(watch) }
    var retry by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var capture by remember { mutableStateOf<ImageBitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    // Keep the system save callback while the picker covers the app, but disconnect the live room.
    val save = rememberFileSaver()
    capture?.let { image ->
        RoofPhotoPreview(image, save, photo, unauthorized) { capture = null }
    }
    if (!active) return
    LaunchedEffect(retry) { room.run(api, unauthorized) }
    LaunchedEffect(room.tab, room.battle?.str("id")) {
        if (room.tab == RoofTab.DUEL && room.battle != null) expanded = false
    }
    room.voice?.let { JoinVoice(it, api, unauthorized) }
    FeaturePage("옥상 놀이터", back, trailing = {
        if (room.self.isNotEmpty()) Text("${room.players.size} / ${room.capacity}명", Modifier.padding(end = 12.dp))
    }) {
        if (room.self.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(24.dp)) {
                Text(room.offline.ifBlank { "옥상에 입장하는 중…" })
                if (room.offline.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Action("다시 입장") { room.offline = ""; retry++ }
            }
            return@FeaturePage
        }
        val voice = room.voice
        Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
            Strip {
                if (voice == null) {
                    Action("음성 참여") { room.joinVoice() }
                    Action("듣기만") { room.joinVoice(listenOnly = true) }
                } else {
                    Action(if (voice.joined) "음성 나가기 · ${voice.connected.size}명 연결" else "참여 취소") { voice.leave() }
                    if (voice.listenOnly) Text("듣기만")
                    else Action(if (voice.muted) "마이크 켜기" else "음소거", voice.joined, voice::mute)
                    voice.outputMedia?.let { media ->
                        if (media.supportsSpeakerSwitch) {
                            Action(if (voice.speaker) "수화기" else "스피커", voice.joined, voice::output)
                        } else {
                            var picker by remember(voice) { mutableStateOf(false) }
                            Action("소리 출력") { picker = true }
                            if (picker) AudioDevicePicker(media, true, voice::selectOutput) { picker = false }
                        }
                    }
                }
                Action(if (expanded) "지도 접기" else "지도 확대") { expanded = !expanded }
                Action("단체 사진", !saving && (expanded || room.tab == RoofTab.CHAT)) {
                    saving = true
                    scope.launch {
                        try {
                            capture = layer.toImageBitmap()
                        } catch (e: Exception) {
                            room.message = e.requestError("사진을 촬영하지 못했습니다.", unauthorized)
                        } finally { saving = false }
                    }
                }
                Action("내 활동 · 정원", run = club)
            }
            if (room.message.isNotEmpty()) {
                TextButton({ room.message = "" }) { Text(room.message + "  ×") }
            }
            if (room.tab == RoofTab.CINEMA) {
                room.battle?.takeIf { it.str("phase") == "incoming" }?.let { invite ->
                    val id = invite.str("id")
                    key(id) {
                        Strip {
                            Text(invite.obj("rival").obj("avatar").str("name") + "님의 배틀 초대")
                            ConfirmButton("수락", "상영회에서 나가 배틀을 시작할까요? 방장이면 모두의 상영이 종료됩니다.", true) {
                                room.answerInvitation(id, accept = true)
                            }
                            Action("거절") { room.answerInvitation(id, accept = false) }
                        }
                    }
                }
            }
            if (expanded || room.tab == RoofTab.CHAT) {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(if (expanded) 1f else .48f)) {
                    Terrace(room, layer, Modifier.align(Alignment.Center).widthIn(max = maxHeight * 2).fillMaxSize())
                }
                Strip {
                    Action(if (room.mine?.flag("seated") == true) "일어나기" else "벤치에 앉기") { room.send("sit") }
                    Action("불빛 놀이") { room.send("lights") }
                    mapOf("wave" to "손 흔들기", "clap" to "박수", "dance" to "춤", "sit" to "앉기").forEach { (code, title) ->
                        Action(title) { room.send("gesture") { put("gesture", code) } }
                    }
                }
                val lights = room.lights
                Text(when (lights.str("phase")) {
                    "show" -> "불빛 순서를 기억하세요"
                    "play" -> "빛난 순서대로 발판을 밟으세요 · ${lights.num("progress")}/${lights.num("length")}"
                    "won" -> "성공! 불빛 놀이를 다시 누르면 다음 단계로 넘어갑니다."
                    "lost" -> "다시 도전해 보세요."
                    else -> "바닥을 눌러 이동하고 길게 눌러 멈춰요."
                }, style = MaterialTheme.typography.bodySmall)
            }
            Strip {
                for (tab in RoofTab.entries) FilterChip(tab == room.tab, { room.tab = tab; expanded = false }, { Text(tab.title) })
            }
            if (!expanded) Box(Modifier.fillMaxWidth().weight(if (room.tab == RoofTab.CHAT) .52f else 1f)) {
                key(room.tab) {
                    when (room.tab) {
                        RoofTab.CHAT -> Conversation(room)
                        RoofTab.CLOSET -> Closet(room)
                        RoofTab.DUEL -> Duel(room)
                        RoofTab.WATCH -> Spectate(api, unauthorized)
                        RoofTab.CLUB -> Gathering(api, unauthorized)
                        RoofTab.CINEMA -> Cinema(api, unauthorized, external)
                        RoofTab.RECORDS -> Records(room)
                    }
                }
            }
        }
    }
}

@Composable
private fun Conversation(room: RoofRoom) {
    var report by remember { mutableStateOf<JsonObject?>(null) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
            items(room.lines, key = { it.str("id") }) { line ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(line.str("name") + "   " + line.str("text"), Modifier.weight(1f).padding(vertical = 5.dp))
                    if (!line.flag("mine") && line.str("from") != room.self)
                        TextButton({ report = line }) { Text("신고") }
                }
            }
            item {
                when {
                    room.loadingHistory -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    room.historyError.isNotEmpty() -> {
                        Text(room.historyError, color = MaterialTheme.colorScheme.error)
                        Action("대화 다시 불러오기", run = room::loadHistory)
                    }
                    room.before.isNotBlank() -> Action("이전 대화", run = room::loadHistory)
                    room.lines.isEmpty() -> Text("옥상에서 첫 인사를 건네 보세요.")
                }
            }
        }
        Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(room.text, { room.text = it.take(180) }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("옥상에서 대화하기") })
            Button(room::chat, enabled = room.text.isNotBlank()) { Text("전송") }
        }
    }
    report?.let { line ->
        AlertDialog(onDismissRequest = { report = null }, title = { Text("대화 신고") }, text = {
            Column {
                Text(line.str("text"))
                mapOf("SPAM" to "스팸", "ABUSE" to "욕설", "HATE" to "혐오 표현", "PERSONAL_INFO" to "개인정보").forEach { (code, text) ->
                    TextButton({
                        room.send("report") { put("id", line.str("id")); put("reason", code) }
                        report = null
                    }) { Text("$text 신고") }
                }
            }
        }, confirmButton = { TextButton({ report = null }) { Text("취소") } })
    }
}

private val parts = mapOf("skin" to "피부", "hair" to "머리", "hairColor" to "머리 색", "top" to "상의", "bottom" to "하의", "shoes" to "신발")

@Composable
private fun Closet(room: RoofRoom) {
    val current = room.mine?.obj("look") ?: return
    var look by remember { mutableStateOf(current) }
    var name by remember { mutableStateOf(room.character) }
    var part by remember { mutableStateOf("top") }
    var slot by remember { mutableIntStateOf(1) }
    fun set(key: String, value: JsonElement) { look = JsonObject(look + (key to value)) }
    fun color(value: Int?) {
        val colors = look.obj("colors")
        set("colors", JsonObject(if (value == null) colors - part else colors + (part to JsonPrimitive(value))))
    }
    FeatureForm {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(100.dp)) { avatar(look, Offset(size.width/2, size.height*.94f), size.height*.34f) }
            Column {
                OutlinedTextField(name, { name = it.take(24) }, label = { Text("캐릭터 이름") }, singleLine = true)
                Action("저장하고 입기") {
                    room.send("wear") { put("look", look); put("characterName", name.trim()) }
                }
            }
        }
        Strip { parts.forEach { (key, title) -> FilterChip(key == part, { part = key }, { Text(title) }) } }
        Strip {
            val palette = palettes[part]
            repeat(palette?.size ?: 4) { i ->
                FilterChip(look.num(part) == i.toLong(), {
                    set(part, JsonPrimitive(i))
                    if (part != "hair") color(null)
                }, {
                    if (palette != null) Canvas(Modifier.size(22.dp)) {
                        drawCircle(androidx.compose.ui.graphics.Color(palette[i] or 0xff000000.toInt()))
                    } else Text(listOf("숏컷", "단발", "곱슬", "올림머리")[i])
                })
            }
        }
        if (part != "hair") {
            val paint = look.paint(part)
            Text("직접 조색  #${paint.toString(16).padStart(6, '0').uppercase()}")
            for (shift in listOf(16, 8, 0)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when (shift) { 16 -> "R"; 8 -> "G"; else -> "B" })
                    Slider((paint shr shift and 255).toFloat(), { value ->
                        color((paint and (255 shl shift).inv()) or (value.toInt() shl shift))
                    }, valueRange = 0f..255f)
                }
            }
        }
        Text("액세서리 · 여러 개 선택 가능")
        Strip {
            listOf("모자", "안경", "백팩", "빛 고리 · Lv.2", "기념 왕관").forEachIndexed { i, title ->
                val id = i + 1
                val worn = look.accessories()
                val available = when (id) { 4 -> room.progress.num("level") >= 2; 5 -> room.progress.flag("crown"); else -> true }
                FilterChip(id in worn, {
                    val next = if (id in worn) worn - id else worn + id
                    set("accessory", JsonPrimitive(next.minOrNull() ?: 0))
                    set("accessories", JsonArray(next.sorted().map(::JsonPrimitive)))
                }, { Text(title) }, enabled = available || id in worn)
            }
        }
        val presets = room.progress.obj("presets")
        Strip { for (i in 1..3) FilterChip(slot == i, { slot = i }, { Text("옷차림 $i") }) }
        Strip {
            Action("불러오기", "$slot" in presets) { look = presets.obj("$slot") }
            Action(if ("$slot" in presets) "덮어쓰기" else "보관") { room.send("savePreset") { put("slot", slot); put("look", look) } }
            Action("원래대로") { look = current; name = room.character }
        }
    }
}
