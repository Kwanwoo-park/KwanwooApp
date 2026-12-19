package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

private const val FIRST_FURNITURE = 4
private const val GARDEN_WIDTH = 5

private enum class RoofTab(val label: String) {
    QUESTS("퀘스트"), SEASON("시즌"), BOSS("보스"), SHOP("상점"), GARDEN("정원"), FISHING("낚시")
}

@Composable
internal fun Studio.Roof() {
    Strip {
        Action("옥상 놀이터 · 음성 채팅 · 상영회", run = roof)
        Action("실시간 관전", run = watch)
    }
    var tab by remember { mutableStateOf(RoofTab.QUESTS) }
    Strip {
        for (option in RoofTab.entries) {
            FilterChip(tab == option, { tab = option }, { Text(option.label) })
        }
    }
    when (tab) {
        RoofTab.SEASON -> Season()
        RoofTab.BOSS -> Boss()
        else -> Load("/roof") { result ->
            val profile = result.jsonObject
            Text("레벨 ${profile.num("level")} · ${profile.num("coins")} 코인")
            when (tab) {
                RoofTab.QUESTS -> Quests(profile)
                RoofTab.SHOP -> Shop(profile)
                RoofTab.GARDEN -> Garden(profile)
                RoofTab.FISHING -> Fishing(profile)
                else -> Unit
            }
        }
    }
}

private fun Studio.play(action: String, index: Int = 0, slot: Int = 0, value: String = "") {
    change("/roof", "POST", buildJsonObject {
        put("action", action)
        put("index", index)
        put("slot", slot)
        put("value", value)
    })
}

@Composable
private fun Studio.Quests(profile: JsonObject) {
    profile.list("quests").forEachIndexed { index, quest ->
        val claimed = quest.flag("claimed")
        val reward = if (claimed) "받음" else "${quest.num("coins")} 코인"
        Action("${quest.str("name")} · $reward", enabled = quest.flag("ready") && !claimed) {
            play("claim", index)
        }
    }
    val current = profile.str("title")
    Tile("칭호 · $current") {
        Text("첫 승, 10연승, 누적 출석 7일과 30일, 모든 속성, 협동 보스와 낚시 도감에 도전하세요.")
        profile["titles"]?.jsonArray?.forEach { entry ->
            val title = entry.jsonPrimitive.content
            Action(title) { play("title", value = if (current == title) "" else title) }
        }
    }
}

@Composable
private fun Studio.Shop(profile: JsonObject) {
    val badge = profile.str("badge")
    profile.list("shop").forEachIndexed { index, item ->
        val owned = item.flag("owned")
        val icon = item.str("icon")
        val furniture = index >= FIRST_FURNITURE
        val label = when {
            !owned -> "${item.num("cost")} 코인 · 구매"
            furniture -> "정원 소품 보유"
            badge == icon -> "벗기"
            else -> "착용"
        }
        Action("$icon $label", enabled = !owned || !furniture) {
            play(if (owned) "wear" else "buy", index)
        }
    }
}

@Composable
private fun Studio.Fishing(profile: JsonObject) {
    val bite = profile.num("biteIn")
    var ready by remember(bite) { mutableStateOf(false) }
    LaunchedEffect(bite) {
        if (bite == 0L) return@LaunchedEffect
        delay(bite.coerceAtLeast(0L))
        ready = true
        delay(3_100)
        ready = false
        play("catch")
    }
    if (bite == 0L) Action("낚싯대 던지기") { play("cast") }
    else Action(if (ready) "지금 낚아채기!" else "기다리는 중", ready) { play("catch") }
    Text("도감 · ${profile.num("catches")}마리 잡음")
    Text(profile.getValue("fish").jsonArray.joinToString(" · ") { it.jsonPrimitive.content })
}

@Composable
private fun Studio.Season() {
    Load("/roof/season") { result ->
        val season = result.jsonObject
        Text(season.str("month") + " 시즌 · 누적 출석 " + season.num("visits") + "일")
        Text("친구 대전 승수가 같으면 먼저 승리한 순서로 순위를 정해요.")
        Text(if (season.flag("crown")) "시즌 왕관 보유 · 내 옷장에서 착용해 보세요."
            else "매달 1일 오전 0시 10분에 지난달 상위 3명에게 시즌 왕관을 드려요.")
        Standings("이달의 상위 10명", season.list("leaders"))
        Standings("지난달의 주인공", season.list("winners"))
    }
}

