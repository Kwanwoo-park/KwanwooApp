package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.core.network.serverStorage
import com.kwanwoo.app.ui.model.Screen
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Store navigation identifiers only. Content, permissions and membership are always reloaded.
@Serializable
internal data class SavedLocation(
    val owner: Long,
    val server: String,
    val tab: Screen,
    val room: String? = null,
    val post: Long? = null,
    val comments: Boolean = false,
    val comment: Long? = null,
    val reply: Long? = null,
    val section: String? = null,
    val week: Int = 0,
) {
    fun feature(): FeatureRoute? = when (section) {
        "week" -> FeatureRoute.Week().also { it.offset = week.coerceIn(0, 52) }
        "saved" -> FeatureRoute.SavedBoards
        "collection" -> FeatureRoute.Collection
        "reviews" -> FeatureRoute.BookReviews
        "reports" -> FeatureRoute.Reports
        "diary" -> FeatureRoute.Diary()
        else -> null
    }

    companion object {
        fun decode(raw: String, owner: Long): SavedLocation? =
            runCatching { Json.decodeFromString<SavedLocation>(raw) }.getOrNull()?.takeIf {
                it.owner == owner && owner > 0 && it.server == serverStorage("navigation") && it.tab.baseTab() == it.tab
            }
    }
}

private fun Screen.baseTab() = when (this) {
    Screen.ChatRoom -> Screen.Chats
    Screen.PostDetail -> Screen.Feed
    Screen.MemberDetail -> Screen.Search
    Screen.AccountTransactions -> Screen.Account
    else -> this
}

internal fun AppNavigation.saveLocation(owner: Long, roomId: String?): String {
    val page = postPage?.takeIf { screen == Screen.PostDetail }
    val sheet = (postSheet as? PostSheet.Comments)?.takeIf { it.postId == page?.id }
    val feature = features.lastOrNull()
    val section = when (feature) {
        is FeatureRoute.Week -> "week"
        FeatureRoute.SavedBoards -> "saved"
        FeatureRoute.Collection -> "collection"
        FeatureRoute.BookReviews -> "reviews"
        FeatureRoute.Reports -> "reports"
        is FeatureRoute.Diary -> "diary"
        else -> null
    }
    val point = SavedLocation(
        owner = owner,
        server = serverStorage("navigation"),
        tab = (page?.backScreen ?: screen).baseTab(),
        room = roomId.takeIf { screen == Screen.ChatRoom },
        post = page?.id,
        comments = sheet != null,
        comment = sheet?.state?.commentId,
        reply = sheet?.state?.replyId,
        section = section,
        week = (feature as? FeatureRoute.Week)?.offset ?: 0,
    )
    return Json.encodeToString(point)
}
