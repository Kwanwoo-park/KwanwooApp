package com.kwanwoo.app.feature.hub

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.data.KwanwooApi
import kotlinx.serialization.Serializable
import com.kwanwoo.app.feature.studio.studio
import com.kwanwoo.app.feature.studio.str
import com.kwanwoo.app.feature.studio.num
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.CancellationException

@Serializable
internal data class HubItem(val type: String, val id: String, val label: String, val detail: String? = null, val messageId: String? = null)

@Serializable
internal data class HubSection(val title: String, val items: List<HubItem>)

internal suspend fun KwanwooApi.loadHub(query: String): List<HubSection> {
    val sections = mobileRead<List<HubSection>>(MobileFeature.HUB, "/api/member/hub", mapOf("query" to query.trim()))
        ?: throw ApiException("현재 서버에서는 오늘 이어서 하기를 사용할 수 없습니다.", 404)
    if (query.isNotBlank() || MobileFeature.STUDIO.key !in serverFeatures.value) return sections
    val videos = try {
        studio("/videos?mode=resume").jsonArray.take(4).map { item ->
            val v = item.jsonObject
            val at = v.num("elapsed")
            HubItem("VIDEO",v.str("id"),v.str("title"),"${at/60}분 ${at%60}초부터 이어보기")
        }
    } catch (ex: CancellationException) {
        throw ex
    } catch (_: Exception) {
        emptyList()
    }
    return if (videos.isEmpty()) sections else sections + HubSection("보던 영상", videos)
}
