package com.kwanwoo.app.feature.hub

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.studio.encoded
import com.kwanwoo.app.feature.studio.studio
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

@Serializable
internal data class HubItem(val type: String, val id: String, val label: String, val detail: String? = null, val messageId: String? = null)

@Serializable
internal data class HubSection(val title: String, val items: List<HubItem>)

internal enum class HubScope(val label: String, val personal: Boolean = false) {
    ALL("전체"), SAVED("저장한 글", true), TODO("할 일", true), MEMO("메모", true),
    BOARD("게시글·댓글"), CHAT("대화"), DIARY("일기"), MEMBER("프로필"), VIDEO("추천 영상")
}

internal val homeTitles = listOf("오늘 마감", "기한이 지난 할 일", "내 메시지에 온 답장", "최근 편집한 메모", "다가오는 약속", "내 그룹 할 일", "보던 영상")

@Serializable
internal data class HubLayout(val order: List<Int>, val hidden: List<Int>) {
    init {
        require(order.sorted() == homeTitles.indices.toList() && order.containsAll(hidden))
    }

    fun arrange(sections: List<HubSection>) = sections
        .filterNot { homeTitles.indexOf(it.title) in hidden }
        .sortedBy { order.indexOf(homeTitles.indexOf(it.title)).takeIf { index -> index >= 0 } ?: order.size }

    fun move(index: Int, by: Int) = copy(order = order.toMutableList().apply { add(index + by, removeAt(index)) })
}

private val hubJson = Json { ignoreUnknownKeys = true }

internal suspend fun KwanwooApi.homeLayout() = hubJson.decodeFromJsonElement<HubLayout>(studio("/layout"))
internal suspend fun KwanwooApi.saveHomeLayout(layout: HubLayout) {
    studio("/layout", "PUT", Json.encodeToJsonElement(layout))
}

internal data class HubResult(val sections: List<HubSection>, val layout: HubLayout?, val partial: Boolean)

internal suspend fun KwanwooApi.loadHub(query: String, scope: HubScope = HubScope.ALL): HubResult {
    val q = query.trim()
    val extended = supports(MobileFeature.STUDIO)
    val filter = if (q.isEmpty() || !extended) HubScope.ALL else scope
    val sections = mutableListOf<HubSection>()
    var failure: Exception? = null
    var loaded = false
    suspend fun fetch(block: suspend () -> List<HubSection>) {
        try {
            sections += block()
            loaded = true
        } catch (e: Exception) {
            if (e is CancellationException || (e as? ApiException)?.statusCode == 401) throw e
            failure = e
        }
    }
    if (filter == HubScope.ALL || filter.personal) fetch {
        val params = buildMap {
            put("query", q)
            if (filter != HubScope.ALL) put("scope", filter.name)
        }
        mobileRead<List<HubSection>>(MobileFeature.HUB, "/api/member/hub", params)
            ?: throw ApiException("현재 서버에서는 오늘 이어서 하기를 사용할 수 없습니다.", 404)
    }
    if (extended && !filter.personal) fetch {
        val path = if (q.isEmpty()) "/discover" else "/discover?query=${q.encoded()}&scope=${filter.name}"
        hubJson.decodeFromJsonElement<List<HubSection>>(studio(path))
    }
    if (!loaded) throw checkNotNull(failure)
    val layout = if (extended && q.isEmpty()) try {
        homeLayout()
    } catch (e: Exception) {
        if (e is CancellationException || (e as? ApiException)?.statusCode == 401) throw e
        if ((e as? ApiException)?.statusCode != 404) failure = e
        null
    } else null
    return HubResult(layout?.arrange(sections) ?: sections, layout, failure != null)
}
