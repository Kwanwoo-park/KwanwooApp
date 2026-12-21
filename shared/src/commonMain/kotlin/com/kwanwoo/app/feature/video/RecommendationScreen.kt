package com.kwanwoo.app.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.ActionToken
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.safeHttpLink
import com.kwanwoo.app.feature.studio.studio
import com.kwanwoo.app.feature.studio.VideoTools
import com.kwanwoo.app.feature.studio.flag
import com.kwanwoo.app.feature.studio.num
import kotlinx.coroutines.delay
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
                        panel.Editor(draft, token) { edit = null }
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
                                if (!playing || movie.link?.provider != "동영상 파일") cover?.let {
                                    AsyncImage(it, "영상 미리보기", Modifier.fillMaxWidth().aspectRatio(16 / 9f),
                                        contentScale = ContentScale.Crop)
                                }
                                Text(listOfNotNull(movie.category, movie.link?.provider,
                                    movie.durationSeconds?.let { "${it / 60}분 ${it % 60}초" }, "조회 ${movie.viewCount}회").joinToString(" · "))
                                if (playing) MoviePlayer(api, movie, token, seconds, external, unauthorized)
                                if (admin) Strip {
                                    Action("수정 · 삭제") { edit = movie }
                                    Action("미리보기", movie.link != null) { preview(movie.id) }
                                }
                                else Strip {
                                    val marked = movie.id in result.savedIds
                                    if (!playing) Action("자세히 보기", movie.link != null) { seconds = 0; id = movie.id }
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
private fun MoviePlayer(api: KwanwooApi, movie: Movie, token: ActionToken, at: Int, external: (String) -> Unit,
                        unauthorized: () -> Unit) {
    val link = movie.link
    val url = link?.playback(at)
    if (url == null) { FeatureError("재생 주소를 확인할 수 없습니다."); return }
    var progress by remember { mutableStateOf<Playback?>(null) }
    var failed by remember { mutableStateOf(false) }
    var start by remember(at) { mutableIntStateOf(at) }
    var restart by remember { mutableIntStateOf(0) }
    val native = link.provider == "동영상 파일" && !failed
    if (!native) {
        Button({ external(url) }) {
            Text((if (failed) "다른 플레이어로 열기" else "${link.provider}에서 재생") + if (at > 0) " · ${at}초부터" else "")
        }
    } else key(restart) {
        NativePlayer(url, start, { progress = it }, { failed = true })
    }
    if (MobileFeature.STUDIO.key in api.serverFeatures.collectAsState().value) {
        val tools = rememberPanel(api, unauthorized)
        var expanded by remember { mutableStateOf(false) }
        Strip {
            Action(if (expanded) "접기" else "장면 기록 · 댓글 · 공유", !tools.busy) { expanded = !expanded }
            tools.Load(movie.id, { studio("/videos?ids=${movie.id}").jsonArray }) { cards ->
                cards.firstOrNull()?.jsonObject?.let { card ->
                    val liked = card.flag("liked")
                    Action((if (liked) "♥ " else "♡ ") + card.num("likes"), !tools.busy) {
                        tools.submit(if (liked) "좋아요를 취소했습니다." else "좋아요를 눌렀습니다.") {
                            studio("/videos/${movie.id}/like?liked=${!liked}", "PUT")
                        }
                    }
                }
            }
        }
        if (expanded) {
            if (!native) Text("외부 플레이어의 재생 시점은 직접 입력해 주세요.", style = MaterialTheme.typography.bodySmall)
            val duration = movie.durationSeconds ?: progress?.duration?.takeIf { it > 0 }
            tools.VideoTools(movie.id.toLong(), duration, { progress?.elapsed ?: start }, native) { position ->
                if (native) {
                    start = position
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
    LaunchedEffect(progress?.finished, progress != null, restart) {
        if (progress == null || !api.supports(MobileFeature.STUDIO)) return@LaunchedEffect
        var last = start
        while (true) {
            if (progress?.finished != true) delay(5000)
            val current = progress ?: break
            if (last == current.elapsed && !current.finished) continue
            try {
                api.studio("/videos/${movie.id}/progress", "PUT", buildJsonObject {
                    put("elapsed", current.elapsed); put("duration", current.duration)
                    put("watched", (current.elapsed - last).coerceIn(0, 5)); put("finished", current.finished)
                })
            } catch (e: Exception) { e.requestError("시청 위치를 저장하지 못했습니다.", unauthorized) }
            last = current.elapsed
            if (current.finished) break
        }
    }
}

internal data class Playback(val elapsed: Int, val duration: Int, val finished: Boolean)
internal data class PlaybackTarget(val seconds: Int, val playing: Boolean)
@Composable internal expect fun NativePlayer(url: String, at: Int, progress: (Playback) -> Unit, failed: () -> Unit, target: PlaybackTarget? = null)

@Composable
private fun RemotePanel.Editor(movie: Movie, token: ActionToken, close: () -> Unit) {
    var title by remember { mutableStateOf(movie.title.orEmpty()) }
    var url by remember { mutableStateOf(movie.link?.url.orEmpty()) }
    var image by remember { mutableStateOf(movie.thumbnail.orEmpty()) }
    var category by remember { mutableStateOf(movie.category.orEmpty()) }
    var duration by remember { mutableStateOf(movie.durationSeconds?.let {
        "${it / 60}:${(it % 60).toString().padStart(2, '0')}"
    }.orEmpty()) }
    var remove by remember { mutableStateOf(false) }
    FeatureField(title, { title = it }, "제목", 255)
    FeatureField(url, { url = it }, "영상 HTTPS 주소", 2048)
    FeatureField(image, { image = it }, "썸네일 HTTPS 주소", 2048)
    FeatureField(category, { category = it }, "카테고리", 30)
    FeatureField(duration, { duration = it }, "재생 시간 · 예시 3:25", 12)
    Strip {
        Action("저장", !busy && url.isNotBlank()) {
            submit("추천 영상을 저장했습니다.", close) { editMovie(token, buildJsonObject {
                if (movie.id > 0) put("id", movie.id)
                put("title", title); put("url", url); put("thumbnail", image); put("category", category); put("duration", duration)
            }) }
        }
        Action("닫기", !busy, close)
        if (movie.id > 0) Action("삭제", !busy) { remove = true }
    }
    if (remove) AlertDialog(onDismissRequest = { remove = false }, title = { Text("추천 영상을 삭제할까요?") },
        confirmButton = { TextButton({
            remove = false
            submit("삭제했습니다.", close) { editMovie(token, null, movie.id) }
        }) { Text("삭제") } }, dismissButton = { TextButton({ remove = false }) { Text("취소") } })
}
