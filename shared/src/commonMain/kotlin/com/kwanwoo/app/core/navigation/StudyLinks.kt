package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.feature.account.PaymentPage
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.todo.TodoDueFilter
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
        "/studio", "/organizer" -> if (url.encodedPath == "/studio" && url.fragment == "ops") {
            if (admin) FeatureRoute.Admin(url.adminOperationsPath()) else null
        } else url.workspace()
        "/admin/operations" -> if (admin) FeatureRoute.Admin(url.adminOperationsPath()) else null
        "/admin/recommendation" -> if (admin) FeatureRoute.Videos(admin = true) else null
        "/account/payments" -> url.paymentPage()?.let { FeatureRoute.Payments(it) }
        "/board/bookmarks" -> FeatureRoute.Studio(StudioTab.FOLDERS)
        "/collection" -> FeatureRoute.Studio(StudioTab.COLLECTION)
        "/bug-report" -> if (url.fragment == "history") FeatureRoute.Studio(StudioTab.REPORTS) else FeatureRoute.BugReport
        "/appeal" -> FeatureRoute.AppealHistory
        "/report/my" -> FeatureRoute.Reports
        "/forbidden/list" -> FeatureRoute.WordRequest
        "/report" -> FeatureRoute.WordRequest.takeIf { url.one("targetType") == "FORBIDDEN_WORD" }
        "/board/purchases" -> {
            val page = if ("page" in url.parameters) url.one("page")?.toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE } ?: return null else 0
            FeatureRoute.Purchases(page)
        }
        "/board/all", "/admin/administrator", "/admin/menu", "/admin/memberCheck", "/admin/login-sessions",
        "/admin/login-security", "/admin/recovery-codes",
        "/admin/account/transactions", "/admin/forbidden/word/list", "/admin/forbidden/word/apply", "/admin/ip-blocks",
        "/admin/report", "/admin/report/process", "/admin/report/history", "/admin/appeal", "/admin/redis",
        "/admin/event-logs", "/admin/files", "/admin/kafka", "/admin/service-review",
        "/admin/system/incidents", "/admin/report/bugs" -> if (admin) FeatureRoute.Admin(url.encodedPath +
            url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()) else null
        "/diary/list" -> FeatureRoute.Diary()
        "/diary/write" -> url.positive("id")?.let { FeatureRoute.Diary(it) }
        "/todo" -> when {
            "task" in url.parameters -> url.positive("task")?.let { FeatureRoute.SelectedTodo(it) }
            url.fragment == "group" -> FeatureRoute.Studio(StudioTab.ASSIGNED)
            url.fragment == "focus" -> FeatureRoute.Studio(StudioTab.FOCUS)
            url.fragment in listOf("", "personal") -> url.personalTodos()
            else -> null
        }
        "/todo/week" -> FeatureRoute.Week().apply {
            offset = url.one("weeksAgo")?.toIntOrNull()?.takeIf { it in 0..52 } ?: 0
        }
        "/recommendation" -> {
            if ("page" in url.parameters && (url.one("page")?.toIntOrNull() ?: -1) < 0) return null
            val id = url.positive("id")?.takeIf { it <= Int.MAX_VALUE } ?: return null
            val seconds = if ("t" in url.parameters) {
                url.one("t")?.toIntOrNull()?.takeIf { it in 0..3599999 } ?: return null
            } else null
            FeatureRoute.Videos(id.toInt(), seconds).apply {
                page = url.one("page")?.toIntOrNull() ?: 0
                saved = url.one("saved") == "true"
            }
        }
        else -> null
    }
}

private fun Url.personalTodos(): FeatureRoute? {
    val due = if ("due" !in parameters) null else when (one("due")) {
        "TODAY" -> TodoDueFilter.TODAY
        "OVERDUE" -> TodoDueFilter.OVERDUE
        else -> return null
    }
    if ("date" in parameters) {
        val date = one("date")?.takeIf { it.length == 10 && (it.take(4).toIntOrNull() ?: 0) in 1900..2100 &&
            kotlin.time.Instant.parseOrNull(it + "T00:00:00Z")?.toString()?.take(10) == it } ?: return null
        return FeatureRoute.QuickTodo(date, due)
    }
    return if (due == null) FeatureRoute.Studio(StudioTab.TASKS) else FeatureRoute.WidgetTodos(due)
}

