package com.kwanwoo.app.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.design.*
import com.kwanwoo.app.ui.*
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.ActionToken
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.safeHttpLink
import com.kwanwoo.app.feature.studio.VideoTools
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource
import kotlinx.serialization.json.*

@Composable
internal fun RecommendationScreen(
    api: KwanwooApi, route: com.kwanwoo.app.core.navigation.FeatureRoute.Videos, back: () -> Unit,
    unauthorized: () -> Unit, external: (String) -> Unit, preview: (Int) -> Unit,
) = with(route) {
    var edit by remember { mutableStateOf<Movie?>(null) }
    val panel = rememberPanel(api, unauthorized)
    FeaturePage(if (admin) "추천 영상 관리" else "관리자의 추천", {
        if (edit != null) edit = null else if (!backToList()) back()
    }, trailing = { TextButton(panel::reload) { Text("새로고침") } }) {
        panel.Status()
        key(id, page, saved, edit) {
            FeatureForm {
                if (!admin) Strip {
                    listOf(false, true).forEach { only ->
                        FilterChip(only == saved, { saved = only; page = 0; id = null },
                            label = { Text(if (only) "나중에 보기" else "전체") })
                    }
                } else if (edit == null) Action("새 영상 등록") { edit = Movie(0) }
                panel.Load(Triple(page, saved, id), { catalog(page, saved, id, admin) }) { (result, token) ->
                    val draft = edit
                    if (admin && draft != null) {
                        panel.Editor(draft, token, external) { edit = null }
                        return@Load
                    }
                    if (id != null && result.selected == null) {
                        Text("목록에 없는 영상입니다.")
                        Action("목록으로") { id = null }
                    }
                    val movies = result.selected?.let(::listOf) ?: result.items
                    if (movies.isEmpty()) Text("표시할 영상이 없습니다.")
                    movies.forEach { movie ->
                        key(movie.id) {
                            Tile(movie.label) {
                                val playing = movie.id == result.selected?.id
                                val cover = (movie.thumbnail ?: movie.link?.thumbnail)?.let(::safeHttpLink)
                                if (!playing) cover?.let {
                                    AsyncImage(it, "영상 미리보기", Modifier.fillMaxWidth().aspectRatio(16 / 9f),
                                        contentScale = ContentScale.Crop)
                                }
                                Text(listOfNotNull(movie.category, movie.link?.provider,
                                    movie.durationSeconds?.let { "${it / 60}분 ${it % 60}초" }, "조회 ${movie.viewCount}회").joinToString(" · "))
                                if (playing) MoviePlayer(api, movie, token, startAt, external, unauthorized)
                                if (admin) Strip {
                                    Action("수정 · 삭제") { edit = movie }
                                    Action("미리보기", movie.link != null) { preview(movie.id) }
                                }
                                else Strip {
                                    val marked = movie.id in result.savedIds
                                    if (!playing) Action("자세히 보기", movie.link != null) { startAt = null; id = movie.id }
                                    Action(if (marked) "저장 취소" else "나중에 보기", !panel.busy) {
                                        panel.submit(if (marked) "저장을 취소했습니다." else "저장했습니다.",
                                            { if (saved && marked) id = null }) { videoAction(movie.id, token, !marked) }
                                    }
                                    if (playing) Action("목록") { id = null }
                                }
                            }
                        }
                    }
                    if (id == null && result.pages > 1) Strip {
                        Action("이전", result.page > 0) { page = result.page - 1 }
                        Text("${result.page + 1} / ${result.pages}", Modifier.padding(12.dp))
                        Action("다음", result.page + 1 < result.pages) { page = result.page + 1 }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoviePlayer(api: KwanwooApi, movie: Movie, token: ActionToken, requested: Int?, external: (String) -> Unit,
                        unauthorized: () -> Unit) {
    var position by remember(movie.id, requested) { mutableStateOf(requested) }
    var loadError by remember(movie.id, requested) { mutableStateOf<String?>(null) }
    var retry by remember(movie.id, requested) { mutableIntStateOf(0) }
    LaunchedEffect(movie.id, requested, retry) {
        if (requested != null) return@LaunchedEffect
        position = try {
            if (!api.supports(MobileFeature.STUDIO)) 0
            else resumePosition(api.studio("/videos?ids=${movie.id}").jsonArray.firstOrNull()?.jsonObject)
        } catch (e: Exception) {
            loadError = e.requestError("시청 위치를 불러오지 못했습니다.", unauthorized)
            null
        }
    }
    loadError?.let { error ->
        FeatureError(error) { loadError = null; retry++ }
        TextButton({ loadError = null; position = 0 }) { Text("처음부터 재생") }
        return
    }
    val at = position ?: run { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    val link = movie.link
    val url = link?.playback(at)
    if (url == null) { FeatureError("재생 주소를 확인할 수 없습니다."); return }
    var progress by remember { mutableStateOf<Playback?>(null) }
    var failed by remember { mutableStateOf(false) }
    var start by remember(at) { mutableIntStateOf(at) }
    var restart by remember { mutableIntStateOf(0) }
    val watch = remember(movie.id) { WatchProgress() }
    val flush = remember(movie.id) { Channel<Unit>(Channel.CONFLATED) }
    fun report(value: Playback) {
        if (!value.playing && !value.finished && progress == null) return
        val previous = progress
        watch.update(value)
        progress = value
        if (!value.playing && previous != value) flush.trySend(Unit)
    }
    val integrated = !failed
    if (!integrated) {
        Text("외부에서 재생하면 조회수와 시청 위치가 자동으로 기록되지 않습니다.", style = MaterialTheme.typography.bodySmall)
        val resume = progress?.elapsed ?: start
        Button({ link.playback(resume)?.let(external) }) {
            Text("다른 플레이어로 열기" + if (resume > 0 && link.provider != "동영상 파일") " · ${resume}초부터" else "")
        }
    } else key(restart) {
        if (link.provider == "동영상 파일") NativePlayer(url, start, ::report, { failed = true })
        else EmbeddedPlayer(link, start, ::report, { failed = true })
    }
    if (MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value) {
        val tools = rememberPanel(api, unauthorized)
        var expanded by remember { mutableStateOf(false) }
        Action(if (expanded) "접기" else "장면 기록 · 공유", !tools.busy) { expanded = !expanded }
        if (expanded) {
            if (!integrated) Text("외부 플레이어의 재생 시점은 직접 입력해 주세요.", style = MaterialTheme.typography.bodySmall)
            val duration = movie.durationSeconds ?: progress?.duration?.takeIf { it > 0 }
            tools.VideoTools(movie.id.toLong(), duration, { progress?.elapsed ?: start }, integrated) { position ->
                if (integrated) {
                    start = position
                    watch.interrupt()
                    flush.trySend(Unit)
                    progress = null
                    restart++
                } else link.playback(position)?.let(external)
            }
        } else tools.Status()
    }
    var counted by remember { mutableStateOf(false) }
    LaunchedEffect(progress != null) {
        if (progress == null || counted) return@LaunchedEffect
        try {
            api.videoAction(movie.id, token)
            counted = true
        } catch (e: Exception) { e.requestError("조회수를 반영하지 못했습니다.", unauthorized) }
    }
    LaunchedEffect(watch) {
        if (!api.supports(MobileFeature.STUDIO)) return@LaunchedEffect
        suspend fun save() {
            val current = watch.pending ?: return
            val seconds = watch.seconds
            try {
                api.studio("/videos/${movie.id}/progress", "PUT", buildJsonObject {
                    put("elapsed", current.elapsed); put("duration", current.duration)
                    put("watched", seconds); put("finished", current.finished)
                })
                watch.saved(current, seconds)
            } catch (e: Exception) { e.requestError("시청 위치를 저장하지 못했습니다.", unauthorized) }
        }
        try {
            while (true) {
                withTimeoutOrNull(5000) { flush.receive() }
                // Serialize writes so a slow request cannot overwrite a newer pause or seek.
                withContext(NonCancellable) { withTimeoutOrNull(3000) { save() } }
            }
        } finally {
            withContext(NonCancellable) { withTimeoutOrNull(1500) { save() } }
        }
    }
}

internal fun resumePosition(card: JsonObject?): Int {
    if (card == null || card["finished"]?.jsonPrimitive?.booleanOrNull == true) return 0
    val elapsed = card["elapsed"]?.jsonPrimitive?.intOrNull ?: return 0
    val total = card["total"]?.jsonPrimitive?.intOrNull ?: 0
    return elapsed.takeIf { it in 1..3_599_999 && (total <= 0 || it < total) } ?: 0
}

internal data class Playback(val elapsed: Int, val duration: Int, val finished: Boolean, val playing: Boolean = !finished)
internal data class PlaybackTarget(val seconds: Int, val playing: Boolean, val host: Boolean = false)

// Count observed playing time, independent of seeks and playback speed. Cap gaps after suspension.
internal class WatchProgress {
    private val origin = TimeSource.Monotonic.markNow()
    private var playingSince: Long? = null
    private var millis = 0L
    private var latest: Playback? = null
    private var acknowledged: Playback? = null
    val seconds get() = (millis / 1000).coerceAtMost(60).toInt()
    val pending get() = latest?.takeIf { it != acknowledged || seconds > 0 }

    fun update(sample: Playback, now: Long = origin.elapsedNow().inWholeMilliseconds) {
        playingSince?.let { millis += (now - it).coerceIn(0L, 1500L) }
        playingSince = now.takeIf { sample.playing }
        latest = sample
    }

    fun interrupt() { playingSince = null }

    fun saved(sample: Playback, sent: Int) {
        acknowledged = sample
        millis -= sent * 1000L
    }
}
@Composable internal expect fun NativePlayer(
    url: String, at: Int, progress: (Playback) -> Unit, failed: () -> Unit, target: PlaybackTarget? = null,
    previewDuration: ((Int) -> Unit)? = null,
)

internal fun durationText(seconds: Int): String {
    val minutes = seconds / 60
    val prefix = if (minutes < 60) minutes.toString()
        else "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
    return "$prefix:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun DraftPreview(movie: Movie, external: (String) -> Unit, detected: (Int) -> Unit) {
    val link = movie.link
    val url = link?.playback(0)
    var failed by remember(url) { mutableStateOf(false) }
    Tile("미리보기 · 저장 전") {
        Text(movie.label, style = MaterialTheme.typography.titleMedium)
        movie.category?.let { Text(it) }
        (movie.thumbnail ?: link?.thumbnail)?.let(::safeHttpLink)?.let {
            AsyncImage(it, "썸네일", Modifier.fillMaxWidth().aspectRatio(16 / 9f), contentScale = ContentScale.Crop)
        }
        when {
            url == null -> FeatureError("재생 주소를 확인할 수 없습니다.")
            link.provider == "동영상 파일" && !failed -> key(url) {
                NativePlayer(url, 0, {}, { failed = true }, previewDuration = detected)
            }
            !failed -> key(url) {
                EmbeddedPlayer(link, 0, {}, { failed = true }, previewDuration = detected)
            }
            else -> {
                Text("재생 시간을 자동으로 확인할 수 없습니다. 직접 입력해 주세요.")
                Action(if (failed) "다른 플레이어로 열기" else "${link.provider}에서 열기") { external(url) }
            }
        }
    }
}

@Composable
private fun RemotePanel.Editor(movie: Movie, token: ActionToken, external: (String) -> Unit, close: () -> Unit) {
    var title by remember { mutableStateOf(movie.title.orEmpty()) }
    var url by remember { mutableStateOf(movie.link?.url.orEmpty()) }
    var image by remember { mutableStateOf(movie.thumbnail.orEmpty()) }
    var category by remember { mutableStateOf(movie.category.orEmpty()) }
    var duration by remember { mutableStateOf(movie.durationSeconds?.let(::durationText).orEmpty()) }
    var preview by remember(title, url, image, category) { mutableStateOf<JsonObject?>(null) }
    fun form(forPreview: Boolean) = buildJsonObject {
        if (forPreview || movie.id > 0) put("id", movie.id)
        put("title", title); put("url", url); put("thumbnail", image); put("category", category); put("duration", duration)
    }
    var remove by remember { mutableStateOf(false) }
    FeatureField(title, { title = it }, "제목", 255)
    FeatureField(url, {
        if (url.isNotBlank() && it.trim() != url.trim()) duration = ""
        url = it
    }, "영상 HTTPS 주소", 2048)
    FeatureField(image, { image = it }, "썸네일 HTTPS 주소", 2048)
    FeatureField(category, { category = it }, "카테고리", 30)
    FeatureField(duration, { duration = it; preview = null }, "재생 시간 · 예시 3:25", 12)
    Text("재생 시간을 비워 두면 미리보기에서 확인한 영상 길이를 채웁니다.", style = MaterialTheme.typography.bodySmall)
    Strip {
        Action(if (preview == null) "미리보기" else "미리보기 닫기", !busy && url.isNotBlank()) {
            preview = if (preview == null) form(true) else null
        }
        Action("저장", !busy && url.isNotBlank()) {
            val draft = form(false)
            submit("추천 영상을 저장했습니다.", close) { editMovie(token, draft) }
        }
        Action("닫기", !busy, close)
        if (movie.id > 0) Action("삭제", !busy) { remove = true }
    }
    preview?.let { draft ->
        Load(draft, { previewMovie(token, draft) }) { item ->
            DraftPreview(item, external) { seconds ->
                if (preview === draft && duration.isBlank() && seconds in 1..3_599_999) duration = durationText(seconds)
            }
        }
    }
    if (remove) AlertDialog(onDismissRequest = { remove = false }, title = { Text("추천 영상을 삭제할까요?") },
        confirmButton = { TextButton({
            remove = false
            submit("삭제했습니다.", close) { editMovie(token, null, movie.id) }
        }) { Text("삭제") } }, dismissButton = { TextButton({ remove = false }) { Text("취소") } })
}
