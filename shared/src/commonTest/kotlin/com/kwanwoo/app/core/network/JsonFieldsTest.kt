package com.kwanwoo.app.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JsonFieldsTest {
    @Test
    fun readsNativeAndStringScalarsWithoutDroppingLongIds() {
        val fields = Json.parseToJsonElement(
            """{"id":"8000000021","enabled":true,"items":[{"id":8000000021,"enabled":"true","x":"2.5"}]}"""
        ).jsonObject
        val item = fields.list("items").single()
        assertEquals(8000000021L, fields.num("id"))
        assertEquals(fields.num("id"), item.num("id"))
        assertTrue(fields.flag("enabled") && item.flag("enabled"))
        assertEquals(2.5f, item.number("x"))
    }

    @Test
    fun missingAndNullFieldsKeepTheirExistingDefaults() {
        val fields = Json.parseToJsonElement("""{"field":null}""").jsonObject
        for (key in listOf("field", "missing")) {
            assertEquals("", fields.str(key))
            assertEquals(0L, fields.num(key))
            assertFalse(fields.flag(key))
            assertNull(fields.child(key))
            assertTrue(fields.obj(key).isEmpty())
            assertTrue(fields.list(key).isEmpty())
        }
    }
}
