package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.studio
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class Studio(
    api: KwanwooApi,
    scope: CoroutineScope,
    unauthorized: () -> Unit,
    val source: (String) -> Unit,
    val external: (String) -> Unit,
    val navigate: (FeatureRoute) -> Unit,
    val film: (Long, Int) -> Unit,
    val roof: () -> Unit,
    val watch: () -> Unit,
    val memberId: Long,
) : StudioPanel(api, scope, unauthorized) {
    val dirtyMeetings = mutableStateMapOf<String, Unit>()
    var dirtyNote by mutableStateOf(false)
    var pendingExit by mutableStateOf<(() -> Unit)?>(null)

    fun leave(action: () -> Unit) {
        if (busy) return
        if (dirtyNote || dirtyMeetings.isNotEmpty()) pendingExit = action else action()
    }
}

internal open class StudioPanel(
    val api: KwanwooApi,
    private val scope: CoroutineScope,
    val unauthorized: () -> Unit,
) {
    private var revision by mutableIntStateOf(0)
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set

    @Composable
    fun actionPanel() = com.kwanwoo.app.ui.rememberPanel(api, unauthorized)

    fun refresh() {
        revision++
    }

    fun change(path: String, verb: String = "PUT", data: JsonObject? = null, after: () -> Unit = {}) {
        perform(after) {
            val result = studio(path, verb, data) as? JsonObject
            result?.str("message").orEmpty().ifBlank { "저장했어요." }
        }
    }

    fun perform(after: () -> Unit = {}, request: suspend KwanwooApi.() -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                message = api.request()
                after()
                refresh()
            } catch (failure: Exception) {
                message = failure.requestError("저장하지 못했어요.", unauthorized)
                if ((failure as? ApiException)?.statusCode == 409) refresh()
            } finally {
                busy = false
            }
        }
    }

    @Composable
    fun Load(path: String, allowEmpty: Boolean = false, content: @Composable (JsonElement) -> Unit) {
        var value by remember(path) { mutableStateOf<JsonElement?>(null) }
        var error by remember(path) { mutableStateOf<String?>(null) }
        val reaction = api.chatClient.reaction?.takeIf { path == "/reactions/chat/" + it.first }
        LaunchedEffect(path, revision, reaction) {
            error = null
            try {
                value = api.studio(path)
            } catch (failure: Exception) {
                if ((failure as? ApiException)?.statusCode in setOf(401, 403, 404)) value = null
                error = failure.requestError("자료를 불러오지 못했어요.", unauthorized)
            }
        }
        val loaded = value
        if (error != null) TextButton(onClick = ::refresh) { Text("$error · 다시 시도") }
        when {
            loaded == null -> if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            !allowEmpty && loaded is JsonArray && loaded.isEmpty() -> Text("표시할 내용이 없어요.")
            else -> content(loaded)
        }
    }
}
