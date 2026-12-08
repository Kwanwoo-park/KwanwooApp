package com.kwanwoo.app.data

import io.ktor.client.HttpClient

expect fun createHttpClient(): HttpClient

internal expect fun deviceLanguages(): List<String>
