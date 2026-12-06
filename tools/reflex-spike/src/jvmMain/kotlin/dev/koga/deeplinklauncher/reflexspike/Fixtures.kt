package dev.koga.deeplinklauncher.reflexspike

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.koga.deeplinklauncher.analytics.api.AnalyticsTracker
import dev.koga.deeplinklauncher.database.DeepLinkLauncherDatabase
import dev.koga.deeplinklauncher.database.Deeplink
import dev.koga.deeplinklauncher.database.converter.localDateTimeAdapter
import dev.koga.deeplinklauncher.deeplink.api.domain.manager.DeepLinkTargetStateManager
import dev.koga.deeplinklauncher.deeplink.api.domain.model.DeepLinkTarget
import dev.koga.deeplinklauncher.devicebridge.api.DeviceBridge
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.koin.dsl.module
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.Permission
import java.util.Properties

/**
 * Fixtures for every external edge: OS process (adb/xcrun), desktop browser, disk and analytics.
 * Everything else (repositories, use cases, ViewModels) is the production code.
 */
class Fixtures {
    /** Links the fake device "can open". Anything else behaves like adb returning an error. */
    val launchableLinks = mutableSetOf<String>()
    val launchedLinks = mutableListOf<String>()
    val analytics = mutableListOf<Pair<String, Map<String, String>>>()

    /** Process-local clipboard: no system clipboard access, works with java.awt.headless=true. */
    val clipboard = java.awt.datatransfer.Clipboard("reflex-fixture")

    fun setClipboard(text: String) = clipboard.setContents(java.awt.datatransfer.StringSelection(text), null)

    /**
     * GetDeepLinkFromClipboard is an expect/actual *class* (no interface) that grabs the system
     * clipboard in its constructor. There is no seam, so the spike allocates it without running the
     * constructor and swaps the field. A real implementation needs an interface in the api.
     */
    fun installClipboard(koin: org.koin.core.Koin) {
        val type = Class.forName("dev.koga.deeplinklauncher.deeplink.impl.domain.usecase.GetDeepLinkFromClipboard")
        val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        val instance = unsafe.allocateInstance(type)
        type.getDeclaredField("clipboard").apply { isAccessible = true }.set(instance, clipboard)
        type.getDeclaredField("validateDeepLink").apply { isAccessible = true }
            .set(instance, koin.get<dev.koga.deeplinklauncher.deeplink.api.domain.usecase.ValidateDeepLink>())
        koin.declare<Any>(instance, secondaryTypes = listOf(type.kotlin), allowOverride = true)
    }

    private val device = DeepLinkTarget.Device(
        id = "fixture-device",
        name = "Fixture Pixel",
        platform = DeviceBridge.Platform.ANDROID,
    )

    val module = module {
        single<DeepLinkLauncherDatabase> {
            val driver = JdbcSqliteDriver(
                url = JdbcSqliteDriver.IN_MEMORY,
                properties = Properties(),
                schema = DeepLinkLauncherDatabase.Schema,
            )
            DeepLinkLauncherDatabase(
                driver = driver,
                Deeplink.Adapter(
                    createdAtAdapter = localDateTimeAdapter,
                    lastLaunchedAtAdapter = localDateTimeAdapter,
                ),
            )
        }

        single<DataStore<Preferences>> {
            val dir = Files.createTempDirectory("reflex-spike").toFile()
            PreferenceDataStoreFactory.create(produceFile = { dir.resolve("user.preferences_pb") })
        }

        single<DeviceBridge> { FixtureDeviceBridge() }

        single<DeepLinkTargetStateManager> {
            object : DeepLinkTargetStateManager {
                override val targets: StateFlow<List<DeepLinkTarget>> = MutableStateFlow(listOf(device))
                override val current: StateFlow<DeepLinkTarget> = MutableStateFlow(device)
                override fun select(deeplinkTarget: DeepLinkTarget) = Unit
                override fun next() = Unit
                override fun prev() = Unit
            }
        }

        single<AnalyticsTracker> {
            object : AnalyticsTracker {
                override fun logEvent(name: String, parameters: Map<String, String>) {
                    synchronized(analytics) { analytics += name to parameters }
                }
            }
        }
    }

    private inner class FixtureDeviceBridge : DeviceBridge {
        override val installed: Boolean = true
        override val devices: List<DeviceBridge.Device> = listOf(
            DeviceBridge.Device(device.id, device.name, active = true, isEmulator = true, platform = device.platform),
        )

        override fun track(): Flow<List<DeviceBridge.Device>> = flowOf(devices)

        override suspend fun launch(id: String, link: String): Process {
            launchedLinks += link
            return if (link in launchableLinks) {
                FakeProcess(exit = 0, stderr = "")
            } else {
                FakeProcess(exit = 1, stderr = "Error: Activity not started, unable to resolve Intent")
            }
        }
    }

    private class FakeProcess(private val exit: Int, stderr: String) : Process() {
        private val err = ByteArrayInputStream(stderr.toByteArray())
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = InputStream.nullInputStream()
        override fun getErrorStream(): InputStream = err
        override fun waitFor(): Int = exit
        override fun exitValue(): Int = exit
        override fun destroy() = Unit
    }
}

/**
 * Reflex's "guard": blocks any process spawn or non-loopback socket in the host process and
 * records the violation even when the caller swallows the exception.
 * JDK 17 still allows a SecurityManager (JEP 411 deprecates it; JDK 24 disables it permanently).
 */
object Guard {
    val violations = mutableListOf<String>()

    class Violation(message: String) : SecurityException(message)

    fun install() {
        @Suppress("DEPRECATION")
        System.setSecurityManager(object : SecurityManager() {
            override fun checkPermission(perm: Permission) = Unit
            override fun checkPermission(perm: Permission, context: Any?) = Unit

            override fun checkExec(cmd: String) = violation("process exec: $cmd")

            override fun checkConnect(host: String, port: Int) {
                if (host != "localhost" && host != "127.0.0.1" && port != -1) violation("connect: $host:$port")
            }
        })
    }

    private fun violation(message: String): Nothing {
        synchronized(violations) { violations += message }
        throw Violation("Reflex guard: $message")
    }
}
