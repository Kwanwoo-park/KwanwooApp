package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.decodeHtml
import com.kwanwoo.app.core.network.htmlOptions
import com.kwanwoo.app.core.network.loadMemberPage
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.core.network.secureRedirect
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable

internal data class AdminChatRoom(val number: Int, val roomId: String, val name: String, val participantCount: Long)

@Serializable
private data class AdminRoomList(val rooms: List<RoomRow>, val offset: Int = 0, val hasNext: Boolean = false) {
    fun rows() = rooms.mapIndexed { index, room ->
        AdminChatRoom(offset + index + 1, room.roomId, room.name, room.participantCount)
    }
}

internal data class AdminRoomPage(val rows: List<AdminChatRoom>, val hasNext: Boolean)

internal suspend fun KwanwooApi.adminRoomPage(query: String, page: Int): AdminRoomPage {
    val result = mobileRead<AdminRoomList>(
        MobileFeature.ADMIN_ROOM_PAGES, "/api/admin/chat/rooms",
        mapOf("query" to query.trim(), "page" to page.toString()),
    )
    if (result != null) return AdminRoomPage(result.rows(), result.hasNext)
    val legacy = loadAdminChatRooms().filter { it.name.contains(query.trim(), ignoreCase = true) || it.roomId == query.trim() }
    return AdminRoomPage(legacy, false)
}

@Serializable
private data class RoomRow(val roomId: String, val name: String, val participantCount: Long)

// Legacy servers expose this directory through the chat list page.
private val adminChatBody = Regex(
    """<div\b[^>]*\baria-labelledby=["']admin-chat-list-title["'][^>]*>\s*<table\b[^>]*>\s*<thead\b[^>]*>.*?</thead>\s*<tbody\b[^>]*>(.*?)</tbody>""",
    htmlOptions,
)
private val adminChatRow = Regex(
    """<tr\b[^>]*>\s*<td\b[^>]*>\s*<span\b[^>]*>\s*(\d+)\s*</span>\s*</td>\s*""" +
        """<td\b[^>]*>\s*<a\b[^>]*\bhref=["']([^"']+)["'][^>]*>([^<]*)</a>\s*</td>\s*""" +
        """<td\b[^>]*>\s*<span\b[^>]*>\s*(\d+)\s*</span>\s*</td>\s*</tr>\s*""",
    htmlOptions,
)

internal suspend fun KwanwooApi.loadAdminChatRooms(): List<AdminChatRoom> {
    val result = mobileRead<AdminRoomList>(MobileFeature.ADMIN_ROOMS, "/api/admin/chat/rooms")
    if (result != null) return result.rows()
    val response = loadMemberPage("/chat/chatList")
    if (response.secureRedirect()?.encodedPath == "/member/login") throw ApiException("로그인이 필요합니다", 401)
    return parseAdminChatRooms(response.bodyAsText())
}

internal fun parseAdminChatRooms(html: String): List<AdminChatRoom> {
    val body = adminChatBody.find(html)?.groupValues?.get(1)?.trim()
        ?: throw ApiException("관리자 채팅방 목록을 불러오지 못했습니다")
    return buildList {
        var offset = 0
        while (offset < body.length) {
            val row = adminChatRow.matchAt(body, offset) ?: throw ApiException("채팅방 정보를 읽지 못했습니다")
            val (number, href, name, count) = row.destructured
            val link = href.decodeHtml()
            val path = if (link.startsWith("chatRoom?")) "/chat/$link" else link
            val roomId = secureStudyUrl(path)?.let(::chatRoomId) ?: throw ApiException("채팅방 링크를 읽지 못했습니다")
            add(AdminChatRoom(number.toInt(), roomId, name.decodeHtml(), count.toLong()))
            offset = row.range.last + 1
        }
    }
}
