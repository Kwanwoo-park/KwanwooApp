package com.kwanwoo.app

import kotlin.test.Test
import kotlin.test.assertEquals

class GreetingTest {
    @Test
    fun greetingUsesTheApplicationName() {
        assertEquals(
            "Kwanwoo APP에 오신 것을 환영합니다.",
            Greeting().message(),
        )
    }
}
