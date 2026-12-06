@file:OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)

package dev.koga.deeplinklauncher.reflexspike

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val json = Json { prettyPrint = true }

/**
 * Modes:
 *  (default)      run the scripted journeys and print timings
 *  --repl         NDJSON on stdin: {"cmd":"ls"} | {"cmd":"do","action":"Search","args":{"text":"x"}}
 *  --no-main      do not install a Main dispatcher (reproduces the headless failure)
 *  --no-collect   do not keep uiState subscribed (reproduces the WhileSubscribed pitfall)
 *  --no-guard     do not install the I/O guard
 */
fun main(args: Array<String>) {
    if ("--no-main" !in args) Dispatchers.setMain(newSingleThreadContext(MAIN_THREAD))
    if ("--no-guard" !in args) Guard.install()

    when {
        "--repl" in args -> repl()
        "--no-collect" in args -> staleStateDemo()
        else -> journeys(args.firstOrNull { it.startsWith("--repeat=") }?.substringAfter("=")?.toInt() ?: 1)
    }
}

private fun repl() {
    val session = Session()
    generateSequence(::readLine).filter { it.isNotBlank() }.forEach { line ->
        val cmd = Json.parseToJsonElement(line).jsonObject
        val out = runCatching {
            when (cmd["cmd"]?.jsonPrimitive?.content) {
                "ls" -> session.ls()
                "do" -> {
                    session.send(cmd["action"]!!.jsonPrimitive.content, cmd["args"]?.jsonObject ?: JsonObject(emptyMap()))
                    JsonObject(mapOf("ok" to JsonPrimitive(true)))
                }
                else -> error("unknown cmd")
            }
        }.getOrElse { JsonObject(mapOf("error" to JsonPrimitive(it.message))) }
        println(Json.encodeToString(JsonObject.serializer(), out))
    }
    session.close()
}

private fun staleStateDemo() {
    val session = Session(keepSubscribed = false)
    session.send("OnInputChanged", args("text" to "myapp://stale"))
    Thread.sleep(500)
    val text = session.focused.state().jsonObject["deepLinkInputState"]!!.jsonObject["text"]!!.jsonPrimitive.content
    println("Without a collector, 500ms after OnInputChanged the state text is: '$text'")
    session.close()
}

private fun journeys(repeat: Int) {
    val t0 = System.nanoTime()
    val warm = Session()
    warm.expect("Home focused") { it.name == "Home" }
    warm.close()
    println("cold start (Koin + in-memory SQLite + DataStore + first state): ${ms(t0)} ms")

    val all = listOf(
        "launch new link opens details and saves history" to ::journeyLaunchNewLink,
        "unknown link shows error and saves nothing" to ::journeyLaunchFailure,
        "favorite from details reflects on home" to ::journeyFavorite,
        "search filters history" to ::journeySearch,
        "edit name is debounced and persisted" to ::journeyEditName,
        "clipboard deeplink is suggested on empty input" to ::journeyClipboardSuggestion,
        "BUG: launch right after typing (no frame in between)" to ::journeyLaunchRace,
        "BUG: action on details before it loads" to ::journeyActionBeforeLoad,
    )
    val suiteStart = System.nanoTime()
    val only = System.getProperty("reflex.only")
    val runs = (1..repeat).flatMap { all.filter { only == null || it.first.contains(only) } }.map { (name, journey) ->
        val start = System.nanoTime()
        val session = Session()
        val outcome = runCatching { journey(session) }
        session.close()
        Triple(name, outcome, ms(start))
    }
    if (repeat > 1) {
        println("suite x$repeat: ${runs.size} journeys in ${ms(suiteStart)} ms")
        runs.groupBy { it.first }.forEach { (name, rs) ->
            val times = rs.map { it.third }.sorted()
            println("  ${rs.count { it.second.isSuccess }}/${rs.size} pass, p50 ${times[times.size / 2]} ms, max ${times.last()} ms  $name")
            rs.firstOrNull { it.second.isFailure && !name.startsWith("BUG") }?.let { println("    first failure: ${it.second.exceptionOrNull()?.message}") }
        }
        return
    }
    val results = runs

    results.forEach { (name, outcome, time) ->
        println("${if (outcome.isSuccess) "PASS" else "FAIL"}  ${time.toString().padStart(4)} ms  $name")
        outcome.exceptionOrNull()?.let { println("      ${it.message}") }
    }

    // Guard self-check: a swallowed exec attempt is still reported.
    runCatching { ProcessBuilder("adb", "devices").start() }
    println("guard violations: ${Guard.violations}")

    val r = Session()
    r.fixtures.launchableLinks += "myapp://product/42"
    type(r, "myapp://product/42")
    r.send("LaunchInputDeepLink")
    r.expect("details") { it.name == "DeepLinkDetails" }
    println("\nsample `ls` after launching:\n" + json.encodeToString(JsonObject.serializer(), r.ls()))
    r.close()
}

/** Types like a user: the next action only happens after the input is visible in state. */
private fun type(s: Session, link: String) {
    s.send("OnInputChanged", args("text" to link))
    s.expect("input shows $link") { it.state().obj("deepLinkInputState").str("text") == link }
}

/**
 * BUG reproduction: HomeViewModel.launchDeepLink() reads the link from the derived uiState instead of
 * launchInput. Sending LaunchInputDeepLink in the same dispatcher turn as OnInputChanged launches "".
 */
private fun journeyLaunchRace(s: Session) {
    s.fixtures.launchableLinks += "myapp://race"
    s.send("OnInputChanged", args("text" to "myapp://race"))
    s.send("LaunchInputDeepLink")
    s.expect("details opened for myapp://race") { it.name == "DeepLinkDetails" }
}

