package io.github.anwarshahriar.sift.engine.bundle

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A JSON document the tests edit by JSON Pointer. kotlinx JSON is immutable, so each edit rebuilds the path. */
class JsonDoc(var json: JsonElement) {
    /** Sets the value at [pointer]; null writes JSON null. */
    fun set(pointer: String, value: Any?) {
        json = json.replaceAt(segments(pointer), toJson(value))
    }

    /** Sets several fields of the object at [pointer]. */
    fun merge(pointer: String, vararg fields: Pair<String, Any?>) {
        fields.forEach { (key, value) -> set("$pointer/$key", value) }
    }

    fun remove(pointer: String) {
        json = json.replaceAt(segments(pointer), null)
    }

    /** Removes every element of the array at [pointer] matching [predicate]. */
    fun removeWhere(pointer: String, predicate: (JsonElement) -> Boolean) {
        set(pointer, JsonArray(get(pointer).items.filterNot(predicate)))
    }

    fun get(pointer: String): JsonElement = segments(pointer).fold(json) { node, key ->
        when (node) {
            is JsonObject -> node.getValue(key)
            is JsonArray -> node[key.toInt()]
            else -> error("no $key under a primitive at $pointer")
        }
    }

    override fun toString() = json.toString()

    companion object {
        fun resource(name: String) =
            JsonDoc(Json.parseToJsonElement(JsonDoc::class.java.getResource("/bundle/$name")!!.readText()))
    }
}

private fun segments(pointer: String) = pointer.removePrefix("/").split("/").filter { it.isNotEmpty() }

private fun toJson(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    else -> error("can't turn ${value::class} into JSON")
}

/** Replaces the element at [path], or removes it when [value] is null. */
private fun JsonElement.replaceAt(path: List<String>, value: JsonElement?): JsonElement {
    if (path.isEmpty()) return value ?: error("can't remove the root")
    val key = path.first()
    val rest = path.drop(1)
    return when (this) {
        is JsonObject -> {
            val updated = toMutableMap()
            when {
                rest.isNotEmpty() -> updated[key] = getValue(key).replaceAt(rest, value)
                value == null -> updated.remove(key)
                else -> updated[key] = value
            }
            JsonObject(updated)
        }
        is JsonArray -> {
            val index = key.toInt()
            val updated = toMutableList()
            if (rest.isEmpty() && value == null) updated.removeAt(index) else updated[index] = this[index].replaceAt(rest, value)
            JsonArray(updated)
        }
        else -> error("can't descend into a primitive with $key")
    }
}
