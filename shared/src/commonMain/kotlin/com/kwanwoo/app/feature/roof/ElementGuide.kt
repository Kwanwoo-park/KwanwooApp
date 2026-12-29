package com.kwanwoo.app.feature.roof

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.obj
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.design.Action
import com.kwanwoo.app.design.Strip
import com.kwanwoo.app.design.Tile
import kotlinx.serialization.json.JsonObject

internal fun skillEffect(move: String, power: JsonObject): String {
    val damage = power.num("damage")
    val boosted = power.num("boosted")
    return when (move) {
        "TIDE" -> "피해 $damage · 명중하면 체력 12 회복"
        "FLAME" -> "3턴 동안 매 턴 화상 피해 $damage"
        "QUAKE" -> "피해 $damage · 장막 관통 시 $boosted"
        "GUST" -> "피해 $damage · 상대가 별을 쓰면 $boosted"
        "VOLT" -> "피해 $damage · 상대의 남은 별 1개 제거"
        "ROOT" -> "피해 $damage · 이번 턴 상대 회복 차단"
        else -> "피해 $damage"
    }
}

@Composable
internal fun ElementGuide(skills: JsonObject, mine: String) {
    val types = elements.keys.filter { it in skills }
    if (types.isEmpty()) return
    var selected by remember(mine, types) { mutableStateOf(mine.takeIf { it in types } ?: types.first()) }
    var open by remember { mutableStateOf(false) }
    Tile("속성 상성표") {
        val skill = skills.obj(selected)
        val move = skill.str("move")
        Strip {
            for (type in types) FilterChip(type == selected, { selected = type }, {
                Text(elements.getValue(type) + if (type == mine) " (나)" else "")
            })
        }
        Text("${elements[selected]} · ${moves[move].orEmpty()} · ★1", style = MaterialTheme.typography.titleMedium)
        val rows = types.mapNotNull { target ->
            skill.obj("vs").obj(target).takeIf { it.isNotEmpty() }?.let { target to it }
        }
        for ((target, power) in rows.sortedByDescending { it.second.num("percent") }) {
            val percent = power.num("percent")
            val label = when {
                percent > 100 -> "유리"
                percent < 100 -> "불리"
                else -> "대등"
            }
            Text("${elements[target]} 상대 · $label $percent%")
            Text(skillEffect(move, power), style = MaterialTheme.typography.bodySmall)
        }
        Action(if (open) "기본 기술 접기" else "기본 기술 보기") { open = !open }
        if (open) {
            Text("별빛 파동 · 피해 20, 별 1개 획득")
            Text("달빛 장막 · 방어와 반격, 별 1개 획득")
            Text("새싹 회복 · 체력 30 회복, 경기당 2회")
            Text("유성우 · 별 3개를 사용해 피해 44")
            Text("장막과 고유기는 각각 연속으로 쓸 수 없어요.")
        }
    }
}
