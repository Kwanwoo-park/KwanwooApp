package com.kwanwoo.app

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.ui.requestError
import io.ktor.client.call.body
import kotlinx.serialization.Serializable

@Serializable
private data class Support(val version: String, val features: Set<String>)

@Composable
internal fun CompatibilityScreen(api: KwanwooApi, onBack: () -> Unit, expired: () -> Unit) {
    var state by remember { mutableStateOf<Support?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try {
            val supported = api.me().features
            state = if (MobileFeature.ORGANIZER.key in supported)
                api.authorizedGet("/api/organizer/compatibility").body<Support>()
            else Support("버전 정보 미제공", supported)
        } catch (e: Exception) {
            error = e.requestError("서버 정보를 확인하지 못했습니다.", expired)
        }
    }
    FeaturePage("앱·서버 호환성", onBack) {
        FeatureForm {
            Text(deviceInfo)
            Text(KwanwooApi.BASE_URL)
            FeatureError(error) { attempt++ }
            state?.let { info ->
                Text("서버 · " + info.version)
                MobileFeature.entries.forEach {
                    Text(it.key + if (it.key in info.features) " · 지원" else " · 미지원")
                }
            }
        }
    }
}
