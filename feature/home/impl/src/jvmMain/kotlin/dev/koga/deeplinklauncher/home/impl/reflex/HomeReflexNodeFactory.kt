package dev.koga.deeplinklauncher.home.impl.reflex

import dev.koga.deeplinklauncher.deeplink.api.domain.model.DeepLink
import dev.koga.deeplinklauncher.deeplink.api.ui.navigation.DeepLinkRouteEntryPoint
import dev.koga.deeplinklauncher.home.impl.ui.HomeAction
import dev.koga.deeplinklauncher.home.impl.ui.HomeTabPage
import dev.koga.deeplinklauncher.home.impl.ui.HomeViewModel
import dev.koga.deeplinklauncher.home.impl.ui.navigation.HomeRoute
import dev.koga.deeplinklauncher.navigation.AppRoute
import dev.koga.deeplinklauncher.reflex.IntrospectionNode
import dev.koga.deeplinklauncher.reflex.ReflexAction
import dev.koga.deeplinklauncher.reflex.ReflexEntryScope
import dev.koga.deeplinklauncher.reflex.ReflexNodeFactory
import dev.koga.deeplinklauncher.reflex.reflectToJson
import dev.koga.deeplinklauncher.reflex.string
import dev.koga.deeplinklauncher.reflex.viewModel
import dev.koga.deeplinklauncher.settings.api.ui.navigation.SettingsRouteEntryPoint

internal class HomeReflexNodeFactory : ReflexNodeFactory {
    override fun create(route: AppRoute, scope: ReflexEntryScope): IntrospectionNode? {
        if (route != HomeRoute.Home) return null
        val vm = scope.viewModel<HomeViewModel>()
        scope.keepSubscribed(vm.uiState)
        return HomeNode(vm)
    }
}

/** Actions reference deeplinks by id; the node resolves the object from the visible state. */
private class HomeNode(private val vm: HomeViewModel) : IntrospectionNode {
    override val name = "Home"

    override fun state() = reflectToJson(vm.uiState.value)

    override val actions: Map<String, ReflexAction> = mapOf(
        "InputChanged" to ReflexAction(listOf("text")) { vm.onAction(HomeAction.OnInputChanged(it.string("text"))) },
        "LaunchInput" to ReflexAction { vm.onAction(HomeAction.LaunchInputDeepLink) },
        "SuggestionClicked" to ReflexAction(listOf("text")) { args ->
            val suggestion = vm.uiState.value.deepLinkInputState.suggestions.first { it.text == args.string("text") }
            vm.onAction(HomeAction.OnSuggestionClicked(suggestion))
        },
        "Search" to ReflexAction(listOf("text")) { vm.onAction(HomeAction.Search(it.string("text"))) },
        "Launch" to ReflexAction(listOf("id")) { vm.onAction(HomeAction.LaunchDeepLink(deepLink(it.string("id")))) },
        "ToggleFavorite" to ReflexAction(listOf("id")) { vm.onAction(HomeAction.ToggleFavorite(deepLink(it.string("id")))) },
        "OpenDetails" to ReflexAction(listOf("id")) {
            vm.onAction(HomeAction.Navigate(DeepLinkRouteEntryPoint.DeepLinkDetails(it.string("id"), showFolder = true)))
        },
        "OpenFolder" to ReflexAction(listOf("id")) {
            vm.onAction(HomeAction.Navigate(DeepLinkRouteEntryPoint.FolderDetails(it.string("id"))))
        },
        "AddFolder" to ReflexAction { vm.onAction(HomeAction.Navigate(DeepLinkRouteEntryPoint.AddFolder)) },
        "OpenSettings" to ReflexAction { vm.onAction(HomeAction.Navigate(SettingsRouteEntryPoint)) },
        "TabSelected" to ReflexAction(listOf("tab")) { vm.onAction(HomeAction.TabSelected(HomeTabPage.valueOf(it.string("tab")))) },
        "OnboardingShown" to ReflexAction { vm.onAction(HomeAction.OnOnboardingShown) },
    )

    private fun deepLink(id: String): DeepLink =
        vm.uiState.value.deepLinks.firstOrNull { it.deepLink.id == id }?.deepLink
            ?: error("No deeplink with id '$id' in Home state")
}
