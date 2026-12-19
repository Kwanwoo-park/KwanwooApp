package com.kwanwoo.app.feature.games

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import com.kwanwoo.app.core.storage.rememberDraftStore
import kotlinx.coroutines.delay
import kotlin.time.TimeSource

@Composable
internal fun GamesScreen(api: KwanwooApi, member: Boolean, back: () -> Unit, roof: () -> Unit, unauthorized: () -> Unit) {
    var game by remember { mutableStateOf(Game.SYMBOLS) }
    FeaturePage("미니게임", back, trailing = { TextButton(roof) { Text("옥상 놀이터") } }) {
        Strip {
            Spacer(Modifier.width(8.dp))
            Game.entries.forEach { FilterChip(game == it, { game = it }, label = { Text(it.title) }) }
        }
        key(game, member) { FeatureForm { GamePanel(game, api, member, unauthorized) } }
    }
}

@Composable
private fun GamePanel(game: Game, api: KwanwooApi, member: Boolean, unauthorized: () -> Unit) {
    val store = rememberDraftStore()
    val storeKey = "game.guest.${game.name}"
    var best by remember { mutableStateOf(if (member) null else store.read(storeKey)?.toIntOrNull()) }
    var board by remember { mutableStateOf<Standings?>(null) }
    var pending by remember { mutableStateOf<Int?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var round by remember { mutableStateOf<Round?>(null) }
    LaunchedEffect(retry, pending) {
        val score = pending
        failure = null
        try {
            val result = api.standings(game, member, score)
            board = result
            if (member) best = result.personal?.score
            if (score != null) pending = null
        } catch (e: Exception) {
            failure = e.requestError("순위와 기록을 동기화하지 못했습니다.", unauthorized)
        }
    }
    Tile(game.title) {
        Text(when (game) {
            Game.SYMBOLS -> "20초 동안 목표와 같은 기호를 찾으세요. 틀리면 2초가 줄어듭니다."
            Game.SEQUENCE -> "빛나는 순서대로 눌러 보세요. 성공할 때마다 한 칸씩 늘어납니다."
            Game.PAIRS -> "합이 10이 되는 두 숫자를 선택해 여덟 쌍을 모두 없애세요."
        })
        round?.let { key(it) { Board(it) } }
        Button({
            round = Round(game) { score ->
                if (member) {
                    if (game.improves(score, pending ?: board?.weekly?.personal?.score)) pending = score
                } else if (game.improves(score, best)) {
                    best = score
                    store.write(storeKey, score.toString())
                }
            }
        }, Modifier.fillMaxWidth()) { Text(if (round == null) "시작하기" else "다시 시작") }
        Text((if (member) "내 최고 기록" else "이 기기의 비회원 기록") + " · " + (best?.let(game::label) ?: "—"))
    }
    FeatureError(failure) { retry++ }
    board?.let { standings ->
        var weekly by remember { mutableStateOf(false) }
        Tile("순위") {
            Strip {
                FilterChip(!weekly, { weekly = false }, { Text("전체") })
                FilterChip(weekly, { weekly = true }, { Text("이번 주") })
            }
            val week = standings.weekly
            val mine = if (weekly) week?.personal else standings.personal
            if (weekly && week != null) Text("${week.start} 시작" + (week.previousRank?.let { " · 지난주 ${it}위" } ?: ""))
            mine?.let { Text("내 순위 ${it.rank}위 · ${game.label(it.score)}", color = MaterialTheme.colorScheme.primary) }
            val rows = if (weekly) week?.leaders.orEmpty() else standings.leaders
            if (rows.isEmpty()) Text("등록된 기록이 없습니다.")
            rows.forEach { row ->
                Row {
                    Text("${row.rank}위  ${row.name}", Modifier.weight(1f))
                    Text(game.label(row.score))
                }
            }
        }
    }
}

@Composable
private fun Board(round: Round) {
    val start = remember { TimeSource.Monotonic.markNow() }
    fun elapsed() = start.elapsedNow().inWholeMilliseconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val game = round.game
    LaunchedEffect(round, round.pattern) {
        if (game == Game.SEQUENCE) {
            delay(700)
            for (cell in round.pattern) {
                round.lit = cell
                delay(680)
                round.lit = -1
                delay(240)
            }
            round.accepting = true
        } else while (!round.finished) { round.tick(elapsed()); delay(75) }
    }
    val caption = when (game) {
        Game.SYMBOLS -> "목표  ${round.tiles[round.target]}   ·   ${(round.time + 999) / 1000}초  ·  ${round.points}점"
        Game.PAIRS -> "${round.points} / 8쌍  ·  ${game.label(round.time)}"
        Game.SEQUENCE -> "${round.pattern.size}단계  ·  " + if (round.accepting) "순서대로 누르세요" else "불빛을 기억하세요"
    }
    Text(if (round.finished) "종료  ·  " + game.label(if (game == Game.PAIRS) round.time else round.points) else caption,
        style = MaterialTheme.typography.titleMedium)
    val colors = listOf(0xff255da3, 0xffa64447, 0xff297563, 0xff7451a5)
    for (row in round.tiles.indices.chunked(game.columns)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in row) {
                val active = round.lit == i || round.selected == i
                val fill = when {
                    active -> Color(0xffffcb5c)
                    round.tiles[i].isEmpty() -> Color.Transparent
                    game == Game.SEQUENCE -> Color(colors[i])
                    else -> MaterialTheme.colorScheme.secondaryContainer
                }
                Surface(onClick = { round.hit(i, elapsed()) },
                    modifier = Modifier.weight(1f).height(if (game == Game.SEQUENCE) 94.dp else 64.dp),
                    enabled = round.accepting && !round.finished && round.tiles[i].isNotEmpty(),
                    shape = MaterialTheme.shapes.medium, color = fill) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(round.tiles[i], color = when {
                            active -> Color.Black
                            game == Game.SEQUENCE -> Color.White
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        }, style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
        }
    }
}
