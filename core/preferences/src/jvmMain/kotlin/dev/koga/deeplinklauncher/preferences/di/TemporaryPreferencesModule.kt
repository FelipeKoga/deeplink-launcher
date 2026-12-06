package dev.koga.deeplinklauncher.preferences.di

import dev.koga.deeplinklauncher.preferences.datastore.createDataStore
import dev.koga.deeplinklauncher.preferences.datastore.dataStoreFileName
import org.koin.dsl.module
import java.nio.file.Files

/**
 * Overrides the app-data DataStore with one in a fresh temporary directory. Load after
 * [preferencesModule] in headless hosts so they never touch the user's preferences.
 */
val temporaryPreferencesModule = module {
    single {
        val directory = Files.createTempDirectory("dll-preferences").toFile().apply { deleteOnExit() }
        createDataStore(path = { directory.resolve(dataStoreFileName).path })
    }
}
