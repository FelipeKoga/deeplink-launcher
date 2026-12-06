package dev.koga.deeplinklauncher.home.impl.di

import dev.koga.deeplinklauncher.home.impl.reflex.HomeReflexNodeFactory
import dev.koga.deeplinklauncher.home.impl.ui.component.targets.DeepLinkTargetsDropdownManager
import dev.koga.deeplinklauncher.reflex.ReflexNodeFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

actual val platformHomeUiModule: Module = module {
    factory { DeepLinkTargetsDropdownManager(get(), get(), CoroutineScope(Dispatchers.IO)) }
    single { HomeReflexNodeFactory() } bind ReflexNodeFactory::class
}
