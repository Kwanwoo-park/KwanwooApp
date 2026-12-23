package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import kotlin.test.*

class ActivityTest {
    @Test fun heatmapAlignsWeeksAndCovers365DaysIncludingLeapDay() {
        val weeks = activityWeeks("2024-01-01")
        assertEquals(53, weeks.size)
        assertEquals("2024-01-01", weeks.first().first())
        val days = weeks.flatten().filter { it.isNotBlank() }
        assertEquals(365, days.distinct().size)
        assertTrue("2024-02-29" in days)
        assertEquals("2024-12-30", days.last())
        assertEquals("2024-01-07", activityWeeks("2024-01-07").first().last())
    }

    @Test fun menusAndInviteLinksRespectCapabilities() {
        val old = StudioTab.menu(activity = false, store = false)
        assertFalse(StudioTab.STORE in old || StudioTab.CHALLENGES in old || StudioTab.PROFILE in old)
        val code = "12345678-aaaa-4bbb-bccc-123456789abc"
        assertEquals(code, challengeCode("[챌린지] /studio#challenges/$code"))
        assertNull(challengeCode("[챌린지] /studio#challenges/$code/more"))
        assertNull(challengeCode("[챌린지] https://example.com/studio#challenges/$code"))
        val invite = assertIs<FeatureRoute.Studio>(studyFeature("/studio#challenges/$code", false))
        assertEquals(StudioTab.CHALLENGES, invite.tab)
        assertEquals(code, invite.challengeKey)
        assertNull(studyFeature("/studio#challenges/$code/more", false))
        assertEquals(StudioTab.STORE, assertIs<FeatureRoute.Studio>(studyFeature("/studio#store", false)).tab)
    }
}
