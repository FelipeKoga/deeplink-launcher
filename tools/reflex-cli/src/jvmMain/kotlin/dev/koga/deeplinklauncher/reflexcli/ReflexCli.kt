package dev.koga.deeplinklauncher.reflexcli

import dev.koga.deeplinklauncher.reflex.ReflexGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * NDJSON protocol, one command per line, one JSON response per line:
 *  {"cmd":"ls"}
 *  {"cmd":"do","action":"InputChanged","args":{"text":"myapp://x"}}
 *  {"cmd":"fixture","launchable":["myapp://x"],"clipboard":"myapp://y"}
 *  {"cmd":"guard"}    violations recorded since the last call
 */
fun main() {
    HeadlessApp.installMain()
    ReflexGuard.install()

    HeadlessApp().use { app ->
        generateSequence(::readLine).filter(String::isNotBlank).forEach { line ->
            val response = runCatching { handle(app, Json.parseToJsonElement(line).jsonObject) }
                .getOrElse { error -> buildJsonObject { put("error", error.message ?: error.toString()) } }
            println(Json.encodeToString(JsonElement.serializer(), response))
        }
    }
}

private fun handle(app: HeadlessApp, command: JsonObject): JsonElement = when (command.string("cmd")) {
    "ls" -> app.session.ls()

    "do" -> {
        app.session.send(command.string("action"), command["args"]?.jsonObject ?: JsonObject(emptyMap()))
        OK
    }

    "fixture" -> {
        command["launchable"]?.jsonArray?.forEach { app.fixtures.launchableLinks += it.jsonPrimitive.content }
        command["clipboard"]?.let { app.fixtures.clipboard = it.jsonPrimitive.content }
        OK
    }

    "guard" -> buildJsonObject { put("violations", JsonArray(ReflexGuard.drain().map(::JsonPrimitive))) }

    else -> error("Unknown cmd. Use ls, do, fixture or guard.")
}

private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.content ?: error("Missing '$key'")

private val OK = JsonObject(mapOf("ok" to JsonPrimitive(true)))
