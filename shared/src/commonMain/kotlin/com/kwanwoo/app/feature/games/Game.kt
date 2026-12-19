package com.kwanwoo.app.feature.games

import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.actionToken
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlin.random.Random

internal enum class Game(val title: String, val max: Int, val columns: Int) {
    SYMBOLS("기호 찾기", 300, 3), SEQUENCE("순서 기억", 100, 2), PAIRS("합이 10", 86_400_000, 4);

    fun improves(score: Int, best: Int?) = score in 1..max && (best == null || if (this == PAIRS) score < best else score > best)
    fun label(score: Int) = when (this) {
        SYMBOLS -> "${score}점"
        SEQUENCE -> "${score}단계"
        PAIRS -> "${score / 1000}.${(score % 1000).toString().padStart(3, '0')}초"
    }
}

@Serializable internal class Rank(val rank: Long, val name: String = "", val score: Int)
@Serializable internal class Weekly(val start: String, val leaders: List<Rank>, val personal: Rank? = null, val previousRank: Long? = null)
@Serializable internal class Standings(val leaders: List<Rank>, val personal: Rank? = null, val weekly: Weekly? = null)
@Serializable private class GameToken(val headerName: String, val token: String)

internal suspend fun KwanwooApi.standings(game: Game, member: Boolean, score: Int?): Standings {
    val base = "/api/games/${game.name.lowercase()}"
    if (!member) return publicRequest("$base/leaderboard", HttpMethod.Get) {}.body()
    if (score == null) return authorizedGet("$base/leaderboard").body()
    require(score in 1..game.max)
    val csrf = authorizedGet("/api/games/csrf")
    val data = csrf.body<GameToken>()
    require(data.headerName.equals("X-XSRF-TOKEN", true))
    val token = csrf.actionToken("GAMES-CSRF", data.token)
    return authorizedRequest("$base/record", HttpMethod.Put) {
        token.applyTo(this)
        setBody(mapOf("score" to score))
    }.body()
}

internal class Round(val game: Game, private val random: Random = Random.Default, private val save: (Int) -> Unit) {
    private val symbols = listOf("✦", "●", "▲", "◆", "☾", "✚", "♣", "■")
    var tiles by mutableStateOf(emptyList<String>())
        private set
    var target by mutableIntStateOf(-1)
        private set
    var selected by mutableIntStateOf(-1)
        private set
    var pattern by mutableStateOf(emptyList<Int>())
        private set
    var lit by mutableIntStateOf(-1)
    var accepting by mutableStateOf(false)
    var finished by mutableStateOf(false)
        private set
    var points by mutableIntStateOf(0)
        private set
    var time by mutableIntStateOf(0)
        private set
    private var penalty = 0
    private var index = 0

    init {
        when (game) {
            Game.SYMBOLS -> { time = 20000; nextTarget(); accepting = true }
            Game.SEQUENCE -> { tiles = listOf("●", "◆", "▲", "✦"); pattern = listOf(random.nextInt(4)) }
            Game.PAIRS -> {
                tiles = List(8) { random.nextInt(1, 10) }.flatMap { listOf(it, 10 - it) }.shuffled(random).map { it.toString() }
                accepting = true
            }
        }
    }

    private fun nextTarget() {
        target = (0..8).filter { it != target }.random(random)
        val goal = symbols.random(random)
        val rest = symbols - goal
        tiles = List(9) { if (it == target) goal else rest.random(random) }
    }

    fun tick(elapsed: Int) {
        if (finished) return
        when (game) {
            Game.SYMBOLS -> {
                time = (20000 - elapsed - penalty).coerceAtLeast(0)
                if (time == 0 || points == game.max) { finished = true; if (points > 0) save(points) }
            }
            Game.PAIRS -> time = elapsed
            Game.SEQUENCE -> Unit
        }
    }

    fun hit(cell: Int, elapsed: Int) {
        tick(elapsed)
        if (finished || !accepting || tiles.getOrNull(cell).isNullOrEmpty()) return
        when (game) {
            Game.SYMBOLS -> {
                if (target == cell) { points++; nextTarget() } else penalty += 2000
                tick(elapsed)
            }
            Game.SEQUENCE -> {
                if (pattern[index] != cell) { finished = true; return }
                if (++index == pattern.size) {
                    accepting = false
                    points = pattern.size
                    save(points)
                    index = 0
                    if (points == game.max) finished = true else pattern = pattern + random.nextInt(4)
                }
            }
            Game.PAIRS -> when {
                selected < 0 -> selected = cell
                selected == cell -> selected = -1
                else -> {
                    if (tiles[cell].toInt() + tiles[selected].toInt() == 10) {
                        tiles = tiles.mapIndexed { i, value -> if (i == cell || i == selected) "" else value }
                        if (++points == 8) {
                            finished = true
                            if (time <= game.max) save(time.coerceAtLeast(1))
                        }
                    }
                    selected = -1
                }
            }
        }
    }
}
