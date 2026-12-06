package dev.koga.deeplinklauncher.platform

import org.koin.core.module.Module
import org.koin.dsl.module

internal class IosClipboardReader : ClipboardReader {
    override fun readText(): String? = null
}

actual val clipboardModule: Module = module {
    single<ClipboardReader> { IosClipboardReader() }
}
