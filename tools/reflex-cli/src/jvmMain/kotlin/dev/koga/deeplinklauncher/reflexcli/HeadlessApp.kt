package dev.koga.deeplinklauncher.reflexcli

import dev.koga.deeplinklauncher.analytics.impl.di.analyticsModule
import dev.koga.deeplinklauncher.coroutines.di.coroutinesModule
import dev.koga.deeplinklauncher.database.di.databaseModule
import dev.koga.deeplinklauncher.database.di.inMemoryDatabaseModule
import dev.koga.deeplinklauncher.deeplink.impl.di.deepLinkModule
import dev.koga.deeplinklauncher.home.impl.di.homeModule
import dev.koga.deeplinklauncher.home.impl.ui.navigation.HomeRoute
import dev.koga.deeplinklauncher.navigation.di.navigationModule
import dev.koga.deeplinklauncher.preferences.di.preferencesModule
import dev.koga.deeplinklauncher.preferences.di.temporaryPreferencesModule
import dev.koga.deeplinklauncher.reflex.REFLEX_MAIN_THREAD
import dev.koga.deeplinklauncher.reflex.ReflexSession
import dev.koga.deeplinklauncher.uievent.di.uiEventModule
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.test.setMain
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

/**
 * One isolated headless app: production Koin modules, then in-memory storage and edge fixtures
 * loaded last so they override the platform bindings. Each instance has its own database.
 */
class HeadlessApp : AutoCloseable {
    val fixtures = Fixtures()

    private val koinApplication: KoinApplication = koinApplication {
        allowOverride(true)
        modules(
            analyticsModule,
            coroutinesModule,
            navigationModule,
            uiEventModule,
            databaseModule,
            preferencesModule,
            deepLinkModule,
            homeModule,
            inMemoryDatabaseModule,
            temporaryPreferencesModule,
            fixtures.module,
        )
    }

    val session = ReflexSession(koinApplication.koin, root = HomeRoute.Home)

    override fun close() {
        session.close()
        koinApplication.close()
    }

    companion object {
        /** Installs the single-threaded Main dispatcher every ViewModel runs on. Call once per process. */
        @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
        fun installMain() {
            Dispatchers.setMain(newSingleThreadContext(REFLEX_MAIN_THREAD))
        }
    }
}
