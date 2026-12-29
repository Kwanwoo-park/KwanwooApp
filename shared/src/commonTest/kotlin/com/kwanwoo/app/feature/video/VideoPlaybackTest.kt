package com.kwanwoo.app.feature.video

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class VideoPlaybackTest {
    @Test fun seeksAndPausedIntervalsDoNotAddWatchTime() {
        val watch = WatchProgress()
        watch.update(Playback(1, 300, false), 0L)
        watch.update(Playback(190, 300, false), 750L)
        val pause = Playback(190, 300, false, playing = false)
        watch.update(pause, 1250L)
        assertEquals(1, watch.seconds)
        watch.update(pause, 12000L)
        assertEquals(1, watch.seconds)
        watch.saved(pause, 1)
        assertNull(watch.pending)
        watch.update(Playback(90, 300, false), 20000L)
        watch.update(Playback(91, 300, false), 20750L)
        assertEquals(1, watch.seconds)
        assertEquals(91, watch.pending?.elapsed)
    }

    @Test fun explicitStartAndSavedProgressAreDistinct() {
        fun start(query: String) = assertIs<FeatureRoute.Videos>(studyFeature("/recommendation?id=8$query", false)).startAt
        assertNull(start(""))
        assertEquals(0, start("&t=0"))
        assertEquals(31, start("&t=31"))
        fun saved(finished: Boolean) = Json.parseToJsonElement(
            """{"elapsed":31,"total":99,"finished":$finished}"""
        ).jsonObject
        assertEquals(31, resumePosition(saved(false)))
        assertEquals(0, resumePosition(saved(true)))
    }

    @Test fun embeddedFramesAcceptOnlyCanonicalProviderLinks() {
        val youtube = VideoLink("https://www.youtube.com/watch?v=abc123XYZ_-", "YouTube", "")
        val vimeo = VideoLink("https://vimeo.com/1234/private1", "Vimeo", "")
        assertTrue(youtube.playerPage(5)!!.endsWith("/video-player.html#yt=abc123XYZ_-&at=5"))
        assertTrue(vimeo.playerPage(8)!!.endsWith("/video-player.html#vimeo=1234/private1&at=8"))
        assertNull(VideoLink("https://other.invalid/1234", "Vimeo", "").playerPage(0))
    }
}
