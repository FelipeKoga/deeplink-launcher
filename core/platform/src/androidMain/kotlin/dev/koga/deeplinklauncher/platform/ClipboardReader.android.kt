package dev.koga.deeplinklauncher.platform

import android.content.ClipboardManager
import android.content.Context
import org.koin.core.module.Module
import org.koin.dsl.module

internal class AndroidClipboardReader(
    private val context: Context,
) : ClipboardReader {
    override fun readText(): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        if (!clipboard.hasPrimaryClip()) return null
        return clipboard.primaryClip?.getItemAt(0)?.text?.toString()
    }
}

actual val clipboardModule: Module = module {
    single<ClipboardReader> { AndroidClipboardReader(get()) }
}
