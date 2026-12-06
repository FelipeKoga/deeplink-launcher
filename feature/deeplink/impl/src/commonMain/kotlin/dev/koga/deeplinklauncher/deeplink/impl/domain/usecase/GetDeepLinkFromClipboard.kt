package dev.koga.deeplinklauncher.deeplink.impl.domain.usecase

import dev.koga.deeplinklauncher.deeplink.api.domain.usecase.ValidateDeepLink
import dev.koga.deeplinklauncher.platform.ClipboardReader

internal class GetDeepLinkFromClipboard(
    private val clipboardReader: ClipboardReader,
    private val validateDeepLink: ValidateDeepLink,
) {
    operator fun invoke(): String? {
        val text = clipboardReader.readText() ?: return null
        return text.takeIf(validateDeepLink::isValid)
    }
}
