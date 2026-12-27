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

@Serializable
internal data class HubItem(val type: String, val id: String, val label: String, val detail: String? = null, val messageId: String? = null)

@Serializable
internal data class HubSection(val title: String, val items: List<HubItem>)

internal enum class HubScope(val label: String, val personal: Boolean = false) {
    ALL("전체"), BOARD("게시글"), MEMBER("회원"), SAVED("저장한 글", true), CHAT("대화"),
    TODO("할 일", true), MEMO("메모", true), DIARY("일기"), VIDEO("영상")
}

private val hubJson = Json { ignoreUnknownKeys = true }

internal data class HubResult(val sections: List<HubSection>, val partial: Boolean)

private fun homePreview(sections: List<HubSection>): List<HubSection> {
    val items = sections.flatMap { it.items }
    fun take(type: String, label: String, limit: Int = 2) =
        items.filter { it.type == type }.take(limit).map { item ->
            item.copy(detail = listOfNotNull(label, item.detail?.takeIf { it.isNotBlank() }).joinToString(" · "))
        }
    return listOf(
        HubSection("주요 일정", take("TODAY", "오늘 할 일") + take("MEETING", "약속") + take("OVERDUE", "기한 지남", 1)),
        HubSection("최근 활동", take("CHAT", "답장") + take("MEMO", "메모")),
    ).filter { it.items.isNotEmpty() }
}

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
    return HubResult(if (q.isEmpty()) homePreview(sections) else sections, failure != null)
}
