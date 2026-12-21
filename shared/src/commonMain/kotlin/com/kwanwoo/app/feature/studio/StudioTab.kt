package com.kwanwoo.app.feature.studio

internal enum class StudioSection(val label: String) {
    TODAY("오늘"), CALENDAR("일정"), TASKS("할 일"), ROOMS("모임"), ARCHIVE("보관함")
}

internal enum class StudioTab(
    val label: String,
    val section: StudioSection? = null,
    val adminOnly: Boolean = false,
    val organizer: Boolean = false,
) {
    MONTH("월간", StudioSection.CALENDAR),
    TODAY("오늘", StudioSection.TODAY),
    WEEK("주간", StudioSection.CALENDAR),
    TASKS("내 할 일", StudioSection.TASKS),
    FOCUS("집중 타이머", StudioSection.TASKS),
    ROOMS("약속", StudioSection.ROOMS),
    ROOM_TASKS("그룹 할 일", StudioSection.ROOMS),
    ROOM_MANAGE("권한·공지", StudioSection.ROOMS),
    CHAT("설정·예약", StudioSection.ROOMS, organizer = true),
    ROOM_FILES("자료함", StudioSection.ROOMS),
    FOLDERS("저장한 글", StudioSection.ARCHIVE, organizer = true),
    SAVED("메시지", StudioSection.ARCHIVE),
    POSTS("내 게시글", StudioSection.ARCHIVE),
    NOTES("메모", StudioSection.ARCHIVE),
    TRASH("메모 휴지통", StudioSection.ARCHIVE, organizer = true),
    QUIET("방해 금지", organizer = true),
    REPORTS("내 버그 신고", organizer = true),
    MUTED("숨긴 작성자"),
    VIDEOS("영상"),
    PLAYLISTS("재생목록"),
    ROOF("옥상"),
    OPS("운영", adminOnly = true),
    ANALYTICS("시청 통계", adminOnly = true),
    REACTIONS("반응");

    fun forTarget(target: String): StudioTab = when {
        this != ROOMS -> this
        target == "TASKS" || target.startsWith("TASK/") -> ROOM_TASKS
        target == "MANAGE" -> ROOM_MANAGE
        target == "RESOURCES" -> ROOM_FILES
        else -> ROOMS
    }

    companion object {
        fun menu(admin: Boolean, studio: Boolean = true, organizer: Boolean = true) = entries.filter {
            when {
                it == REACTIONS || it.adminOnly && !admin -> false
                it.organizer -> organizer
                it == MONTH -> studio || organizer
                else -> studio
            }
        }
    }
}
