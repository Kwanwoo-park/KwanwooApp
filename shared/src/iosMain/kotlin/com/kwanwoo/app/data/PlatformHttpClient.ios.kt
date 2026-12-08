package com.kwanwoo.app.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

actual fun createHttpClient(): HttpClient = HttpClient(Darwin)

internal actual fun deviceLanguages(): List<String> = NSLocale.preferredLanguages.filterIsInstance<String>()
