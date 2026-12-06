package dev.koga.deeplinklauncher.platform

import org.koin.core.module.Module

/**
 * Port to the system clipboard. Platform implementations stay thin so headless hosts
 * (Reflex CLI, tests) can swap in a fixture.
 */
interface ClipboardReader {
    fun readText(): String?
}

expect val clipboardModule: Module
