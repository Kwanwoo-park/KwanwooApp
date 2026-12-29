package com.kwanwoo.app.core.network

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

// Optional fields may be missing or serialized as strings by older servers.
internal fun JsonObject.str(field: String): String = (this[field] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.flag(field: String): Boolean = str(field) == "true"
internal fun JsonObject.num(field: String): Long = str(field).toLongOrNull() ?: 0L
internal fun JsonObject.number(key: String): Float = str(key).toFloatOrNull() ?: 0f
internal fun JsonObject.child(field: String): JsonObject? = this[field] as? JsonObject
internal fun JsonObject.obj(key: String): JsonObject = child(key) ?: JsonObject(emptyMap())
internal fun JsonObject.list(field: String): List<JsonObject> = (this[field] as? JsonArray).orEmpty().map { it.jsonObject }
