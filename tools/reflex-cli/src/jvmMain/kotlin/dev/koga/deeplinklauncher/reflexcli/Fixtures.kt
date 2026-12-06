package dev.koga.deeplinklauncher.reflexcli

import dev.koga.deeplinklauncher.analytics.api.AnalyticsTracker
import dev.koga.deeplinklauncher.deeplink.api.domain.manager.DeepLinkTargetStateManager
import dev.koga.deeplinklauncher.deeplink.api.domain.model.DeepLinkTarget
import dev.koga.deeplinklauncher.devicebridge.api.DeviceBridge
import dev.koga.deeplinklauncher.platform.ClipboardReader
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.koin.dsl.module
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Fixtures for the OS edges only: device bridge (adb/xcrun), launch target, analytics and clipboard.
 * Everything above them (repositories, use cases, ViewModels) is production code.
 */
class Fixtures {
    /** Links the fixture device can open; anything else fails like `am start` with no handler. */
    val launchableLinks: MutableSet<String> = mutableSetOf()
    val launchedLinks: MutableList<String> = mutableListOf()
    val analytics: MutableList<Pair<String, Map<String, String>>> = mutableListOf()
    var clipboard: String? = null

    private val device = DeepLinkTarget.Device(
        id = "fixture-device",
        name = "Fixture Pixel",
        platform = DeviceBridge.Platform.ANDROID,
    )

    val module = module {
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

        single<ClipboardReader> {
            object : ClipboardReader {
                override fun readText(): String? = clipboard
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
                FixtureProcess(exitCode = 0, stderr = "")
            } else {
                FixtureProcess(exitCode = 1, stderr = "Error: Activity not started, unable to resolve Intent")
            }
        }
    }

    private class FixtureProcess(private val exitCode: Int, stderr: String) : Process() {
        private val errorStream = ByteArrayInputStream(stderr.toByteArray())
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = InputStream.nullInputStream()
        override fun getErrorStream(): InputStream = errorStream
        override fun waitFor(): Int = exitCode
        override fun exitValue(): Int = exitCode
        override fun destroy() = Unit
    }
}
