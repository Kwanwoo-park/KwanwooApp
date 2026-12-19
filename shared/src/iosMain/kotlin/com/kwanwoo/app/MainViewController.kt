package com.kwanwoo.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.window.ComposeUIViewController
import com.kwanwoo.app.feature.chat.IosRtcFactory
import com.kwanwoo.app.feature.chat.LocalRtcFactory

fun MainViewController(rtcFactory: IosRtcFactory) = ComposeUIViewController {
    CompositionLocalProvider(LocalRtcFactory provides rtcFactory) { App() }
}
