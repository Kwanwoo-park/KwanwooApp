package com.kwanwoo.app.data

import io.ktor.client.HttpClient

expect fun createPlatformHttpClient(): HttpClient
