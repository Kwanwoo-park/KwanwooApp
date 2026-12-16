package com.kwanwoo.app.core.network

import io.ktor.client.HttpClient

expect fun createHttpClient(): HttpClient

internal expect fun deviceLanguages(): List<String>
