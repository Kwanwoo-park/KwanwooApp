package com.kwanwoo.app.feature.studio

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.shortDate
import com.kwanwoo.app.data.studio
import kotlinx.serialization.json.*
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Input
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile

private const val FIRST_FURNITURE = 4
private const val GARDEN_WIDTH = 5

private enum class RoofTab(val label: String) {
    ACTIVITY("내 활동"), GARDEN("정원")
}

@Composable
internal fun Studio.Roof() {
    Strip {
        Action("옥상 놀이터 · 음성 채팅 · 상영회", run = roof)
        Action("실시간 관전", run = watch)
    }
    var tab by remember { mutableStateOf(RoofTab.ACTIVITY) }
    Strip {
        for (option in RoofTab.entries) {
            FilterChip(tab == option, { tab = option }, { Text(option.label) })
        }
    }
    Load("/roof") { result ->
        val profile = result.jsonObject
        Text("레벨 ${profile.num("level")}")
        when (tab) {
            RoofTab.ACTIVITY -> Activity(profile)
            RoofTab.GARDEN -> Garden(profile)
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
private fun Studio.Activity(profile: JsonObject) {
    Tile("오늘의 활동") {
        profile.list("quests").filterIndexed { index, _ -> index != 2 }.forEach { quest ->
            val done = quest.flag("claimed") || quest.flag("ready")
            Text(quest.str("name") + if (done) " · 완료" else " · 진행 중")
        }
    }
    Strip {
        profile.list("shop").take(FIRST_FURNITURE).forEachIndexed { index, item ->
            if (item.flag("owned")) {
                val icon = item.str("icon")
                Action(icon + if (profile.str("badge") == icon) " 벗기" else " 착용") { play("wear", index) }
            }
        }
    }
    val current = profile.str("title")
    Tile("칭호 · $current") {
        Text("첫 승, 10연승, 누적 출석, 여섯 속성 경험으로 칭호를 얻어요.")
        profile["titles"]?.jsonArray?.forEach { entry ->
            val title = entry.jsonPrimitive.content
            Action(title) { play("title", value = if (current == title) "" else title) }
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
    var visit by remember { mutableStateOf<Pair<String, JsonObject>?>(null) }
    Input("회원 이메일", email) { email = it }
    Strip {
        Action("초대", email.isNotBlank()) { play("invite", value = email) }
        Action("초대 취소", email.isNotBlank()) { play("revoke", value = email) }
    }
    if (visits.isNotEmpty()) Text("방문하면 주인에게 내 이름이 남아요. 하루 한 번 기록되며 방명록은 마지막 글로 갱신됩니다.")
    visits.forEach { friend ->
        Action(friend.str("name") + "의 정원", !busy) {
            val owner = friend.str("id")
            perform {
                visit = owner to studio("/roof/visit/$owner", "POST", buildJsonObject {}).jsonObject
                "오늘의 방문 기록에 남겼어요."
            }
        }
    }
    visit?.takeIf { (owner, _) -> visits.any { it.str("id") == owner } }?.let { (owner, garden) ->
        Tile(garden.str("name")) {
            var message by remember(owner) { mutableStateOf("") }
            Input("방명록에 남길 말", message) { message = it }
            Action("남기기", message.isNotBlank() && !busy) {
                change("/roof/visit/$owner", "POST", buildJsonObject { put("body", message.trim()) }) { message = "" }
            }
            garden.str("tiles").chunked(GARDEN_WIDTH).forEach { line ->
                Text(line.map { gardenIcon(items, it) }.joinToString("   "))
            }
        }
    }
}
