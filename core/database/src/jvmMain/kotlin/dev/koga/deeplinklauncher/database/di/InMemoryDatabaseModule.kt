package dev.koga.deeplinklauncher.database.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.koga.deeplinklauncher.database.DeepLinkLauncherDatabase
import dev.koga.deeplinklauncher.database.DriverFactory
import org.koin.dsl.module
import java.util.Properties

/**
 * Overrides the on-disk driver with a private in-memory SQLite database. Load after
 * [databaseModule] in headless hosts (Reflex CLI, behavior tests) so they never touch user data.
 */
val inMemoryDatabaseModule = module {
    single<DriverFactory> {
        object : DriverFactory {
            override fun createDriver(databaseName: String): SqlDriver = JdbcSqliteDriver(
                url = JdbcSqliteDriver.IN_MEMORY,
                properties = Properties(),
                schema = DeepLinkLauncherDatabase.Schema,
            )
        }
    }
}
