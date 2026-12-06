package dev.koga.deeplinklauncher.reflexspike

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import dev.koga.deeplinklauncher.analytics.impl.di.analyticsModule
import dev.koga.deeplinklauncher.coroutines.di.coroutinesModule
import dev.koga.deeplinklauncher.database.di.databaseModule
import dev.koga.deeplinklauncher.deeplink.api.ui.navigation.DeepLinkRouteEntryPoint
import dev.koga.deeplinklauncher.deeplink.impl.di.deepLinkModule
import dev.koga.deeplinklauncher.home.impl.di.homeModule
import dev.koga.deeplinklauncher.home.impl.ui.HomeAction
import dev.koga.deeplinklauncher.home.impl.ui.HomeViewModel
import dev.koga.deeplinklauncher.home.impl.ui.state.HomeUiState
import dev.koga.deeplinklauncher.navigation.AppNavigator
import dev.koga.deeplinklauncher.navigation.AppRoute
import dev.koga.deeplinklauncher.navigation.di.navigationModule
import dev.koga.deeplinklauncher.preferences.di.preferencesModule
import dev.koga.deeplinklauncher.uievent.di.uiEventModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import kotlin.reflect.KClass

/**
 * Headless app: production Koin graph + fixtures, a core-owned back stack, and the focus tree.
 * [keepSubscribed] = false reproduces what happens when nobody collects `uiState`.
 */
class Session(private val keepSubscribed: Boolean = true) {
    val fixtures = Fixtures()

    val koin: Koin = koinApplication {
        allowOverride(true)
        modules(
            analyticsModule,
            deepLinkModule,
            preferencesModule,
            homeModule,
            navigationModule,
            databaseModule,
            coroutinesModule,
            uiEventModule,
            fixtures.module,
        )
    }.koin.also(fixtures::installClipboard)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stack = ArrayDeque<Entry>()

    private class Entry(val route: AppRoute, val store: ViewModelStore, val node: IntrospectionNode, val collector: Job?)

    init {
        // The navigator is a fire-and-forget Channel; the core has to own the back stack itself.
        val navigator = koin.get<AppNavigator>()
        scope.launch {
            navigator.destination.collect { route ->
                when (route) {
                    AppRoute.PopBackStack -> pop()
                    else -> push(route)
                }
            }
        }
        onMain { push(HomeRootRoute) }
    }

    /** Deepest focused node, with container-lent actions (`back`) merged in. */
    val focused: IntrospectionNode
        get() = onMain {
            val top = stack.last().node
            if (stack.size == 1) {
                top
            } else {
                object : IntrospectionNode by top {
                    override val actions = top.actions + ("back" to { _: JsonObject -> onMain { pop() } })
                }
            }
        }

    fun ls(): JsonObject = onMain {
        val node = focused
        buildJsonObject {
            put("name", node.name)
            put("stack", stack.joinToString(" > ") { it.node.name })
            put("state", node.state())
            put("actions", JsonPrimitive(node.actions.keys.joinToString(", ")))
        }
    }

    fun send(action: String, args: JsonObject = JsonObject(emptyMap())) {
        val node = focused
        val handler = node.actions[action] ?: error("Action '$action' not available on ${node.name}: ${node.actions.keys}")
        onMain { handler(args) }
    }