/**
 * BUG reproduction: DeepLinkDetailsViewModel acts on `deepLink.value`, whose initial value is
 * DeepLink.empty. An action that arrives before the row is loaded upserts an empty deeplink.
 */
private fun journeyActionBeforeLoad(s: Session) {
    s.fixtures.launchableLinks += "myapp://early"
    type(s, "myapp://early")
    s.send("LaunchInputDeepLink")
    s.expect("details") { it.name == "DeepLinkDetails" }
    s.send("back")
    s.expect("history has it") { it.name == "Home" && it.state().arr("deepLinks").size == 1 }
    val id = s.focused.state().arr("deepLinks").single().jsonObject.obj("deepLink").str("id")
    s.send("OpenDetails", args("id" to id))
    s.send("ToggleFavorite") // no wait for the details to load
    s.send("back")
    s.expect("home lists exactly the one real link, now favorite", timeoutMs = 1_000) {
        val links = it.state().arr("deepLinks")
        links.size == 1 && links.single().jsonObject.obj("deepLink").str("isFavorite") == "true"
    }
}

private fun journeyClipboardSuggestion(s: Session) {
    s.fixtures.setClipboard("myapp://from-clipboard")
    type(s, "x")
    type(s, "")
    s.expect("clipboard suggestion offered on empty input") {
        it.state().obj("deepLinkInputState").arr("suggestions").any { sug ->
            sug.jsonObject["\$type"]!!.jsonPrimitive.content == "Clipboard"
        }
    }
}

private fun journeyLaunchNewLink(s: Session) {
    s.fixtures.launchableLinks += "myapp://product/42"
    s.expect("Home") { it.name == "Home" }
    s.send("OnInputChanged", args("text" to "myapp://product/42"))
    s.expect("input updated") { it.state().obj("deepLinkInputState").str("text") == "myapp://product/42" }
    s.send("LaunchInputDeepLink")
    s.expect("details opened for the new link") {
        it.name == "DeepLinkDetails" && it.state().obj("details").obj("deepLink").str("link") == "myapp://product/42"
    }
    s.send("back")
    s.expect("history has 1 link and input is cleared") {
        it.name == "Home" && it.state().arr("deepLinks").size == 1 &&
            it.state().obj("deepLinkInputState").str("text") == ""
    }
    check(s.fixtures.launchedLinks == listOf("myapp://product/42")) { "launched ${s.fixtures.launchedLinks}" }
    check(s.fixtures.analytics.any { it.first == "deeplink_created" }) { "analytics ${s.fixtures.analytics}" }
}

private fun journeyLaunchFailure(s: Session) {
    type(s, "nope://x")
    s.send("LaunchInputDeepLink")
    s.expect("error shown") {
        it.state().obj("deepLinkInputState").str("errorMessage") == "No app found to handle this deep link: nope://x"
    }
    s.expect("still on home with empty history") { it.name == "Home" && it.state().arr("deepLinks").isEmpty() }
}

private fun journeyFavorite(s: Session) {
    s.fixtures.launchableLinks += "myapp://a"
    type(s, "myapp://a")
    s.send("LaunchInputDeepLink")
    s.expect("details loaded") { it.name == "DeepLinkDetails" && it.state().obj("details").obj("deepLink").str("link") == "myapp://a" }
    s.send("ToggleFavorite")
    s.expect("favorite in details") { it.state().obj("details").obj("deepLink").str("isFavorite") == "true" }
    s.send("back")
    s.expect("favorites tab has it") { it.name == "Home" && it.state().arr("favorites").size == 1 }
}

private fun journeySearch(s: Session) {
    s.fixtures.launchableLinks += listOf("myapp://alpha", "myapp://beta")
    listOf("myapp://alpha", "myapp://beta").forEach { link ->
        type(s, link)
        s.send("LaunchInputDeepLink")
        s.expect("details") { it.name == "DeepLinkDetails" }
        s.send("back")
        s.expect("home") { it.name == "Home" }
    }
    s.expect("2 links") { it.state().arr("deepLinks").size == 2 }
    s.send("Search", args("text" to "beta"))
    s.expect("only beta") {
        val links = it.state().arr("deepLinks")
        links.size == 1 && links[0].jsonObject.obj("deepLink").str("link") == "myapp://beta"
    }
}

private fun journeyEditName(s: Session) {
    s.fixtures.launchableLinks += "myapp://edit"
    type(s, "myapp://edit")
    s.send("LaunchInputDeepLink")
    s.expect("details") { it.name == "DeepLinkDetails" }
    s.send("Edit")
    s.expect("edit mode") { it.state().str("\$type") == "Edit" }
    s.send("OnNameChanged", args("text" to "Product page"))
    s.expect("name persisted after debounce") { it.state().obj("deepLink").str("name") == "Product page" }
    s.send("EditBack")
    s.send("back")
    s.expect("home shows name") {
        it.name == "Home" && it.state().arr("deepLinks").single().jsonObject.obj("deepLink").str("name") == "Product page"
    }
}

private fun args(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
private fun kotlinx.serialization.json.JsonElement.obj(key: String) = jsonObject[key]!!.jsonObject
private fun kotlinx.serialization.json.JsonElement.arr(key: String): JsonArray = jsonObject[key]!!.jsonArray
private fun kotlinx.serialization.json.JsonElement.str(key: String) = jsonObject[key]!!.jsonPrimitive.content
private fun ms(start: Long) = (System.nanoTime() - start) / 1_000_000
