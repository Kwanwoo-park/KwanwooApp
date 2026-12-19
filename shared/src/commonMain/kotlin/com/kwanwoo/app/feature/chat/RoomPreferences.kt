package com.kwanwoo.app.feature.chat

import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.data.KwanwooApi
import kotlinx.serialization.Serializable

@Serializable
internal data class RoomPreference(
    val roomId: String,
    val placement: String = "NORMAL",
    val notice: String? = null,
    val noticeId: String? = null,
    val name: String = "",
    val bypassQuiet: Boolean = false,
)

internal suspend fun KwanwooApi.roomPreferences(): List<RoomPreference> =
    mobileRead<List<RoomPreference>>(MobileFeature.ORGANIZER, "/api/organizer/rooms").orEmpty()