    /** Poll like the Reflex test SDK: wait until [predicate] holds or fail after [timeoutMs]. */
    fun expect(description: String, timeoutMs: Long = 2_000, predicate: (IntrospectionNode) -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { predicate(focused) }.getOrDefault(false)) return
            Thread.sleep(5)
        }
        error("Expectation failed after ${timeoutMs}ms: $description\nls = ${ls()}")
    }

    fun close() = onMain {
        while (stack.isNotEmpty()) stack.removeLast().store.clear()
        scope.cancel()
        koin.close()
    }

    private fun push(route: AppRoute) {
        val store = ViewModelStore()
        val node = when (route) {
            HomeRootRoute -> homeNode(store)
            is DeepLinkRouteEntryPoint.DeepLinkDetails -> deepLinkDetailsNode(store, route)
            else -> opaqueNode(route)
        }
        stack.addLast(Entry(route, store, node, null))
    }

    private fun pop() {
        if (stack.size <= 1) return
        val entry = stack.removeLast()
        entry.collector?.cancel()
        entry.store.clear()
    }

    private fun <T : ViewModel> provide(store: ViewModelStore, kClass: KClass<T>, build: () -> T): T =
        ViewModelProvider.create(
            store = store,
            factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <VM : ViewModel> create(modelClass: KClass<VM>, extras: CreationExtras): VM = build() as VM
            },
        )[kClass]

    private fun keepHot(store: ViewModelStore, flow: StateFlow<*>) {
        if (!keepSubscribed) return
        // Tie the collector to the entry: cancelled when the VM store is cleared.
        val job = scope.launch { flow.collect { } }
        store.put("reflex-collector", object : ViewModel() {
            override fun onCleared() = job.cancel()
        })
    }

    private fun homeNode(store: ViewModelStore): IntrospectionNode {
        val vm = provide(store, HomeViewModel::class) { koin.get<HomeViewModel>() }
        keepHot(store, vm.uiState)
        fun item(id: String) = vm.uiState.value.deepLinks.first { it.deepLink.id == id }.deepLink
        return object : IntrospectionNode {
            override val name = "Home"
            override fun state() = reflectToJson(vm.uiState.value as HomeUiState)
            override val actions: Map<String, (JsonObject) -> Unit> = mapOf(
                "OnInputChanged" to { a -> vm.onAction(HomeAction.OnInputChanged(a.string("text"))) },
                "LaunchInputDeepLink" to { _ -> vm.onAction(HomeAction.LaunchInputDeepLink) },
                "Search" to { a -> vm.onAction(HomeAction.Search(a.string("text"))) },
                // Actions take whole domain objects today; the CLI adapts IDs -> objects from state.
                "ToggleFavorite" to { a -> vm.onAction(HomeAction.ToggleFavorite(item(a.string("id")))) },
                "OpenDetails" to { a ->
                    vm.onAction(HomeAction.Navigate(DeepLinkRouteEntryPoint.DeepLinkDetails(a.string("id"), showFolder = true)))
                },
                "OnOnboardingShown" to { _ -> vm.onAction(HomeAction.OnOnboardingShown) },
            )
        }
    }

    /**
     * DeepLinkDetailsViewModel and its actions are `internal` to :feature:deeplink:impl, so a module
     * outside impl can only reach them by reflection. This is the visibility finding of the spike.
     */
    private fun deepLinkDetailsNode(store: ViewModelStore, route: DeepLinkRouteEntryPoint.DeepLinkDetails): IntrospectionNode {
        val pkg = "dev.koga.deeplinklauncher.deeplink.impl.ui.deeplinkdetails"
        @Suppress("UNCHECKED_CAST")
        val kClass = Class.forName("$pkg.DeepLinkDetailsViewModel").kotlin as KClass<ViewModel>
        // The VM reads its route through SavedStateHandle.toRoute(); emulate what NavHost puts there.
        val handle = SavedStateHandle(mapOf("id" to route.id, "showFolder" to route.showFolder))
        val vm = provide(store, kClass) { koin.get(kClass, null) { parametersOf(handle) } }
        val uiState = kClass.java.getMethod("getUiState").invoke(vm) as StateFlow<*>
        keepHot(store, uiState)
        val actionType = Class.forName("$pkg.state.DeepLinkDetailsAction")
        val onAction = kClass.java.getMethod("onAction", actionType)
        fun obj(name: String) = Class.forName("$pkg.state.$name").getField("INSTANCE").get(null)
        fun data(name: String, arg: Any?) = Class.forName("$pkg.state.$name").constructors.single().newInstance(arg)
        return object : IntrospectionNode {
            override val name = "DeepLinkDetails"
            override fun state() = reflectToJson(uiState.value)
            override val actions: Map<String, (JsonObject) -> Unit> = mapOf(
                "Launch" to { _ -> onAction.invoke(vm, obj("LaunchAction\$Launch")) },
                "ToggleFavorite" to { _ -> onAction.invoke(vm, obj("LaunchAction\$ToggleFavorite")) },
                "Edit" to { _ -> onAction.invoke(vm, obj("LaunchAction\$Edit")) },
                "EditBack" to { _ -> onAction.invoke(vm, obj("EditAction\$Back")) },
                "OnNameChanged" to { a -> onAction.invoke(vm, data("EditAction\$OnNameChanged", a.string("text"))) },
                "Delete" to { _ -> onAction.invoke(vm, obj("EditAction\$Delete")) },
            )
        }
    }

    private fun opaqueNode(route: AppRoute) = object : IntrospectionNode {
        override val name = route::class.simpleName ?: "Unknown"
        override fun state() = reflectToJson(route)
        override val actions: Map<String, (JsonObject) -> Unit> = emptyMap()
    }

    private object HomeRootRoute : AppRoute
}

/** All ViewModel interaction happens on the (single-threaded) Main dispatcher, like the UI would. */
fun <T> onMain(block: () -> T): T =
    if (Thread.currentThread().name.startsWith(MAIN_THREAD)) block() else runBlocking(Dispatchers.Main) { block() }

const val MAIN_THREAD = "reflex-main"
