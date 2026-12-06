package dev.koga.deeplinklauncher.reflex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import dev.koga.deeplinklauncher.navigation.AppNavigator
import dev.koga.deeplinklauncher.navigation.AppRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.Koin

/**
 * Headless app: a core-owned back stack fed by [AppNavigator], one [ViewModelStore] per entry and
 * the focus tree the CLI talks to. Requires a single-threaded `Dispatchers.Main` on a thread named [REFLEX_MAIN_THREAD]; the host installs it.
 */
public class ReflexSession(
    private val koin: Koin,
    root: AppRoute,
) {
    private val factories = koin.getAll<ReflexNodeFactory>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stack = ArrayDeque<Entry>()

    private class Entry(val route: AppRoute, val store: ViewModelStore, val node: IntrospectionNode)

    init {
        // AppNavigator is a fire-and-forget Channel with a single consumer; the session is that consumer.
        val navigator = koin.get<AppNavigator>()
        scope.launch {
            navigator.destination.collect { route ->
                if (route == AppRoute.PopBackStack) pop() else push(route)
            }
        }
        onMain { push(root) }
    }

    /** Deepest focused node, with container-lent actions (`back`) merged in. */
    public val focused: IntrospectionNode
        get() = onMain {
            val top = stack.last().node
            val node = generateSequence(top) { it.child }.last()
            if (stack.size == 1) {
                node
            } else {
                object : IntrospectionNode by node {
                    override val actions = node.actions + ("back" to ReflexAction { onMain { pop() } })
                }
            }
        }

    public fun ls(): JsonObject = onMain {
        val node = focused
        buildJsonObject {
            put("name", node.name)
            put("stack", JsonArray(stack.map { JsonPrimitive(it.node.name) }))
            put("state", node.state())
            put(
                "actions",
                JsonObject(node.actions.mapValues { (_, action) -> JsonArray(action.params.map(::JsonPrimitive)) }),
            )
        }
    }

    public fun send(action: String, args: JsonObject = JsonObject(emptyMap())) {
        val node = focused
        val handler = node.actions[action]
            ?: error("Action '$action' not available on ${node.name}. Available: ${node.actions.keys}")
        onMain { handler.run(args) }
    }

    /** Polls like the Reflex test SDK: returns once [predicate] holds, fails after [timeoutMs]. */
    public fun expect(description: String, timeoutMs: Long = 2_000, predicate: (IntrospectionNode) -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { predicate(focused) }.getOrDefault(false)) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("Expectation failed after ${timeoutMs}ms: $description\nls = ${ls()}")
    }

    public fun close(): Unit = onMain {
        while (stack.isNotEmpty()) stack.removeLast().store.clear()
        scope.cancel()
    }

    private fun push(route: AppRoute) {
        val store = ViewModelStore()
        val entryScope = ReflexEntryScope(koin, store) { flow -> keepSubscribed(store, flow) }
        val node = factories.firstNotNullOfOrNull { it.create(route, entryScope) } ?: opaqueNode(route)
        stack.addLast(Entry(route, store, node))
    }

    private fun pop() {
        if (stack.size <= 1) return
        stack.removeLast().store.clear()
    }

    private fun keepSubscribed(store: ViewModelStore, flow: kotlinx.coroutines.flow.Flow<*>) {
        val job = scope.launch { flow.collect { } }
        store.put("reflex-subscription-${job.hashCode()}", object : ViewModel() {
            override fun onCleared() = job.cancel()
        })
    }

    /** Screens without a factory yet: visible by name and route arguments, no actions. */
    private fun opaqueNode(route: AppRoute) = object : IntrospectionNode {
        override val name = route::class.simpleName ?: "Unknown"
        override fun state() = reflectToJson(route)
        override val actions: Map<String, ReflexAction> = emptyMap()
    }

    private companion object {
        const val POLL_MILLIS = 5L
    }
}

/** Name of the single thread that plays the role of the UI thread in headless hosts. */
public const val REFLEX_MAIN_THREAD: String = "reflex-main"

/** Runs [block] on the Reflex main thread, re-entrantly (nested calls run inline). */
public fun <T> onMain(block: () -> T): T =
    if (Thread.currentThread().name == REFLEX_MAIN_THREAD) block() else runBlocking(Dispatchers.Main) { block() }
