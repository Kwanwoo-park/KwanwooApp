package com.kwanwoo.app.feature.board

import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.studio.encoded
import com.kwanwoo.app.feature.studio.studio
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
internal data class BoardReactions(val counts: Map<String, Long>, val mine: String? = null)

internal suspend fun KwanwooApi.boardReactions(id: Long, emoji: String? = null): BoardReactions {
    val path = "/reactions/board/$id"
    val response = if (emoji == null) studio(path) else studio("$path?emoji=" + emoji.encoded(), "PUT")
    return Json.decodeFromJsonElement(response)
}
