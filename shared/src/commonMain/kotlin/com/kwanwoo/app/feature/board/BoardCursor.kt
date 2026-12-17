package com.kwanwoo.app.feature.board

import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.nextPageIndex

// Both feeds keep the page number for older servers. Pass the server's sort key through unchanged.
internal data class BoardCursor(val page: Int = 0, val before: String? = null) {
    fun next(response: BoardLoadResponse): BoardCursor? {
        if (response.boards.isEmpty()) return null
        val index = nextPageIndex(page, response.nextCursor) ?: return null
        val key = response.nextBefore?.takeIf { it.isNotBlank() }
        if (key != null && key == before) return null
        return BoardCursor(index, key)
    }
}
