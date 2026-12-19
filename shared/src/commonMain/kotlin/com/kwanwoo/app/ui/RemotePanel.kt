package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun rememberPanel(api: KwanwooApi, unauthorized: () -> Unit): RemotePanel {
    val scope = rememberCoroutineScope()
    val expired by rememberUpdatedState(unauthorized)
    return remember(api) { RemotePanel(api, scope) { expired() } }
}

// Keep form values across failed requests, and never automatically replay a write.
internal class RemotePanel(
    private val api: KwanwooApi, private val scope: CoroutineScope, private val unauthorized: () -> Unit,
) {
    private var revision by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
    private var error by mutableStateOf<String?>(null)

    fun reload() { revision++ }

    fun submit(success: String, after: () -> Unit = {}, request: suspend KwanwooApi.() -> Unit) {
        if (busy) return
        busy = true
        message = ""
        error = null
        scope.launch {
            try {
                api.request()
                message = success
                after()
                reload()
            } catch (e: Exception) {
                error = e.requestError("요청을 처리하지 못했습니다.", unauthorized)
                if ((e as? ApiException)?.statusCode in listOf(404, 409)) reload()
            } finally {
                busy = false
            }
        }
    }

    @Composable
    fun Status() {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotEmpty()) Text(message, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.primary)
        error?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
    }

    @Composable
    fun <T : Any> Load(id: Any, fetch: suspend KwanwooApi.() -> T, content: @Composable (T) -> Unit) {
        var value by remember(id) { mutableStateOf<T?>(null) }
        var failure by remember(id) { mutableStateOf<String?>(null) }
        LaunchedEffect(id, revision) {
            failure = null
            try {
                value = api.fetch()
            } catch (e: Exception) {
                value = null
                failure = e.requestError("목록을 불러오지 못했습니다.", unauthorized)
            }
        }
        FeatureError(failure, ::reload)
        if (value == null && failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        value?.let { content(it) }
    }
}
