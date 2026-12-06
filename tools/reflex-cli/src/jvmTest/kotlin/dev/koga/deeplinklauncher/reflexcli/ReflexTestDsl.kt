package dev.koga.deeplinklauncher.reflexcli

import dev.koga.deeplinklauncher.reflex.IntrospectionNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Minimal Kotlin port of the Reflex test SDK vocabulary: `do` an action, then `expect` on state. */
fun HeadlessApp.act(action: String, vararg args: Pair<String, Any>) =
    session.send(action, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v.toString()) }))

fun HeadlessApp.expect(description: String, timeoutMs: Long = 2_000, predicate: (IntrospectionNode) -> Boolean) =
    session.expect(description, timeoutMs, predicate)

/** Types like a user: the next action only happens once the input is visible in state. */
fun HeadlessApp.type(link: String) {
    act("InputChanged", "text" to link)
    expect("input shows $link") { it.state().obj("deepLinkInputState").str("text") == link }
}

fun HeadlessApp.launchNew(link: String) {
    fixtures.launchableLinks += link
    type(link)
    act("LaunchInput")
    expect("details opened for $link") { it.name == "DeepLinkDetails" && it.state().detailsLink() == link }
}

fun JsonElement.obj(key: String): JsonObject = jsonObject[key]!!.jsonObject
fun JsonElement.arr(key: String): JsonArray = jsonObject[key]!!.jsonArray
fun JsonElement.str(key: String): String? = (jsonObject[key] as? JsonPrimitive)?.takeUnless { it.toString() == "null" }?.content

fun JsonElement.detailsLink(): String? = obj("details").obj("deepLink").str("link")
fun JsonElement.links(key: String = "deepLinks"): List<JsonObject> = arr(key).map { it.jsonObject.obj("deepLink") }
