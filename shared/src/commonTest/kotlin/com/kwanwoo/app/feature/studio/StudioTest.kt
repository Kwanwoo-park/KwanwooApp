package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.navigation.FeatureRoute
import kotlin.test.*

class StudioTest {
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
    }

    @Test
    fun menuKeepsAdminTabsAndContextualActionsSeparate() {
        val member = StudioTab.menu(admin = false)
        val admin = StudioTab.menu(admin = true)
        assertEquals(StudioTab.MONTH, member.first())
        assertEquals(listOf(StudioTab.OPS, StudioTab.ANALYTICS), admin - member.toSet())
        assertFalse(StudioTab.REACTIONS in admin)
        assertFalse(StudioTab.REACTIONS in member)
    }
}
