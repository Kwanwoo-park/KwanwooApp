package com.kwanwoo.app.core.time

import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

// The server groups calendar entries and weekly totals by Korean dates, even while travelling.
private val koreaOffset = 9.hours
private val monthPattern = Regex("[0-9]{4}-(0[1-9]|1[0-2])")

internal fun String.shortDate(): String = take(16).replace("T", " ")

private fun koreanTimestamp(epoch: Long): String = (Instant.fromEpochMilliseconds(epoch) + koreaOffset).toString()
internal fun koreanTime(epoch: Long): String = koreanTimestamp(epoch).shortDate()
internal fun koreanClockTime(epoch: Long): String = koreanTimestamp(epoch).substring(11, 19)

internal fun serviceDay(now: Instant = Clock.System.now()): String = (now + koreaOffset).toString().take(10)

internal fun serviceWeek(now: Instant, offset: Int): List<String> {
    val day = (now + koreaOffset).epochSeconds.floorDiv(86400L)
    val monday = day - (day + 3).mod(7) + offset * 7L
    return List(7) { Instant.fromEpochSeconds((monday + it) * 86400).toString().take(10) }
}

internal fun validMonth(value: String, minimum: String = "0001-01"): Boolean =
    value in minimum.."9999-12" && monthPattern.matches(value)

private fun monthIndex(date: String): Int = date.take(4).toInt() * 12 + date.substring(5, 7).toInt() - 1

internal fun monthDistance(from: String, to: String): Int = monthIndex(to) - monthIndex(from)

internal fun monthAt(day: String, offset: Int): String {
    val index = monthIndex(day) + offset
    return "${(index / 12).toString().padStart(4, '0')}-${(index % 12 + 1).toString().padStart(2, '0')}"
}

// These are calendar labels, independent of the device time zone. Epoch day zero was a Thursday.
internal fun monthWeeks(month: String): List<List<String>> {
    val first = runCatching { Instant.parse("$month-01T00:00:00Z") }.getOrNull() ?: return emptyList()
    val offset = (first.epochSeconds.floorDiv(86400L) + 4).mod(7)
    val dates = List(31) { (first + it.days).toString().take(10) }.takeWhile { it.startsWith(month) }
    val trailing = (7 - (offset + dates.size) % 7) % 7
    return (List(offset) { "" } + dates + List(trailing) { "" }).chunked(7)
}
