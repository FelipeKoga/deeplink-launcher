package dev.koga.deeplinklauncher.reflexspike

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.lang.reflect.Modifier

/** Reflex introspection node: name + state as JSON + actions as closures + focused child. */
interface IntrospectionNode {
    val name: String
    fun state(): JsonElement
    val actions: Map<String, (JsonObject) -> Unit>
    val child: IntrospectionNode? get() = null
}

/**
 * Generic state -> JSON projection by reflection over backing fields. Stands in for what
 * kotlinx.serialization (@Serializable state) or a KSP generator would produce.
 */
fun reflectToJson(value: Any?, depth: Int = 0): JsonElement = when {
    value == null -> JsonNull
    depth > 8 -> JsonPrimitive(value.toString())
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
                    fields.forEach { f ->
                        f.isAccessible = true
                        put(f.name, reflectToJson(f.get(value), depth + 1))
                    }
                },
            )
        }
    }
}

fun JsonObject.string(key: String): String = (this[key] as JsonPrimitive).content
