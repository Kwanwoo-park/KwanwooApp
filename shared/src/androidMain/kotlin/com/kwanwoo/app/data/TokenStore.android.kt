package com.kwanwoo.app.data

import androidx.compose.runtime.Composable

@Composable
actual fun rememberTokenStore(): TokenStore = rememberMobileHost().tokens
