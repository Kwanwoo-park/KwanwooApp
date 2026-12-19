package com.kwanwoo.app.feature.games

import kotlin.random.Random
import kotlin.test.*

class RoundTest {
    @Test fun wrongSymbolsShortenRoundAndFinalScoreIsSavedOnce() {
        val scores = mutableListOf<Int>()
        val round = Round(Game.SYMBOLS, Random(42)) { scores.add(it) }
        assertEquals(1, round.tiles.count { it == round.tiles[round.target] })
        round.hit(round.target, 100)
        round.hit((round.target + 1) % 9, 1000)
        assertEquals(17_000, round.time)
        round.hit(round.target, 18_000)
        round.tick(19_000)
        assertTrue(round.finished)
        assertEquals(listOf(1), scores)
    }

    @Test fun sequenceAcceptsInputOnlyAfterPlaybackAndKeepsLastCompletedStage() {
        val scores = mutableListOf<Int>()
        val round = Round(Game.SEQUENCE, Random(12)) { scores.add(it) }
        round.hit(round.pattern.first(), 0)
        assertTrue(scores.isEmpty())
        round.accepting = true
        round.hit(round.pattern.first(), 1)
        assertEquals(2, round.pattern.size)
        assertFalse(round.accepting)
        round.accepting = true
        round.hit((round.pattern.first() + 1) % 4, 1000)
        assertTrue(round.finished)
        assertEquals(listOf(1), scores)
    }

    @Test fun everyPairsBoardIsSolvableAndShorterTimesWin() {
        repeat(20) { seed ->
            val scores = mutableListOf<Int>()
            val round = Round(Game.PAIRS, Random(seed)) { scores.add(it) }
            repeat(8) { step ->
                val first = round.tiles.indexOfFirst(String::isNotEmpty)
                val second = round.tiles.indices.first { i ->
                    i != first && round.tiles[i].toIntOrNull() == 10 - round.tiles[first].toInt()
                }
                round.hit(first, step * 1000)
                round.hit(second, step * 1000 + 500)
            }
            assertTrue(round.finished)
            assertTrue(round.tiles.all(String::isEmpty))
            assertEquals(listOf(7500), scores)
        }
        assertTrue(Game.PAIRS.improves(100, 110))
        assertFalse(Game.PAIRS.improves(0, 110))
        assertFalse(Game.SYMBOLS.improves(100, 110))
        assertFalse(Game.SEQUENCE.improves(101, 80))
    }
}
