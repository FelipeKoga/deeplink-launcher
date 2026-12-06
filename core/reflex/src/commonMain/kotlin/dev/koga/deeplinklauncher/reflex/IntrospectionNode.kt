package dev.koga.deeplinklauncher.reflex

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reflex introspection node: what a user can see ([state]) and do ([actions]) on a screen.
 * "If a user can see it, it's in state. If a user can do it, it's in actions."
 */
public interface IntrospectionNode {
    /** Stable screen identifier. */
    public val name: String

    public fun state(): JsonElement

    public val actions: Map<String, ReflexAction>

    /** Focused nested node (tabs, embedded panes), if any. */
    public val child: IntrospectionNode? get() = null
}

/**
 * A user interaction. [params] documents the JSON arguments [run] expects. Actions carry no logic:
 * they translate JSON into a ViewModel action and nothing else.
 */
public class ReflexAction(
    public val params: List<String> = emptyList(),
    public val run: (JsonObject) -> Unit,
)

public fun JsonObject.string(key: String): String =
    (this[key] as? JsonPrimitive)?.content ?: error("Missing argument '$key'")
