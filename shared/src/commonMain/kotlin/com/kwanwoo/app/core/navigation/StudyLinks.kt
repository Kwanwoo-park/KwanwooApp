package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.feature.studio.StudioTab
import io.ktor.http.Url

internal val roomIdPattern = Regex("[a-zA-Z0-9_-]{1,128}")
internal val traceFormat = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

private fun Url.one(name: String) = parameters.getAll(name)?.singleOrNull()
private fun Url.positive(name: String) = one(name)?.toLongOrNull()?.takeIf { it > 0 }

// Only interpret known same-site destinations. Never pass a server-provided URL to the player.
internal fun studyFeature(source: String, admin: Boolean): FeatureRoute? {
    val url = secureStudyUrl(source) ?: return null
    return when (url.encodedPath) {
        "/games" -> FeatureRoute.Games
        "/playground" -> FeatureRoute.Roof(watch = url.one("club") == "watch")
        "/organizer" -> FeatureRoute.Organizer()
        "/portfolio", "/portfolio/" -> FeatureRoute.Portfolio
        "/admin/administrator", "/admin/report", "/admin/appeal", "/admin/redis", "/admin/event-logs",
        "/admin/system/incidents", "/admin/report/bugs" -> if (admin) FeatureRoute.Admin(url.encodedPath +
            url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()) else null
        "/diary/write" -> url.positive("id")?.let { FeatureRoute.Diary(it) }
        "/todo" -> url.positive("task")?.let { FeatureRoute.SelectedTodo(it) }
        "/todo/week" -> FeatureRoute.Week()
        "/recommendation" -> {
            if ("page" in url.parameters && (url.one("page")?.toIntOrNull() ?: -1) < 0) return null
            val id = url.positive("id")?.takeIf { it <= Int.MAX_VALUE } ?: return null
            val seconds = if ("t" in url.parameters) {
                url.one("t")?.toIntOrNull()?.takeIf { it in 0..3599999 } ?: return null
            } else 0
            FeatureRoute.Videos(id.toInt(), seconds).apply {
                page = url.one("page")?.toIntOrNull() ?: 0
                saved = url.one("saved") == "true"
            }
        }
        "/studio" -> when (url.fragment) {
            "rooms" -> {
                val room = url.one("room")?.takeIf(roomIdPattern::matches) ?: return null
                if ("meeting" in url.parameters && "task" in url.parameters) return null
                val target = when {
                    "meeting" in url.parameters -> "MEETING/" + (url.positive("meeting") ?: return null)
                    "task" in url.parameters -> "TASK/" + (url.positive("task") ?: return null)
                    else -> ""
                }
                FeatureRoute.Studio(StudioTab.ROOMS, room, target)
            }
            "week" -> FeatureRoute.Studio(StudioTab.WEEK)
            "month" -> FeatureRoute.Studio(StudioTab.MONTH)
            "ops" -> if (admin) FeatureRoute.Studio(StudioTab.OPS,
                target = url.one("trace")?.takeIf(traceFormat::matches).orEmpty()) else null
            else -> null
        }
        else -> null
    }
}
