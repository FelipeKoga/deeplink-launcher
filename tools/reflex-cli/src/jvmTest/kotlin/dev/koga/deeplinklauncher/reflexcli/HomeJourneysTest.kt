package dev.koga.deeplinklauncher.reflexcli

import dev.koga.deeplinklauncher.reflex.ReflexGuard
import org.junit.After
import org.junit.Before
import org.junit.BeforeClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Behavior tests: user journeys through the production ViewModels, no device, no UI. */
class HomeJourneysTest {
    private lateinit var app: HeadlessApp

    @Before
    fun setUp() {
        app = HeadlessApp()
    }

    @After
    fun tearDown() {
        app.close()
        assertEquals(emptyList(), ReflexGuard.drain(), "unfixtured I/O attempted")
    }

    @Test
    fun `launching a new link opens details and saves it to history`() = with(app) {
        launchNew("myapp://product/42")
        act("back")
        expect("history has the link and the input is cleared") {
            it.name == "Home" &&
                it.state().links().map { link -> link.str("link") } == listOf("myapp://product/42") &&
                it.state().obj("deepLinkInputState").str("text") == ""
        }
        assertEquals(listOf("myapp://product/42"), fixtures.launchedLinks)
        assertTrue(fixtures.analytics.any { it.first == "deeplink_created" })
    }

    @Test
    fun `an unknown link shows an error and saves nothing`() = with(app) {
        type("nope://x")
        act("LaunchInput")
        expect("error shown") {
            it.state().obj("deepLinkInputState").str("errorMessage") == "No app found to handle this deep link: nope://x"
        }
        expect("still on home with empty history") { it.name == "Home" && it.state().links().isEmpty() }
    }

    @Test
    fun `favoriting in details shows up in the home favorites`() = with(app) {
        launchNew("myapp://a")
        act("ToggleFavorite")
        expect("favorite in details") { it.state().obj("details").obj("deepLink").str("isFavorite") == "true" }
        act("back")
        expect("favorites has it") { it.name == "Home" && it.state().links("favorites").size == 1 }
    }

    @Test
    fun `search filters the history`() = with(app) {
        listOf("myapp://alpha", "myapp://beta").forEach { link ->
            launchNew(link)
            act("back")
            expect("home") { it.name == "Home" }
        }
        expect("two links") { it.state().links().size == 2 }
        act("Search", "text" to "beta")
        expect("only beta") { it.state().links().map { link -> link.str("link") } == listOf("myapp://beta") }
    }

    @Test
    fun `editing the name is debounced and persisted`() = with(app) {
        launchNew("myapp://edit")
        act("Edit")
        expect("edit mode") { it.state().str("\$type") == "Edit" }
        act("NameChanged", "text" to "Product page")
        expect("name persisted after debounce") { it.state().obj("deepLink").str("name") == "Product page" }
        act("Done")
        act("back")
        expect("home shows the name") {
            it.name == "Home" && it.state().links().singleOrNull()?.str("name") == "Product page"
        }
    }

    @Test
    fun `a deeplink in the clipboard is suggested on empty input`() = with(app) {
        fixtures.clipboard = "myapp://from-clipboard"
        type("x")
        type("")
        expect("clipboard suggestion offered") {
            it.state().obj("deepLinkInputState").arr("suggestions").any { suggestion ->
                suggestion.str("\$type") == "Clipboard" && suggestion.str("text") == "myapp://from-clipboard"
            }
        }
    }

    /** Regression for B1: launching in the same turn as typing used to launch "". */
    @Test
    fun `launching right after typing launches the typed link`() = with(app) {
        fixtures.launchableLinks += "myapp://race"
        act("InputChanged", "text" to "myapp://race")
        act("LaunchInput")
        expect("details opened for myapp://race") { it.name == "DeepLinkDetails" && it.state().detailsLink() == "myapp://race" }
        assertEquals(listOf("myapp://race"), fixtures.launchedLinks)
    }

    /** Regression for B2: an action before details loaded used to persist a phantom deeplink (id = ""). */
    @Test
    fun `an action sent before details load applies to the real deeplink`() = with(app) {
        launchNew("myapp://early")
        act("back")
        expect("history has it") { it.name == "Home" && it.state().links().size == 1 }
        val id = session.focused.state().links().single().str("id")!!

        act("OpenDetails", "id" to id)
        act("ToggleFavorite") // no wait for the details to load
        expect("details loaded and favorited") { it.state().obj("details").obj("deepLink").str("isFavorite") == "true" }
        act("back")
        expect("exactly the real link, now favorite") {
            val links = it.state().links()
            links.size == 1 && links.single().str("id") == id && links.single().str("isFavorite") == "true"
        }
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun installHost() {
            HeadlessApp.installMain()
            ReflexGuard.install()
        }
    }
}
