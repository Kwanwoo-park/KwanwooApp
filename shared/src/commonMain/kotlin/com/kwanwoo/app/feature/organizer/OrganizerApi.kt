package com.kwanwoo.app.feature.organizer

import com.kwanwoo.app.core.navigation.roomIdPattern
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.chat.ChatPoll
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable internal class Quiet(val start: String? = null, val end: String? = null)
@Serializable internal class Trash(val id: Long, val title: String, val excerpt: String? = null, val expires: String)
@Serializable internal class Pending(val id: String, val roomId: String, val body: String, val at: String, val failed: Boolean)
@Serializable internal class Report(val title: String, val state: String, val build: String? = null, val updated: String)
@Serializable internal class OrganizerSummary(
    val quiet: Quiet, val trash: List<Trash>, val pending: List<Pending>, val reports: List<Report>, val today: String,
)
@Serializable internal class SavedPost(
    val id: Long, val author: String, val text: String? = null, val folder: String? = null,
    val thumbnailUrl: String? = null,
)
@Serializable internal class Entry(
    val day: String, val kind: String, val title: String, val link: String? = null,
    val startDate: String? = null, val endDate: String? = null,
) {
    // The server expands a period into one entry per date, including across month boundaries.
    fun visibleInOverview(firstDay: String): Boolean =
        startDate == null || endDate == null || day == maxOf(firstDay, startDate)
}
@Serializable internal class Notice(val id: String, val text: String)
@Serializable internal class RoomPlan(val messages: List<Notice>, val polls: List<ChatPoll>, val canConfirm: List<Long>)

internal const val ORGANIZER = "/api/organizer"

internal fun roomPath(id: String): String {
    require(roomIdPattern.matches(id))
    return "/rooms/$id"
}

internal fun ChatPoll.winners(): List<Int> {
    val best = counts.maxOrNull() ?: return emptyList()
    if (!closed || best <= 0 || options.size != counts.size) return emptyList()
    return options.indices.filter { counts[it] == best }
}

internal fun monthAt(day: String, offset: Int): String {
    val index = day.take(4).toInt() * 12 + day.substring(5, 7).toInt() - 1 + offset
    return "${index / 12}-${(index % 12 + 1).toString().padStart(2, '0')}"
}

internal fun validTime(time: String) = Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(time)

internal fun plannedAt(day: String, time: String, now: Instant = Clock.System.now()): String? {
    if (!validTime(time)) return null
    val value = "${day}T$time"
    val at = Instant.parseOrNull("$value:00+09:00") ?: return null
    return value.takeIf { at > now }
}

internal suspend fun KwanwooApi.organize(path: String, data: JsonObjectBuilder.() -> Unit = {}) {
    require(path.startsWith("/") && ".." !in path)
    authorizedRequest(ORGANIZER + path, HttpMethod.Post) {
        header("X-Study-Action", "1")
        setBody(buildJsonObject(data).toString())
    }
}
