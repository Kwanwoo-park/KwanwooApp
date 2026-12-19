package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.feature.notification.NotificationDestination
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.feature.board.validRoofPhoto
import kotlin.test.*

class StudyLinksTest {
    private val base = KwanwooApi.BASE_URL
    private val uuid = "01234567-89ab-cdef-0123-456789abcdef"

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
        val ops = assertIs<FeatureRoute.Studio>(studyFeature("/studio?trace=$uuid#ops", true))
        assertEquals(StudioTab.OPS, ops.tab)
        assertEquals(uuid, ops.target)
        val notification = RemoteNotification(1, "", notiGroup = "ADMIN", url = "/studio#ops")
        assertEquals(NotificationDestination.Operations, notification.destination())
        assertNull(notification.copy(url = "https://other.invalid/studio#ops").destination())
        for (source in listOf("https://other.invalid/todo?task=1", "/recommendation?id=1&id=3",
            "/recommendation?id=1&t=-1", "/studio?room=a%2Fb&task=77#rooms", "/diary/write?id=-1")) {
            assertNull(studyFeature(source, true), source)
        }
    }

    @Test fun studyLinksSelectNativeFeatures() {
        val expected = listOf("$base/studio#week", "$base/diary/write?id=41", "$base/studio?room=r&meeting=33#rooms")
        for (link in expected) assertNotNull(studyFeature(link, false))
        assertIs<FeatureRoute.Studio>(studyFeature("$base/studio?trace=$uuid#ops", true))
        assertIs<FeatureRoute.Organizer>(studyFeature("$base/organizer", false))
        assertTrue(assertIs<FeatureRoute.Roof>(studyFeature("$base/playground?club=watch", false)).watch)
        assertNull(studyFeature("https://other.invalid/playground", true))
        assertNull(studyFeature("$base/admin/administrator", false))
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
