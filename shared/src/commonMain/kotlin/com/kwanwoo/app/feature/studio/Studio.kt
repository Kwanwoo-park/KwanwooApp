package com.kwanwoo.app.feature.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class Studio(
    private val api: KwanwooApi,
    private val scope: CoroutineScope,
    private val unauthorized: () -> Unit,
    val post: (Long) -> Unit,
    val film: (Long, Int) -> Unit,
    val roof: () -> Unit,
    val watch: () -> Unit,
) {
    private var revision by mutableIntStateOf(0)
    var message by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set

    fun refresh() {
        revision++
    }

    fun change(path: String, verb: String = "PUT", data: JsonObject? = null, after: () -> Unit = {}) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = api.studio(path, verb, data) as? JsonObject
                message = result?.str("message").orEmpty().ifBlank { "저장했어요." }
                after()
                refresh()
            } catch (failure: Exception) {
                message = failure.requestError("저장하지 못했어요.", unauthorized)
            } finally {
                busy = false
            }
        }
    }

    @Composable
    fun Load(path: String, content: @Composable (JsonElement) -> Unit) {
        var value by remember(path) { mutableStateOf<JsonElement?>(null) }
        var error by remember(path) { mutableStateOf<String?>(null) }
        LaunchedEffect(path, revision) {
            error = null
            try {
                value = api.studio(path)
            } catch (failure: Exception) {
                value = null
                error = failure.requestError("자료를 불러오지 못했어요.", unauthorized)
            }
        }
        val loaded = value
        when {
            error != null -> TextButton(onClick = ::refresh) { Text("$error · 다시 시도") }
            loaded == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            loaded is JsonArray && loaded.isEmpty() -> Text("표시할 내용이 없어요.")
            else -> content(loaded)
        }
    }
}
