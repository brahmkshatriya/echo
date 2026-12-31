package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoLogger
import dev.brahmkshatriya.echo.dsl.EchoMessages
import dev.brahmkshatriya.echo.dsl.EchoNativeDriver
import dev.brahmkshatriya.echo.dsl.EchoScope
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.EchoWebView
import dev.brahmkshatriya.echo.dsl.InMemoryEchoAccounts
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PlatformKind
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.RuntimeTier
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask
import dev.brahmkshatriya.echo.models.album
import dev.brahmkshatriya.echo.models.artist
import dev.brahmkshatriya.echo.models.playlist
import dev.brahmkshatriya.echo.models.radio
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.models.toStreamMedia
import dev.brahmkshatriya.echo.models.track
import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EchoDslScopesTest {
    private class RecordedHostState {
        val accounts = InMemoryEchoAccounts()
        val shownMessages = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val emitted = mutableListOf<ExtensionEvent>()
        val driverCalls = mutableListOf<String>()
    }

    @Test
    fun hostServicesAreDirectlyAccessibleInsideAllNestedDslScopes() = runBlocking {
        val state = RecordedHostState()
        val def = extension {
            configureAuthAndSettings()
            configureFeedsAndMedia()
            configureActionsLyricsTrackerUiAndPlayer()
        }

        val runtime = def.instantiate(createServices(state))

        val authResult = runtime.submitFormLogin("email_login", mapOf("email" to "user@example.com"))
        assertEquals("u-1", authResult.accounts.single().id)
        assertEquals("user@example.com", authResult.secrets.data["email"])
        state.accounts.applyAuthResult(authResult)
        assertEquals("user@example.com", state.accounts.getSecret("email"))
        assertTrue("formLogin:dsl-test" in state.logs)

        runtime.invokeSettingAction("clear_cache")
        assertTrue("Cleared dsl-test" in state.shownMessages)

        val homeTabs = runtime.homeTabs()
        assertEquals(listOf("main"), homeTabs.map { it.id })
        val homePage = runtime.homePage(homeTabs.first(), null)
        assertEquals(1, homePage.items.size)
        assertTrue("homePage:dsl-test" in state.logs)

        val loadedTrack = runtime.loadTrack(track("t-1", "Song"))
        assertEquals("dsl-test", loadedTrack.extras["ext"])

        runtime.invokeCustomAction("ping", ActionContext(target = ActionTarget.Track))
        assertTrue("Ping from dsl-test" in state.shownMessages)

        val authSurface = runtime.loadUiSurface(EchoUiSurfaceId.auth("device"))
        assertNotNull(authSurface)
        val authActionResp = runtime.invokeUiAction(
            surfaceId = EchoUiSurfaceId.auth("device"),
            actionId = "verify",
            payload = null,
            values = mapOf("code" to "424242"),
        )
        assertTrue(authActionResp.close)
        assertEquals("u-ui", state.accounts.current()?.id)
        assertEquals("424242", state.accounts.getSecret("code"))

        val surface = runtime.loadUiSurface(EchoUiSurfaceId.setting("driver_status"))
        assertNotNull(surface)
        val uiResp = runtime.invokeUiAction(EchoUiSurfaceId.setting("driver_status"), "refresh", null)
        assertTrue(uiResp.refresh)
        assertTrue(state.emitted.any { it is ExtensionEvent.UiInvalidated })

        val deck = runtime.playerCreateDeck(EchoPlayerDeckConfig())
        assertEquals("deck-1", deck.deckId)
        assertTrue("createDeck" in state.driverCalls)
    }

    private fun EchoScope.configureAuthAndSettings() {
        settings.category("cache", "Cache") {
            action("clear_cache", "Clear Cache") {
                storage.delete(EchoStorage.StorageArea.Cache, "home.json")
                messages.show("Cleared ${info.id}")
            }
        }
        settings.custom("driver_status", "Driver Status") {
            render {
                card(title = info.name, subtitle = driver.platformKey) {
                    text("Driver ready: ${driver.isAvailable}")
                }
            }
            onAction { _, _, _ ->
                events.emit(ExtensionEvent.UiInvalidated(EchoUiSurfaceId.setting("driver_status")))
                EchoUiActionResponse(refresh = true)
            }
        }
        auth {
            onAccountChanged { account, secrets ->
                if (account != null) {
                    log.debug("account:${account.id}:${secrets["email"].orEmpty()}")
                }
            }
            formLogin("email_login", "Email") {
                field("email", "Email", FormField.FieldType.Email)
                onSubmit { values ->
                    val email = values.getValue("email")
                    log.info("formLogin:${info.id}")
                    AuthResult(
                        account = Account("u-1", email),
                        secrets = mapOf("email" to email),
                    )
                }
            }
            webLogin("web", "Web", "https://example.com/login") {
                onComplete { _ ->
                    AuthResult(
                        account = Account("u-2", "Web"),
                        secrets = mapOf("web" to "ok"),
                    )
                }
            }
            customLogin("device", "Device Code") {
                render {
                    text("Sign in to ${info.name}")
                    textField("code", "One-time code")
                    button("Verify", actionId = "verify")
                }
                onAction { actionId, _, values ->
                    if (actionId == "verify") {
                        accounts.upsert(
                            account = Account("u-ui", "UI User"),
                            secrets = mapOf("code" to values.getValue("code")),
                            replaceSecrets = true,
                            select = true,
                        )
                        EchoUiActionResponse(message = "Signed in", close = true)
                    } else {
                        EchoUiActionResponse(refresh = true)
                    }
                }
            }
        }
    }

    private fun EchoScope.configureFeedsAndMedia() {
        home {
            feed {
                tabs { listOf(Tab("main", info.name)) }
                page { _, _ ->
                    log.info("homePage:${info.id}")
                    val t = track("t-1", "Track") {
                        extra("ext", info.id)
                    }
                    listOf(FeedItem.Media(t)).toFeedPage()
                }
            }
        }
        search {
            suggestions {
                load { q ->
                    log.debug("suggest:$q:${info.id}")
                    listOf(QuickSearchItem.Query(q))
                }
                delete { log.debug("delete:${info.id}") }
            }
            feed { _ ->
                page { _, _ -> emptyList<FeedItem>().toFeedPage() }
            }
        }
        feeds {
            feed { ref ->
                page { _, _ ->
                    log.debug("feed:${ref.id}:${info.id}")
                    emptyList<FeedItem>().toFeedPage()
                }
            }
        }
        tracks {
            load { partial ->
                track(partial.id, partial.title) {
                    extra("ext", info.id)
                    streamable("mp3", quality = 320)
                }
            }
            stream { partial, _: Streamable ->
                log.debug("stream:${partial.id}:${network.state}")
                "https://example.com/${partial.id}.mp3".toStreamMedia()
            }
            chapters { emptyList() }
            feed { _ -> page { _, _ -> emptyList<FeedItem>().toFeedPage() } }
        }
        albums {
            load { partial -> album(partial.id, partial.title) { extra("ext", info.id) } }
            tracks { _, _ -> emptyList<Track>().toFeedPage() }
        }
        artists {
            load { partial -> artist(partial.id, partial.name) { extra("ext", info.id) } }
            feed { _ -> page { _, _ -> emptyList<FeedItem>().toFeedPage() } }
        }
        playlists {
            load { partial -> playlist(partial.id, partial.title) { extra("ext", info.id) } }
            tracks { _, _ -> emptyList<Track>().toFeedPage() }
            editing {
                create { title, _ ->
                    log.debug("create:${info.id}")
                    playlist("pl-1", title)
                }
            }
        }
        radio {
            from { item, _ -> radio("r-1", item.id) { extra("ext", info.id) } }
            tracks { _, _ -> emptyList<Track>().toFeedPage() }
        }
    }

    private fun EchoScope.configureActionsLyricsTrackerUiAndPlayer() {
        actions {
            like {
                check { accounts.getSecret("email") != null }
                set { _, _ -> messages.show("Liked in ${info.id}") }
            }
            follow {
                check { false }
                count { 1L }
                set { _, _ -> log.info("follow:${info.id}") }
            }
            share { item -> "https://example.com/${info.id}/${item.id}" }
            custom("ping", "Ping", setOf(ActionTarget.Track)) { _ ->
                messages.show("Ping from ${info.id}")
            }
        }
        lyrics {
            forTrack { t, _ ->
                log.debug("lyrics:${info.id}")
                listOf(Lyrics("l-1", t.title)).toFeedPage()
            }
            search { q, _ -> listOf(Lyrics("l-2", q)).toFeedPage() }
            load { l -> l.copy(content = Lyrics.Simple(info.id)) }
        }
        tracker {
            onTrackChanged { _: TrackPlaybackDetails? -> log.debug("track:${info.id}") }
            mark {
                thresholdMs { 30_000L }
                handle { log.debug("mark:${info.id}") }
            }
        }
        links {
            resolve { _ ->
                log.debug("link:${info.id}")
                null
            }
        }
        ui {
            block("banner") {
                render {
                    card(title = info.name, subtitle = driver.platformKey) {
                        text("Driver ready: ${driver.isAvailable}")
                    }
                }
                onAction { _, _, _ ->
                    events.emit(ExtensionEvent.UiInvalidated(EchoUiSurfaceId.block("banner")))
                    EchoUiActionResponse(refresh = true)
                }
            }
        }
        player("p-1", "Player") {
            createDeck { _ ->
                driver.call("createDeck")
                EchoPlayerDeckCreated(deckId = "deck-1")
            }
            load { _, _, _, _ -> driver.call("load") }
            play { _ -> driver.call("play") }
            pause { _ -> driver.call("pause") }
            stop { _ -> driver.call("stop") }
            seekTo { _, _ -> driver.call("seekTo") }
            setVolume { _, _ -> driver.call("setVolume") }
            setMuted { _, _ -> driver.call("setMuted") }
            setSpeed { _, _ -> driver.call("setSpeed") }
            closeDeck { _ -> driver.call("closeDeck") }
        }
    }

    private fun createServices(state: RecordedHostState): EchoHostServices = EchoHostServices(
        info = ExtensionInfo(
            id = "dsl-test",
            packageId = "dev.example.dsltest",
            name = "DSL Test",
            version = "1.0.0",
            echoVersion = "0.1.0",
            platform = PlatformKind.Linux,
            runtime = RuntimeTier.Wasm,
        ),
        http = HttpClient(),
        storage = object : EchoStorage {
            override suspend fun readBytes(area: EchoStorage.StorageArea, path: String): ByteArray? = null
            override suspend fun writeBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) = Unit
            override suspend fun delete(area: EchoStorage.StorageArea, path: String): Boolean = true
            override suspend fun list(area: EchoStorage.StorageArea, dir: String): List<String> = emptyList()
        },
        accounts = state.accounts,
        messages = object : EchoMessages {
            override suspend fun show(text: String) {
                state.shownMessages += text
            }
            override suspend fun show(text: String, actionLabel: String, onAction: suspend () -> Unit) {
                state.shownMessages += text
            }
        },
        webView = object : EchoWebView {
            override suspend fun run(task: WebViewTask): WebViewResult = error("unused")
        },
        extensions = object : EchoExtensions {
            override suspend fun list(): List<RemoteExtensionInfo> = emptyList()
            override suspend fun listWith(capability: Capability): List<RemoteExtensionInfo> = emptyList()
            override suspend fun get(id: String): RemoteExtension? = null
        },
        log = object : EchoLogger {
            override suspend fun debug(message: String) {
                state.logs += message
            }
            override suspend fun info(message: String) {
                state.logs += message
            }
            override suspend fun warn(message: String) {
                state.logs += message
            }
            override suspend fun error(message: String, cause: String?) {
                state.logs += message
            }
        },
        events = EchoEventEmitter { state.emitted += it },
        driver = object : EchoNativeDriver {
            override val isAvailable: Boolean = true
            override val platformKey: String = "linux-x64"
            override suspend fun call(method: String, payload: ByteArray): ByteArray {
                state.driverCalls += method
                return ByteArray(0)
            }
        },
    )
}
