package dev.koga.deeplinklauncher.reflex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import dev.koga.deeplinklauncher.navigation.AppRoute
import kotlinx.coroutines.flow.Flow
import org.koin.core.Koin
import org.koin.core.parameter.ParametersDefinition
import kotlin.reflect.KClass

/**
 * Contributed by each feature impl (bind ReflexNodeFactory::class) for the routes it owns.
 * Lives inside the impl so it can reach `internal` ViewModels and actions.
 */
public interface ReflexNodeFactory {
    public fun create(route: AppRoute, scope: ReflexEntryScope): IntrospectionNode?
}

/** One back stack entry: owns the ViewModels created for it and keeps their state hot. */
public class ReflexEntryScope(
    public val koin: Koin,
    public val store: ViewModelStore,
    private val subscribe: (Flow<*>) -> Unit,
) {
    /**
     * Keeps [flow] collected for the lifetime of the entry. Needed because ViewModels expose
     * `stateIn(WhileSubscribed)` state, which never leaves its initial value without a collector.
     */
    public fun keepSubscribed(flow: Flow<*>): Unit = subscribe(flow)

    public fun <VM : ViewModel> viewModel(
        kClass: KClass<VM>,
        parameters: ParametersDefinition? = null,
    ): VM = ViewModelProvider.create(
        store = store,
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
                koin.get<Any>(kClass, null, parameters) as T
        },
    )[kClass]
}

public inline fun <reified VM : ViewModel> ReflexEntryScope.viewModel(
    noinline parameters: ParametersDefinition? = null,
): VM = viewModel(VM::class, parameters)
