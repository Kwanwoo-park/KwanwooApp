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
        "/playground" -> FeatureRoute.Roof(watch = url.one("club") == "watch")
        "/organizer", "/studio" -> url.workspace(admin)
        "/portfolio", "/portfolio/" -> FeatureRoute.Portfolio
        "/admin/recommendation" -> if (admin) FeatureRoute.Videos(admin = true) else null
        "/report/my" -> FeatureRoute.Reports
        "/forbidden/list" -> FeatureRoute.WordRequest
        "/report" -> FeatureRoute.WordRequest.takeIf { url.one("targetType") == "FORBIDDEN_WORD" }
        "/board/purchases" -> {
            val page = if ("page" in url.parameters) url.one("page")?.toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE } ?: return null else 0
            FeatureRoute.Purchases(page)
        }
        "/board/all", "/admin/administrator", "/admin/menu", "/admin/memberCheck", "/admin/login-sessions",
        "/admin/account/transactions", "/admin/forbidden/word/list", "/admin/forbidden/word/apply", "/admin/ip-blocks",
        "/admin/report", "/admin/report/process", "/admin/report/history", "/admin/appeal", "/admin/redis",
        "/admin/event-logs", "/admin/files", "/admin/kafka", "/admin/service-review",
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
        else -> null
    }
}

private fun Url.workspace(admin: Boolean): FeatureRoute.Studio? {
    val key = if (encodedPath == "/organizer") when (val legacy = one("tab")) {
        "rooms" -> "chat"
        "folders", "trash", "quiet", "reports" -> legacy
        else -> "month"
    } else fragment
    val tab = when (key) {
        "", "today" -> StudioTab.TODAY
        "month" -> StudioTab.MONTH
        "week" -> StudioTab.WEEK
        "tasks" -> StudioTab.TASKS
        "focus" -> StudioTab.FOCUS
        "rooms" -> StudioTab.ROOMS
        "chat" -> StudioTab.CHAT
        "folders" -> StudioTab.FOLDERS
        "saved" -> StudioTab.SAVED
        "posts" -> StudioTab.POSTS
        "notes" -> StudioTab.NOTES
        "trash" -> StudioTab.TRASH
        "quiet" -> StudioTab.QUIET
        "reports" -> StudioTab.REPORTS
        "muted" -> StudioTab.MUTED
        "ops" -> if (admin) StudioTab.OPS else return null
        else -> return null
    }
    val room = if (tab in listOf(StudioTab.ROOMS, StudioTab.CHAT) && "room" in parameters) {
        one("room")?.takeIf(roomIdPattern::matches) ?: return null
    } else ""
    val target = when (tab) {
        StudioTab.OPS -> one("trace")?.takeIf(traceFormat::matches).orEmpty()
        StudioTab.ROOMS -> when {
            "meeting" in parameters && "task" in parameters -> return null
            "meeting" in parameters || "task" in parameters -> {
                if (room.isEmpty()) return null
                val type = if ("meeting" in parameters) "meeting" else "task"
                type.uppercase() + "/" + (positive(type) ?: return null)
            }
            one("section") == "manage" -> "MANAGE"
            one("section") == "tasks" -> "TASKS"
            else -> "MEETINGS"
        }
        else -> ""
    }
    return FeatureRoute.Studio(tab, room, target).apply {
        calendarDay = one("date")?.takeIf { kotlin.time.Instant.parseOrNull(it + "T00:00:00Z")?.toString()?.take(10) == it }
    }
}
