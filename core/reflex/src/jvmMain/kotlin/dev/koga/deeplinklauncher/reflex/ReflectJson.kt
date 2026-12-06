package dev.koga.deeplinklauncher.reflex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.lang.reflect.Modifier

/**
 * State -> JSON by reflection over backing fields. Interim projection until screen State types are
 * @Serializable (phase F2); `$type` carries the class name so sealed states stay distinguishable.
 */
public fun reflectToJson(value: Any?): JsonElement = reflectToJson(value, depth = 0)

private fun reflectToJson(value: Any?, depth: Int): JsonElement = when {
    value == null -> JsonNull
    depth > MAX_DEPTH -> JsonPrimitive(value.toString())
    value is String -> JsonPrimitive(value)
    value is Number -> JsonPrimitive(value)
    value is Boolean -> JsonPrimitive(value)
    value is Enum<*> -> JsonPrimitive(value.name)
    value is ByteArray -> JsonPrimitive("<${value.size} bytes>")
    value is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to reflectToJson(v, depth + 1) })
    value is Iterable<*> -> JsonArray(value.map { reflectToJson(it, depth + 1) })
    value.javaClass.name.startsWith("kotlinx.datetime") -> JsonPrimitive(value.toString())
    else -> {
        val fields = generateSequence<Class<*>>(value.javaClass) { it.superclass }
            .takeWhile { it != Any::class.java }
            .flatMap { it.declaredFields.asSequence() }
            .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            .toList()
        if (fields.isEmpty()) {
            JsonPrimitive(value.javaClass.simpleName)
        } else {
            JsonObject(
                buildMap {
                    put("\$type", JsonPrimitive(value.javaClass.simpleName))
                    fields.forEach { field ->
                        field.isAccessible = true
                        put(field.name, reflectToJson(field.get(value), depth + 1))
                    }
                },
            )
        }
    }
}

private const val MAX_DEPTH = 8