@Composable
private fun Standings(title: String, ranks: List<JsonObject>) {
    Tile(title) {
        if (ranks.isEmpty()) Text("아직 승리 기록이 없어요.")
        ranks.forEachIndexed { index, rank ->
            val me = if (rank.flag("mine")) " · 나" else ""
            Text((index + 1).toString() + "위  " + rank.str("name") + " · " + rank.num("wins") + "승" + me)
        }
    }
}

private fun gardenIcon(items: List<JsonObject>, tile: Char): String {
    val index = tile.digitToIntOrNull() ?: return "·"
    if (index < FIRST_FURNITURE) return "·"
    return items.getOrNull(index)?.str("icon") ?: "·"
}

@Composable
private fun Studio.Garden(profile: JsonObject) {
    var selected by remember { mutableIntStateOf(0) }
    val items = profile.list("shop")
    Strip {
        FilterChip(selected == 0, { selected = 0 }, { Text("비우기") })
        items.forEachIndexed { index, item ->
            if (index >= FIRST_FURNITURE && item.flag("owned")) {
                FilterChip(selected == index, { selected = index }, { Text(item.str("icon")) })
            }
        }
    }
    profile.str("tiles").chunked(GARDEN_WIDTH).forEachIndexed { row, tiles ->
        Strip {
            tiles.forEachIndexed { column, tile ->
                Action(gardenIcon(items, tile)) {
                    play(if (selected == 0) "clear" else "place", selected, row * GARDEN_WIDTH + column)
                }
            }
        }
    }
    GardenVisits(profile.list("visits"), items)
    Load("/roof/guests", allowEmpty = true) { data ->
        Tile("내 정원 방명록") {
            for (entry in data.jsonArray) {
                val guest = entry.jsonObject
                Text(guest.str("name") + " · " + guest.str("at").shortDate())
                Text(guest.str("body"))
                Action("방명록 삭제") { change("/roof/guests/" + guest.num("id"), "DELETE") }
            }
        }
    }
}

@Composable
private fun Studio.GardenVisits(visits: List<JsonObject>, items: List<JsonObject>) {
    var email by remember { mutableStateOf("") }
    var visit by remember { mutableStateOf("") }
    Input("회원 이메일", email) { email = it }
    Strip {
        Action("초대", email.isNotBlank()) { play("invite", value = email) }
        Action("초대 취소", email.isNotBlank()) { play("revoke", value = email) }
    }
    visits.forEach { friend ->
        Action(friend.str("name") + "의 정원") { visit = friend.str("id") }
    }
    if (visit.isBlank()) return
    Load("/roof/visit/$visit") { data ->
        val garden = data.jsonObject
        Tile(garden.str("name")) {
            var message by remember(visit) { mutableStateOf("") }
            Input("방명록에 남길 말", message) { message = it }
            Action("남기기", message.isNotBlank() && !busy) {
                change("/roof/visit/$visit", "POST", buildJsonObject { put("body", message.trim()) }) { message = "" }
            }
            garden.str("tiles").chunked(GARDEN_WIDTH).forEach { line ->
                Text(line.map { gardenIcon(items, it) }.joinToString("   "))
            }
        }
    }
}

@Composable
private fun Studio.Boss() {
    LaunchedEffect(Unit) {
        while (true) {
            delay(3_000)
            if (!busy) refresh()
        }
    }
    Load("/roof/raid") { data ->
        val game = data.jsonObject
        val turn = game.num("turn")
        val level = game.num("level")
        val team = game.num("team")
        val canAct = !game.flag("acted") && !game.flag("won") && team > 0 && turn <= 25

        fun move(action: String) {
            change("/roof/raid", "POST", buildJsonObject {
                put("action", action)
                put("id", game.str("id"))
                put("turn", turn)
            })
        }

        Tile("바람지기 · ${turn}턴 · ${game.num("players")}명") {
            Text("보스 ${game.num("health")}/240 · 아군 $team/120")
            Text(game.str("log"))
            if (game.flag("eligible")) Action("보상 받기") { move("reward") }
            else if (canAct) Strip {
                Action("공격") { move("strike") }
                Action("방어") { move("shield") }
                Action("번개 Lv.2", level >= 2) { move("bolt") }
                Action("회복 Lv.4", level >= 4) { move("heal") }
            }
        }
    }
}