private fun Url.paymentPage(): PaymentPage? {
    if ("support" in parameters) {
        val member = positive("support") ?: return null
        val board = if ("board" in parameters) positive("board") ?: return null else null
        return PaymentPage.Send(member, board)
    }
    if ("bill" in parameters) return positive("bill")?.let { PaymentPage.Bill(it) }
    if ("room" in parameters) {
        val room = one("room")?.takeIf(roomIdPattern::matches) ?: return null
        if ("meeting" in parameters) return positive("meeting")?.let { PaymentPage.Create(room, it) }
        return PaymentPage.Bills(room)
    }
    if ("tab" !in parameters) return PaymentPage.Received
    return when (one("tab")) {
        "received" -> PaymentPage.Received
        "sent" -> PaymentPage.Sent
        "settings" -> PaymentPage.Settings
        "splits" -> PaymentPage.Bills()
        else -> null
    }
}

internal fun Url.adminOperationsPath(): String {
    val trace = one("trace")?.takeIf(traceFormat::matches)
    return if (trace == null) "/admin/operations" else "/admin/operations?trace=$trace"
}

private fun Url.workspace(): FeatureRoute.Studio? {
    val key = if (encodedPath == "/organizer") when (val legacy = one("tab")) {
        "rooms" -> "chat"
        "folders", "trash", "quiet", "reports" -> legacy
        else -> "month"
    } else fragment
    if (key.startsWith("challenges/")) {
        val code = key.substringAfter('/').takeIf(traceFormat::matches) ?: return null
        return FeatureRoute.Studio(StudioTab.CHALLENGES, target = code)
    }
    if (key.startsWith("templates/")) {
        val code = key.substringAfter('/').takeIf(traceFormat::matches) ?: return null
        return FeatureRoute.Studio(StudioTab.TEMPLATES, target = code)
    }
    if (key.startsWith("projects/")) {
        val id = key.substringAfter('/').toLongOrNull()?.takeIf { it > 0 } ?: return null
        return FeatureRoute.Studio(StudioTab.PROJECTS, target = id.toString())
    }
    val tab = when (key) {
        "activity" -> StudioTab.ACTIVITY
        "profile" -> StudioTab.PROFILE
        "challenges" -> StudioTab.CHALLENGES
        "store" -> StudioTab.STORE
        "projects" -> StudioTab.PROJECTS
        "templates" -> StudioTab.TEMPLATES
        "", "today" -> StudioTab.TODAY
        "month" -> StudioTab.MONTH
        "week" -> StudioTab.WEEK
        "tasks" -> StudioTab.TASKS
        "focus" -> StudioTab.FOCUS
        "rooms" -> StudioTab.ROOMS
        "chat" -> StudioTab.CHAT
        "folders" -> StudioTab.FOLDERS
        "collection" -> StudioTab.COLLECTION
        "saved" -> StudioTab.SAVED
        "posts" -> StudioTab.POSTS
        "notes" -> StudioTab.NOTES
        "trash" -> StudioTab.TRASH
        "quiet" -> StudioTab.QUIET
        "reports" -> StudioTab.REPORTS
        "muted" -> StudioTab.MUTED
        else -> return null
    }
    val room = if (tab in listOf(StudioTab.ROOMS, StudioTab.CHAT) && "room" in parameters) {
        one("room")?.takeIf(roomIdPattern::matches) ?: return null
    } else ""
    val target = when (tab) {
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
    return FeatureRoute.Studio(tab, room, target, review = tab == StudioTab.MONTH && one("review") == "1").apply {
        calendarDay = one("date")?.takeIf { kotlin.time.Instant.parseOrNull(it + "T00:00:00Z")?.toString()?.take(10) == it }
    }
}
