package com.kwanwoo.app.feature.hub

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.encoded
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
internal data class HubItem(val type: String, val id: String, val label: String, val detail: String? = null, val messageId: String? = null)

@Serializable
internal data class HubSection(val title: String, val items: List<HubItem>)

internal enum class HubScope(val label: String, val personal: Boolean = false) {
    ALL("전체"), BOARD("게시글"), MEMBER("회원"), SAVED("저장한 글", true), CHAT("대화"),
    TODO("할 일", true), MEMO("메모", true), DIARY("일기"), VIDEO("영상")
}

private val hubJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal data class HubResult(val sections: List<HubSection>, val partial: Boolean, val layout: HomeLayout? = null)

// WorkspaceService persists these indices even when a section has no items.
internal enum class HomeSection(val title: String) {
    TODAY("오늘 할 일"), OVERDUE("기한이 지난 할 일"), CHAT("내 메시지에 온 답장"), MEMO("최근 편집한 메모"),
    MEETING("다가오는 약속"), TASK("내 그룹 할 일"), VIDEO("보던 영상"),
}

@Serializable
internal data class HomeLayout(
    val order: List<Int> = HomeSection.entries.indices.toList(),
    val hidden: List<Int> = emptyList(),
) {
    init {
        require(order.sorted() == HomeSection.entries.indices.toList() && order.containsAll(hidden))
    }

    fun move(from: Int, to: Int) = copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    fun toggle(id: Int) = copy(hidden = if (id in hidden) hidden - id else hidden + id)
}

internal suspend fun KwanwooApi.saveHomeLayout(layout: HomeLayout) {
    studio("/layout", "PUT", hubJson.encodeToJsonElement(layout))
}

private fun homePreview(sections: List<HubSection>, layout: HomeLayout): List<HubSection> {
    val items = sections.flatMap { it.items }
    return layout.order.filterNot { it in layout.hidden }.map { index ->
        val section = HomeSection.entries[index]
        HubSection(section.title, items.filter { it.type == section.name }.take(2))
    }.filter { it.items.isNotEmpty() }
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
    if (q.isNotEmpty()) return HubResult(sections, failure != null)
    val layout = if (extended) hubJson.decodeFromJsonElement<HomeLayout>(studio("/layout")) else null
    return HubResult(homePreview(sections, layout ?: HomeLayout()), failure != null, layout)
}
