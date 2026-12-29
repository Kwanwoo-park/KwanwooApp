package com.kwanwoo.app.feature.roof

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.number
import com.kwanwoo.app.core.network.obj
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.*
import com.kwanwoo.app.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal val moves = mapOf(
    "PULSE" to "별빛 파동", "METEOR" to "유성우", "SHIELD" to "달빛 장막", "BLOOM" to "새싹 회복",
    "TIDE" to "치유의 파도", "FLAME" to "불꽃 씨앗", "QUAKE" to "대지 울림",
    "GUST" to "돌개바람", "VOLT" to "별빛 번개", "ROOT" to "가시덩굴",
)
internal val elements = mapOf("WATER" to "물", "FIRE" to "불", "EARTH" to "흙", "AIR" to "공기", "ELECTRIC" to "전기", "GRASS" to "풀")
private val results = mapOf("win" to "승리", "loss" to "패배", "draw" to "무승부")

internal fun canMove(code: String, me: JsonObject, rival: JsonObject) = when (code) {
    "PULSE" -> true
    "METEOR" -> me.num("stars") == 3L
    "SHIELD" -> me.str("last") != code
    "BLOOM" -> me.num("heals") > 0 && me.num("hp") < 100
    else -> code in moves && me.num("stars") > 0 && me.str("last") != code && (code != "FLAME" || rival.num("burnTurns") == 0L)
}

