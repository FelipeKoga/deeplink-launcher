package dev.koga.deeplinklauncher.deeplink.impl.reflex

import androidx.lifecycle.SavedStateHandle
import dev.koga.deeplinklauncher.deeplink.api.domain.model.Folder
import dev.koga.deeplinklauncher.deeplink.api.ui.navigation.DeepLinkRouteEntryPoint
import dev.koga.deeplinklauncher.deeplink.impl.ui.deeplinkdetails.DeepLinkDetailsViewModel
import dev.koga.deeplinklauncher.deeplink.impl.ui.deeplinkdetails.state.DeepLinkDetailsUiState
import dev.koga.deeplinklauncher.deeplink.impl.ui.deeplinkdetails.state.DuplicateAction
import dev.koga.deeplinklauncher.deeplink.impl.ui.deeplinkdetails.state.EditAction
import dev.koga.deeplinklauncher.deeplink.impl.ui.deeplinkdetails.state.LaunchAction
import dev.koga.deeplinklauncher.navigation.AppRoute
import dev.koga.deeplinklauncher.reflex.IntrospectionNode
import dev.koga.deeplinklauncher.reflex.ReflexAction
import dev.koga.deeplinklauncher.reflex.ReflexEntryScope
import dev.koga.deeplinklauncher.reflex.ReflexNodeFactory
import dev.koga.deeplinklauncher.reflex.reflectToJson
import dev.koga.deeplinklauncher.reflex.string
import dev.koga.deeplinklauncher.reflex.viewModel
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import org.koin.core.parameter.parametersOf

internal class DeepLinkReflexNodeFactory : ReflexNodeFactory {
    override fun create(route: AppRoute, scope: ReflexEntryScope): IntrospectionNode? {
        if (route !is DeepLinkRouteEntryPoint.DeepLinkDetails) return null
        // The ViewModel reads its route through SavedStateHandle.toRoute(); provide what NavHost would.
        val handle = SavedStateHandle(mapOf("id" to route.id, "showFolder" to route.showFolder))
        val vm = scope.viewModel<DeepLinkDetailsViewModel> { parametersOf(handle) }
        scope.keepSubscribed(vm.uiState)
        val node = DeepLinkDetailsNode(vm)
        // One-shot messages are a Channel today; surface them as state until they become state (F2).
        scope.keepSubscribed(vm.messages.onEach { node.messages += it })
        return node
    }
}

private class DeepLinkDetailsNode(private val vm: DeepLinkDetailsViewModel) : IntrospectionNode {
    val messages = mutableListOf<String>()

    override val name = "DeepLinkDetails"

    override fun state() = JsonObject(
        (reflectToJson(vm.uiState.value) as JsonObject) + ("messages" to JsonArray(messages.map(::JsonPrimitive))),
    )

    // Depends on the current mode, so it is computed on every read.
    override val actions: Map<String, ReflexAction>
        get() = buildMap {
        when (vm.uiState.value) {
            is DeepLinkDetailsUiState.Launch -> {
                put("Launch", ReflexAction { vm.onAction(LaunchAction.Launch) })
                put("ToggleFavorite", ReflexAction { vm.onAction(LaunchAction.ToggleFavorite) })
                put("Edit", ReflexAction { vm.onAction(LaunchAction.Edit) })
                put("Duplicate", ReflexAction { vm.onAction(LaunchAction.Duplicate) })
                put("Share", ReflexAction { vm.onAction(LaunchAction.Share) })
                put("PinToHomeScreen", ReflexAction { vm.onAction(LaunchAction.PinToHomeScreen) })
                put("AddToShortcut", ReflexAction { vm.onAction(LaunchAction.AddToShortCut) })
                put("CopyLink", ReflexAction { vm.onAction(LaunchAction.NotifyLinkCopied) })
                put("OpenFolder", ReflexAction { vm.onAction(LaunchAction.NavigateToFolder) })
                put("AddFolder", ReflexAction { vm.onAction(LaunchAction.AddFolder) })
                put("ToggleFolder", ReflexAction(listOf("id")) { vm.onAction(LaunchAction.ToggleFolder(folder(it.string("id")))) })
                put("SelectTargetPackage", ReflexAction(listOf("packageName")) {
                    vm.onAction(LaunchAction.SelectTargetPackage(it["packageName"]?.jsonPrimitive?.content))
                })
            }

            is DeepLinkDetailsUiState.Edit -> {
                put("NameChanged", ReflexAction(listOf("text")) { vm.onAction(EditAction.OnNameChanged(it.string("text"))) })
                put("DescriptionChanged", ReflexAction(listOf("text")) { vm.onAction(EditAction.OnDescriptionChanged(it.string("text"))) })
                put("LinkChanged", ReflexAction(listOf("text")) { vm.onAction(EditAction.OnLinkChanged(it.string("text"))) })
                put("ToggleFolder", ReflexAction(listOf("id")) { vm.onAction(EditAction.ToggleFolder(folder(it.string("id")))) })
                put("AddFolder", ReflexAction { vm.onAction(EditAction.AddFolder) })
                put("Delete", ReflexAction { vm.onAction(EditAction.Delete) })
                put("Done", ReflexAction { vm.onAction(EditAction.Back) })
            }

            is DeepLinkDetailsUiState.Duplicate -> {
                put("Submit", ReflexAction(listOf("newLink", "copyAllFields")) {
                    vm.onAction(DuplicateAction.Duplicate(it.string("newLink"), it["copyAllFields"]!!.jsonPrimitive.boolean))
                })
                put("Cancel", ReflexAction { vm.onAction(DuplicateAction.Back) })
            }
        }
    }

    private fun folder(id: String): Folder {
        val folders = when (val state = vm.uiState.value) {
            is DeepLinkDetailsUiState.Launch -> state.folders
            is DeepLinkDetailsUiState.Edit -> state.folders
            is DeepLinkDetailsUiState.Duplicate -> emptyList()
        }
        return folders.firstOrNull { it.id == id } ?: error("No folder with id '$id' in DeepLinkDetails state")
    }
}
