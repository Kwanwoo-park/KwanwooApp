package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.feature.admin.Section
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.feature.notification.NotificationDestination
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.todo.TodoDueFilter
import com.kwanwoo.app.feature.board.validRoofPhoto
import kotlin.test.*

class StudyLinksTest {
    private val base = KwanwooApi.BASE_URL
    private val uuid = "01234567-89ab-cdef-0123-456789abcdef"

    @Test fun todoLinksPreserveValidFiltersAndRejectAmbiguousOrImpossibleDates() {
        val add = assertIs<FeatureRoute.QuickTodo>(studyFeature("/todo?date=2028-02-29&due=TODAY", false))
        assertEquals("2028-02-29", add.date)
        assertEquals(TodoDueFilter.TODAY, add.due)
        assertEquals(TodoDueFilter.OVERDUE, assertIs<FeatureRoute.WidgetTodos>(studyFeature("/todo?due=OVERDUE", false)).due)
        assertNull(studyFeature("/todo?date=2027-02-29", false))
        assertNull(studyFeature("/todo?date=2026-12-31&date=2026-12-30", false))
        assertNull(studyFeature("/todo?due=TODAY&due=OVERDUE", false))
        assertNull(studyFeature("/todo?due=invalid", false))
    }

    @Test fun agendaAndSourceLinksSelectExactTargets() {
        val video = assertIs<FeatureRoute.Videos>(studyFeature("/recommendation?id=32&t=99", false))
        assertEquals(32, video.id)
        assertEquals(99, video.seconds)
        assertEquals(FeatureRoute.Diary(41), studyFeature("$base/diary/write?id=41", false))
        assertEquals(5L, assertIs<FeatureRoute.SelectedTodo>(studyFeature("/todo?task=5", false)).selectedId)
        val meeting = assertIs<FeatureRoute.Studio>(studyFeature("/studio?room=r-1&meeting=29#rooms", false))
        assertEquals("r-1", meeting.room)
        assertEquals("MEETING/29", meeting.target)
        assertEquals("TASK/99", assertIs<FeatureRoute.Studio>(studyFeature("/studio?room=g&task=99#rooms", false)).target)
        assertEquals(StudioTab.WEEK, assertIs<FeatureRoute.Studio>(studyFeature("/studio#week", false)).tab)
        assertIs<FeatureRoute.Week>(studyFeature("/todo/week", false))
    }

    @Test fun onlyAdminCanResolveOperationsAndOnlyTrustedPathsResolve() {
        assertNull(studyFeature("/studio#ops", false))
        val ops = assertIs<FeatureRoute.Admin>(studyFeature("/studio?trace=$uuid#ops", true))
        assertEquals(Section.OPS, ops.query.section)
        assertEquals(uuid, ops.query.filters["trace"])
        assertNull(studyFeature("/admin/operations", false))
        assertEquals(ops.query, assertIs<FeatureRoute.Admin>(studyFeature("/admin/operations?trace=$uuid", true)).query)
        assertNull(assertIs<FeatureRoute.Admin>(studyFeature("/admin/operations?trace=bad", true)).query.filters["trace"])
        assertEquals(Section.AUDIT, assertIs<FeatureRoute.Admin>(studyFeature("/admin/service-review", true)).query.section)
        assertEquals(3, assertIs<FeatureRoute.Week>(studyFeature("/todo/week?weeksAgo=3", false)).offset)
        assertIs<FeatureRoute.Diary>(studyFeature("/diary/list", false))
        assertEquals(true, assertIs<FeatureRoute.Studio>(studyFeature("/studio?review=1#month", false)).review)
        val notification = RemoteNotification(1, "", notiGroup = "ADMIN", url = "/studio#ops")
        assertEquals(NotificationDestination.Admin("/admin/operations"), notification.destination())
        assertEquals(notification.destination(), notification.copy(url = "/admin/operations").destination())
        assertNull(notification.copy(url = "https://other.invalid/studio#ops").destination())
        for (source in listOf("https://other.invalid/todo?task=1", "/recommendation?id=1&id=3",
            "/recommendation?id=1&t=-1", "/studio?room=a%2Fb&task=77#rooms", "/diary/write?id=-1")) {
            assertNull(studyFeature(source, true), source)
        }
    }

