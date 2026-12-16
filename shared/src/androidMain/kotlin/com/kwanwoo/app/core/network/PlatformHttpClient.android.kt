package com.kwanwoo.app.core.network

import android.os.LocaleList
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.Locale
import java.util.concurrent.TimeUnit

actual fun createHttpClient(): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            connectTimeout(20, TimeUnit.SECONDS)
            readTimeout(30, TimeUnit.SECONDS)
        }
    }
}

internal actual fun deviceLanguages(): List<String> = runCatching {
    val locales = LocaleList.getDefault()
    List(locales.size()) { locales[it].toLanguageTag() }
}.getOrElse { listOf(Locale.getDefault().toLanguageTag()) }