@Composable
private fun Fighter(side: JsonObject) {
    val person = side.obj("avatar")
    Text("${person.str("name")} · ${elements[person.str("element")].orEmpty()} · HP ${side.num("hp")} · ★ ${side.num("stars")}")
    LinearProgressIndicator({ side.number("hp") / 100f }, Modifier.fillMaxWidth())
    moves[side.str("last")]?.let { last ->
        Text("$last · 받은 피해 ${side.num("damage")} · 회복 ${side.num("restored")}",
            style = MaterialTheme.typography.bodySmall)
        val effects = buildList {
            if (side.num("burnDamage") > 0) add("화상 피해 ${side.num("burnDamage")} 포함")
            if (side.num("burnTurns") > 0) add("화상 ${side.num("burnTurns")}턴 남음")
            if (side.num("lostStars") > 0) add("별 ${side.num("lostStars")}개 소실")
            if (side.flag("healBlocked")) add("회복 차단")
        }
        if (effects.isNotEmpty()) Text(effects.joinToString(" · "), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun Duel(room: RoofRoom) {
    val match = room.battle
    fun action(code: String, move: String? = null) {
        room.send("battle") {
            put("action", code)
            if (match != null) put("id", match.str("id"))
            if (move != null && match != null) { put("move", move); put("turn", match.num("turn")) }
        }
    }
    FeatureForm {
        if (match == null) {
            Tile("별빛 배틀") {
                Text("상대와 동시에 기술을 골라요. 12턴 안에 상대의 체력을 먼저 소진하거나 더 많은 체력을 남기면 승리해요.")
                Action("몽실이와 연습") { action("practice") }
                for (player in room.players) if (player.str("id") != room.self) {
                    val id = player.str("id")
                    val type = elements[player.str("element")].orEmpty()
                    Action("${player.str("name")} · $type 속성에게 신청", room.canChallenge(id)) { room.challenge(id) }
                }
            }
            ElementGuide(room.skills, room.mine?.str("element").orEmpty())
            return@FeatureForm
        }
        val me = match.obj("me")
        val rival = match.obj("rival")
        val phase = match.str("phase")
        var seconds by remember(match) { mutableLongStateOf((match.num("remainingMs") + 999) / 1000) }
        LaunchedEffect(match) { while (seconds > 0) { delay(1000); seconds-- } }
        Tile(when (phase) {
            "outgoing" -> "상대의 답변을 기다리고 있어요 · $seconds 초"
            "incoming" -> "배틀 초대 · $seconds 초"
            "playing" -> "${match.num("turn")} / ${match.num("turnLimit")}턴 · $seconds 초"
            else -> results[match.str("result")] ?: "배틀 종료"
        }) {
            Fighter(me)
            HorizontalDivider()
            Fighter(rival)
            when (phase) {
                "incoming" -> Strip { Action("수락") { action("accept") }; Action("거절") { action("decline") } }
                "outgoing" -> Action("신청 취소") { action("cancel") }
                "playing" -> {
                    val skill = room.skills.obj(me.obj("avatar").str("element"))
                    val move = skill.str("move")
                    val power = skill.obj("vs").obj(rival.obj("avatar").str("element"))
                    Text("파동·장막으로 별을 모아요. 고유기 ★1 · 유성우 ★3 · 남은 회복 ${me.num("heals")}회")
                    if (power.isNotEmpty()) Text("${moves[move]} · 상성 ${power.num("percent")}% · ${skillEffect(move, power)}")
                    val selected = match.str("selected")
                    if (selected.isNotBlank()) Text("${moves[selected]} 선택 · 상대를 기다리고 있어요.")
                    else for (pair in listOf("PULSE", "SHIELD", "BLOOM", "METEOR", move).chunked(2)) Strip {
                        for (code in pair) Action(moves[code] ?: code, canMove(code, me, rival)) { action("move", code) }
                    }
                    var sure by remember { mutableStateOf(false) }
                    Action(if (sure) "정말 기권하기" else "기권") { if (sure) action("forfeit") else sure = true }
                }
                else -> {
                    Text(match.str("reason"))
                    Action("돌아가기") { room.battle = null; room.send("progress") }
                }
            }
        }
        if (phase == "playing") ElementGuide(room.skills, me.obj("avatar").str("element"))
    }
}

@Composable
internal fun Spectate(api: KwanwooApi, unauthorized: () -> Unit) {
    val panel = rememberPanel(api, unauthorized)
    LaunchedEffect(panel) { while (true) { delay(3000); panel.reload() } }
    FeatureForm {
        panel.Load("live", { studio("/roof/live").jsonArray }) { matches ->
            if (matches.isEmpty()) Text("진행 중인 공개 배틀이 없습니다.")
            for (item in matches) {
                val match = item.jsonObject
                Tile("${match.num("turn")}턴") {
                    Fighter(match.obj("left"))
                    HorizontalDivider()
                    Fighter(match.obj("right"))
                }
            }
        }
    }
}

@Composable
internal fun Records(room: RoofRoom) {
    val data = room.progress
    LaunchedEffect(room) { room.send("progress") }
    FeatureForm {
        Tile("레벨 ${data.num("level")} · ${data.num("xp")} XP") {
            LinearProgressIndicator({ data.num("xp") % 50 / 50f }, Modifier.fillMaxWidth())
            if (data.isNotEmpty()) {
                Text("다음 레벨까지 ${50 - data.num("xp") % 50} XP")
                Text("출석 +10 XP · 오늘 첫 경기 +25 XP " + if (data.flag("daily")) "완료" else "도전 중")
            }
            if (data.flag("crown")) Text("기념 왕관을 착용할 수 있습니다.")
            Action("기록 새로고침") { room.send("progress") }
        }
        Tile("속성 숙련도") {
            data.list("mastery").forEach { Text("${elements[it.str("element")]} · ${it.num("matches")}전 ${it.num("wins")}승 · ${it.num("xp")} XP") }
        }
        Tile("주간 순위") {
            data.list("weekly").forEachIndexed { i, row -> Text("${i+1}위  ${row.str("name")} · ${row.num("wins")}승") }
        }
        for (mode in listOf("battles", "practice")) Tile(if (mode == "battles") "일반 대전" else "연습전") {
            val records = data.list(mode)
            if (records.isEmpty()) Text("아직 기록이 없습니다.")
            records.forEachIndexed { index, record ->
                if (index > 0) HorizontalDivider()
                val outcome = results[record.str("result")] ?: record.str("result")
                Text("${record.str("date")} · ${record.str("rival")} · $outcome")
                val pair = listOf("element", "against").mapNotNull { elements[record.str(it)] }
                Text((pair + "${record.num("turns")}턴" + "+${record.num("xp")} XP").joinToString(" · "))
                val opponent = record.str("online")
                if (mode == "battles" && opponent.isNotBlank()) {
                    Action("재대결 신청", room.canChallenge(opponent)) { room.challenge(opponent) }
                }
            }
        }
    }
}

@Composable
internal fun Gathering(api: KwanwooApi, unauthorized: () -> Unit) {
    val panel = rememberPanel(api, unauthorized)
    var selected by remember { mutableIntStateOf(0) }
    var duration by remember { mutableStateOf("25") }
    LaunchedEffect(panel) { while (true) { delay(15_000); if (!panel.busy) panel.reload() } }
    FeatureForm {
        panel.Status()
        panel.Load("common", { studio("/roof/common").jsonObject }) { garden ->
            Tile("이번 주 함께 집중한 시간") {
                val members = garden.list("participants")
                Text("${garden.num("weeklyMinutes")} / ${garden.num("goal")}분")
                if (garden.num("goal") > 0 && garden.num("weeklyMinutes") >= garden.num("goal")) Text("이번 주 목표를 달성했어요!")
                members.forEach {
                    val who = it.str("name") + if (it.flag("mine")) " (나)" else ""
                    Text("$who · ${it.str("until").shortDate()}까지")
                }
                if (members.any { it.flag("mine") }) {
                    ConfirmButton("집중 중단", "이번 집중 시간을 기록하지 않고 중단할까요?", !panel.busy) {
                        panel.submit("집중을 중단했습니다.") { studio("/focus", "DELETE") }
                    }
                } else {
                    FeatureField(duration, { duration = it.filter(Char::isDigit) }, "함께 집중할 시간 (5~90분)", 2, !panel.busy)
                    Strip {
                        for (minutes in listOf("10", "25", "50")) FilterChip(
                            duration == minutes, { duration = minutes }, { Text("$minutes 분") }, enabled = !panel.busy,
                        )
                    }
                    val minutes = duration.toIntOrNull()
                    Action("함께 시작", !panel.busy && minutes != null && minutes in 5..90) {
                        panel.submit("집중 세션을 시작했습니다.") { studio("/roof/study?minutes=$minutes", "POST") }
                    }
                }
            }
            panel.Load("shop", { studio("/roof").jsonObject.list("shop") }) { shop ->
                Tile("공동 정원") {
                    Strip {
                        FilterChip(selected == 0, { selected = 0 }, { Text("비우기") })
                        shop.forEachIndexed { i, item ->
                            if (i >= 4 && item.flag("owned")) FilterChip(selected == i, { selected = i }, { Text(item.str("icon")) })
                        }
                    }
                    garden.str("tiles").chunked(5).forEachIndexed { r, row ->
                        Strip {
                            row.forEachIndexed { c, tile ->
                                val index = tile.digitToIntOrNull() ?: 0
                                Action(if (index >= 4) shop.getOrNull(index)?.str("icon") ?: "·" else "·", !panel.busy) {
                                    panel.submit("정원에 반영했습니다.") {
                                        studio("/roof/common", "PUT", buildJsonObject { put("slot", r*5+c); put("decoration", selected) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