    @Test fun workspaceLinksOpenTheSameToolsAsTheMemberMenu() {
        val tabs = mapOf(
            "/todo" to StudioTab.TASKS, "/todo#group" to StudioTab.ASSIGNED,
            "/todo#focus" to StudioTab.FOCUS, "/studio#tasks" to StudioTab.TASKS,
            "/board/bookmarks" to StudioTab.FOLDERS, "/collection" to StudioTab.COLLECTION,
            "/bug-report#history" to StudioTab.REPORTS, "/studio#reports" to StudioTab.REPORTS,
        )
        tabs.forEach { (url, tab) -> assertEquals(tab, assertIs<FeatureRoute.Studio>(studyFeature(url, false)).tab) }
        assertNull(studyFeature("/todo?task=1&task=2#group", false))
        assertIs<FeatureRoute.BugReport>(studyFeature("/bug-report", false))
        assertIs<FeatureRoute.AppealHistory>(studyFeature("/appeal", false))
    }

    @Test fun studyLinksSelectNativeFeatures() {
        val expected = listOf("$base/studio#week", "$base/diary/write?id=41", "$base/studio?room=r&meeting=33#rooms")
        for (link in expected) assertNotNull(studyFeature(link, false))
        assertIs<FeatureRoute.Admin>(studyFeature("$base/studio?trace=$uuid#ops", true))
        assertEquals(StudioTab.MONTH, assertIs<FeatureRoute.Studio>(studyFeature("$base/organizer", false)).tab)
        assertTrue(assertIs<FeatureRoute.Roof>(studyFeature("$base/playground?club=watch", false)).watch)
        assertNull(studyFeature("https://other.invalid/playground", true))
        assertNull(studyFeature("$base/admin/administrator", false))
    }

    @Test fun oldAndNewWorkspaceLinksShareTheSameDestination() {
        fun route(link: String) = assertIs<FeatureRoute.Studio>(studyFeature(link, false))
        for (tab in listOf("folders", "trash", "quiet", "reports")) {
            assertEquals(route("/studio#$tab").tab, route("/organizer?tab=$tab").tab)
        }
        for (link in listOf("/organizer?tab=rooms&room=group-1", "/studio?room=group-1#chat")) {
            assertEquals(StudioTab.CHAT, route(link).tab)
            assertEquals("group-1", route(link).selectedRoom)
        }
        assertEquals("2028-02-29", route("/studio?date=2028-02-29#week").calendarDay)
        assertNull(route("/studio?date=2027-02-29#month").calendarDay)
        assertNull(studyFeature("/studio?room=a%2Fb#chat", false))
        assertNull(studyFeature("/studio?task=4#rooms", false))
        assertEquals(StudioTab.TODAY, route("/studio").tab)
        assertEquals(StudioTab.ROOMS, route("/studio?room=team#rooms").tab)
        assertEquals(StudioTab.ROOM_TASKS, route("/studio?room=team&task=7#rooms").tab)
        assertEquals(StudioTab.ROOM_TASKS, route("/studio?room=team&section=tasks#rooms").tab)
        assertEquals(StudioTab.ROOM_MANAGE, route("/studio?room=team&section=manage#rooms").tab)
    }

    @Test fun photoBytesOnlyComeFromTheNativeCapture() {
        val target = "$base/board/write#roof-$uuid"
        assertNull(studyFeature(target, false))
        assertNull(studyFeature(target, true))
        assertFalse(validRoofPhoto(target))
        assertFalse(validRoofPhoto("data:image/jpeg;base64,/9j/"))
        assertFalse(validRoofPhoto("iVBORw0KGgo"))
        assertTrue(validRoofPhoto("/9j/4AAQSkZJRg=="))
    }
}
