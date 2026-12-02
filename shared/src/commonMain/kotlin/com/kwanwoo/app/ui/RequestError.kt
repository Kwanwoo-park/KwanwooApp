package com.kwanwoo.app.ui

import com.kwanwoo.app.data.ApiException
import kotlinx.coroutines.CancellationException

internal fun Exception.requestError(fallback: String, onUnauthorized: () -> Unit): String {
    if (this is CancellationException) throw this
    if (this is ApiException) {
        if (statusCode == 401) onUnauthorized()
        return message ?: fallback
    }
    return fallback
}
