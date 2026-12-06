package dev.koga.deeplinklauncher.platform

import org.koin.core.module.Module
import org.koin.dsl.module
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

internal class AwtClipboardReader : ClipboardReader {
    // Resolved lazily: touching the toolkit at construction time breaks headless hosts.
    private val clipboard by lazy {
        if (GraphicsEnvironment.isHeadless()) null else Toolkit.getDefaultToolkit().systemClipboard
    }

    override fun readText(): String? = runCatching {
        val clipboard = clipboard ?: return null
        if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) return null
        clipboard.getData(DataFlavor.stringFlavor) as? String
    }.getOrNull()
}

actual val clipboardModule: Module = module {
    single<ClipboardReader> { AwtClipboardReader() }
}
