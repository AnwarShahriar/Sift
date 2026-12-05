package io.github.anwarshahriar.sift.engine.bundle

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Reading helpers for the rules classes. They run only on documents that already match their schema,
// so a missing field or wrong type here is a bug in the rules, and throwing is fine.

/** A field that the schema requires. */
internal operator fun JsonElement.get(key: String): JsonElement = jsonObject.getValue(key)

/** A string field's value, or null when the field is null or absent. */
internal fun JsonElement.str(key: String): String? =
    (jsonObject[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal val JsonElement.isNull: Boolean get() = this is JsonNull

/** JSON Schema counts 7.0 as an integer, so read through double. */
internal val JsonElement.int: Int get() = jsonPrimitive.double.toInt()

internal val JsonElement.bool: Boolean get() = jsonPrimitive.boolean

internal val JsonElement.items: List<JsonElement> get() = jsonArray

/** The element itself, or null for JSON null. */
internal fun JsonElement.orNull(): JsonElement? = takeUnless { it.isNull }

internal val JsonElement.strings: List<String> get() = (this as JsonArray).map { it.jsonPrimitive.content }
