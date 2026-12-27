package com.kwanwoo.app

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.awt.Frame
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import org.junit.Rule

class WindowsAppTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun launchAndReturnFromGuestDemo() {
        val frame = Frame()
        try {
            val app = WindowsApp()
            compose.setContent { app.Content(frame) }
            compose.onNodeWithText("Kwanwoo APP").assertIsDisplayed()
            val output = File("build/reports/windows/login.png")
            output.parentFile.mkdirs()
            ImageIO.write(compose.onRoot().captureToImage().toAwtImage(), "png", output)
            compose.onNodeWithText("가입 없이 체험").performScrollTo().performClick()
            compose.onNodeWithText("예시 댓글 보기").performClick()
            compose.onNodeWithText("다온 · 좋아요! 토요일 오후는 어때요?").assertIsDisplayed()
            compose.onNodeWithContentDescription("뒤로").performClick()
            compose.onNodeWithText("로그인").assertIsDisplayed()
        } finally {
            frame.dispose()
        }
    }
}
