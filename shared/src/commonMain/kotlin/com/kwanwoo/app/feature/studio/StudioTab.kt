package com.kwanwoo.app.feature.studio

internal enum class StudioTab(val label: String, val adminOnly: Boolean = false) {
    MONTH("월간 회고"),
    TODAY("오늘"),
    WEEK("주간 일정"),
    FOCUS("집중"),
    TASKS("내 할 일"),
    SAVED("저장 메시지"),
    POSTS("게시글"),
    NOTES("메모"),
    ROOMS("모임 · 그룹 할 일"),
    MUTED("숨김"),
    VIDEOS("영상"),
    PLAYLISTS("재생목록"),
    ROOF("옥상"),
    OPS("운영", adminOnly = true),
    ANALYTICS("시청 통계", adminOnly = true),
    REACTIONS("반응");

    companion object {
        // Reactions need a specific message or post and have no standalone tab.
        fun menu(admin: Boolean) = entries.filter { it != REACTIONS && (admin || !it.adminOnly) }
    }
}
