package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.navigation.FeatureRoute
import kotlin.test.*
import com.kwanwoo.app.feature.organizer.Entry

class StudioTest {
    @Test fun selectedDateSurvivesCalendarViewChanges() {
        val route = FeatureRoute.Studio()
        route.calendarDay = "2028-02-29"
        route.tab = StudioTab.WEEK
        val day = requireNotNull(route.calendarDay)
        val dates = serviceWeek(kotlin.time.Instant.parse(day + "T00:00:00Z"), 0)
        assertEquals("2028-02-28", dates.first())
        assertEquals("2028-03-05", dates.last())
        route.tab = StudioTab.MONTH
        assertEquals(2, monthDistance("2027-12-20", day))
        assertEquals(-2, monthDistance(day, "2027-12-20"))
    }

    @Test fun calendarStartsOnTodayOrFirstUpcomingPlan() {
        val entries = listOf(Entry("2028-02-02", "일기", "기록"), Entry("2028-02-29", "약속", "스터디"))
        assertEquals("2028-02-11", firstScheduleDay("2028-02", "2028-02-11", entries))
        assertEquals("2028-02-29", firstScheduleDay("2028-02", "2028-01-11", entries))
        assertEquals("2028-02-02", firstScheduleDay("2028-02", "2028-01-11", entries.take(1)))
        assertEquals("2028-02-01", firstScheduleDay("2028-02", "2028-01-11", emptyList()))
    }

    @Test fun videoMessagesAreLimitedToKnownInternalTargets() {
        val body = "▶ 눈 덮인 산\n/recommendation?id=31&t=57"
        assertEquals(31L to 57, sharedVideo(body))
        assertNull(sharedVideo("▶ 제목\nhttps://example.test/recommendation?id=31&t=57"))
        assertNull(sharedVideo(body + "&returnUrl=test"))
        assertNull(sharedVideo("▶ 잘못된 시점\n/recommendation?id=31&t=-3"))
    }

    @Test fun openingACommentPreservesTheSeekPosition() {
        val video = FeatureRoute.Videos(id = 31, seconds = 57)
        assertEquals(31, video.id)
        assertEquals(57, video.seconds)
        assertTrue(video.backToList())
        assertNull(video.id)
        assertEquals(0, video.seconds)
    }

    @Test fun studioTabRemembersItsRoomWhenReturningFromPlayback() {
        val studio = FeatureRoute.Studio(StudioTab.ROOMS, room = "team")
        studio.tab = StudioTab.VIDEOS
        assertEquals("team", studio.room)
        assertEquals(StudioTab.VIDEOS, studio.tab)
        studio.selectedRoom = "other"
        studio.tab = StudioTab.CHAT
        assertEquals("other", studio.selectedRoom)
        studio.tab = StudioTab.ROOMS
        assertEquals("other", studio.selectedRoom)
        assertEquals(StudioTab.ROOM_FILES, FeatureRoute.Studio(StudioTab.ROOMS, "team", "RESOURCES").tab)
    }

    @Test
    fun workspaceGroupsCalendarStorageAndRoomSettingsWithoutRequiringBothApis() {
        assertEquals(StudioTab.MONTH.section, StudioTab.WEEK.section)
        assertEquals(StudioTab.ROOMS.section, StudioTab.CHAT.section)
        assertEquals(listOf(StudioTab.TASKS, StudioTab.ASSIGNED, StudioTab.FOCUS),
            StudioTab.menu().filter { it.section == StudioSection.TASKS })
        val archive = StudioTab.menu().filter { it.section == StudioSection.ARCHIVE }
        assertEquals(listOf(StudioTab.FOLDERS, StudioTab.COLLECTION, StudioTab.SAVED, StudioTab.POSTS, StudioTab.NOTES, StudioTab.TRASH), archive)
        assertFalse(StudioTab.menu(organizer = false).any { it.organizer })
        assertEquals(setOf(StudioTab.MONTH, StudioTab.CHAT, StudioTab.FOLDERS, StudioTab.COLLECTION, StudioTab.TRASH, StudioTab.QUIET, StudioTab.REPORTS),
            StudioTab.menu(studio = false).toSet())
    }

    @Test
    fun workspaceKeepsOnlyPersonalToolsAndContextualActions() {
        val member = StudioTab.menu()
        assertEquals(StudioTab.MONTH, member.first())
        assertEquals(listOf(StudioTab.QUIET, StudioTab.REPORTS, StudioTab.MUTED, StudioTab.VIDEOS,
            StudioTab.ROOF), member.filter { it.section == null })
        assertFalse(StudioTab.REACTIONS in member)
    }
}
