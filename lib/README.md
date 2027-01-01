# Module lib

Welcome to the **Echo Extension SDK Cookbook**.

Echo extensions are Kotlin Multiplatform modules compiled into a single sandboxed `.ewasm` WebAssembly package that runs across **Android, Linux, macOS, Windows, iOS, and Web** — with only **JDK 21** required locally to build and test.

Instead of subclassing large base classes, you declare a top-level [Extension][dev.brahmkshatriya.echo.Extension] built with [extension][dev.brahmkshatriya.echo.dsl.extension] and register only the capability blocks you need on [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope]. Echo infers your extension's [Capability][dev.brahmkshatriya.echo.models.Capability] set automatically and renders native Material 3 UI, playback queues, settings, auth dialogs, custom screens, and CLI commands on every platform.

## SDK Package Map

- [dev.brahmkshatriya.echo] — Entry-point annotation ([Extension][dev.brahmkshatriya.echo.Extension]) and DSL markers ([EchoDsl][dev.brahmkshatriya.echo.EchoDsl], [EchoModelDsl][dev.brahmkshatriya.echo.EchoModelDsl]).
- [dev.brahmkshatriya.echo.dsl] — Root [extension][dev.brahmkshatriya.echo.dsl.extension] builder, [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope], [EchoServices][dev.brahmkshatriya.echo.dsl.EchoServices], capability scopes, [SettingsScope][dev.brahmkshatriya.echo.dsl.SettingsScope], [EchoStorage][dev.brahmkshatriya.echo.dsl.EchoStorage], [EchoDatabase][dev.brahmkshatriya.echo.dsl.EchoDatabase], [EchoAccounts][dev.brahmkshatriya.echo.dsl.EchoAccounts], [EchoWebView][dev.brahmkshatriya.echo.dsl.EchoWebView], [EchoExtensions][dev.brahmkshatriya.echo.dsl.EchoExtensions], [EchoFiles][dev.brahmkshatriya.echo.dsl.EchoFiles], [EchoImageProcessor][dev.brahmkshatriya.echo.dsl.EchoImageProcessor], [EchoNativeDriver][dev.brahmkshatriya.echo.dsl.EchoNativeDriver], [EchoUiScope][dev.brahmkshatriya.echo.dsl.EchoUiScope], [CliFeatureScope][dev.brahmkshatriya.echo.dsl.CliFeatureScope], and [EchoPlayerEngineScope][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope].
- [dev.brahmkshatriya.echo.models] — Serializable domain models and builders ([Track][dev.brahmkshatriya.echo.models.Track], [Album][dev.brahmkshatriya.echo.models.Album], [Artist][dev.brahmkshatriya.echo.models.Artist], [Playlist][dev.brahmkshatriya.echo.models.Playlist], [Radio][dev.brahmkshatriya.echo.models.Radio], [FeedPage][dev.brahmkshatriya.echo.models.FeedPage], [FeedItem][dev.brahmkshatriya.echo.models.FeedItem], [Streamable][dev.brahmkshatriya.echo.models.Streamable], [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia], [Lyrics][dev.brahmkshatriya.echo.models.Lyrics], [PlayerBackground][dev.brahmkshatriya.echo.models.PlayerBackground], [ImageEncodeOptions][dev.brahmkshatriya.echo.models.ImageEncodeOptions], [EchoError][dev.brahmkshatriya.echo.models.EchoError], [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent], [EchoUiNode][dev.brahmkshatriya.echo.models.EchoUiNode], [DbSchema][dev.brahmkshatriya.echo.models.DbSchema]).
- [dev.brahmkshatriya.echo.manifest] — Package manifest schema ([EchoManifest][dev.brahmkshatriya.echo.manifest.EchoManifest], [EchoExtensionEntry][dev.brahmkshatriya.echo.manifest.EchoExtensionEntry], [EchoExtensionPermissions][dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions], [EchoLinkRule][dev.brahmkshatriya.echo.manifest.EchoLinkRule], [EchoDriverArtifact][dev.brahmkshatriya.echo.manifest.EchoDriverArtifact], [EchoAdultContent][dev.brahmkshatriya.echo.manifest.EchoAdultContent]).
- [dev.brahmkshatriya.echo.sandbox] — Host/guest permission helpers ([EchoSandboxPermissions][dev.brahmkshatriya.echo.sandbox.EchoSandboxPermissions]) and cross-extension recursion guards ([EchoCrossExtensionGuard][dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard]).
- [dev.brahmkshatriya.echo.protocol] — Low-level CBOR wire protocol ([EchoBridgeDispatcher][dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher], [EchoWireRequest][dev.brahmkshatriya.echo.protocol.EchoWireRequest], [EchoHostCallbackRequest][dev.brahmkshatriya.echo.protocol.EchoHostCallbackRequest]).

---

## 1. Project Setup & Manifest Configuration

For a ready-made repository with a Gradle wrapper, sample tests, and GitHub Actions release workflow, start from [echo-extension-template](https://github.com/brahmkshatriya/echo-extension-template). To configure a project yourself, add `mavenCentral()` to `settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "my-echo-extension"
```

Apply `dev.brahmkshatriya.echo.wasm` in `build.gradle.kts` and configure `echoExtensionRepo` (which emits [EchoManifest][dev.brahmkshatriya.echo.manifest.EchoManifest] and [EchoExtensionEntry][dev.brahmkshatriya.echo.manifest.EchoExtensionEntry] entries inside the `.ewasm` archive):

```kotlin
plugins {
    id("dev.brahmkshatriya.echo.wasm") version "1.2.0"
}

echoExtensionRepo {
    packageId = "com.example.myprovider"
    version = "1.0.0"
    versionCode = 1
    minEchoVersion = "0.1.0"
    author("Your Name", "https://github.com/your-username")
    repoUrl = "https://github.com/your-username/my-echo-extension"
    license = "GPL-3.0"

    extension("music_demo") {
        name = "Music Demo"
        description = "Streams catalog tracks and playlists from Example Music."
        icon = "icon.png" // optional: placed in assets/icon.png or src/commonMain/resources/
        tags("music", "streaming")
        adultContent("no") // EchoAdultContent: "no" (default), "maybe", or "yes"

        permissions {
            http("api.music.example", "*.cdn.music.example")
            // Optional host capabilities — declare only what your extension actually uses:
            // webSocket("realtime.music.example")
            // tcp("192.168.1.50:6600")
            // udp("239.255.255.250:1900")
            // webView("music.example", "*.music.example")
            // extensions("lrclib") // or extensions() for any loaded extension
            // files()
            // nativeDriver()
        }

        links {
            https("music.example", "www.music.example")
            custom("musicdemo")
        }
    }
}
```

**Build rules & defaults:**
- **Dual-match IDs:** Every `extension("<id>")` in Gradle must match a top-level `@Extension("<id>")` `val`/`var` or zero-parameter `fun` declared inside a non-empty `package` (see [Extension][dev.brahmkshatriya.echo.Extension]; verified by `./gradlew echoCheck`). Multiple `@Extension` entries can share one `.ewasm` package, compiled into a generated [EchoBundle][dev.brahmkshatriya.echo.dsl.EchoBundle], and share [packageStorage][dev.brahmkshatriya.echo.dsl.EchoServices.packageStorage].
- **Included dependencies:** The plugin automatically configures `wasmWasi` compilation and adds `dev.brahmkshatriya.echo:lib`, `dev.brahmkshatriya.echo:test`, `kotlinx-serialization-json`, `kotlinx-datetime` (with IANA zoneinfo), and Ktor (`ktor-client-core` with `WebSockets` + `ktor-network` wired to WASI). Any extra KMP `wasmWasi` libraries added to `commonMain` are bundled into `extension.wasm` automatically.
- **Permissions ([EchoExtensionPermissions][dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions]):** [storage][dev.brahmkshatriya.echo.dsl.EchoServices.storage], [packageStorage][dev.brahmkshatriya.echo.dsl.EchoServices.packageStorage], [accounts][dev.brahmkshatriya.echo.dsl.EchoServices.accounts], and [imageProcessor][dev.brahmkshatriya.echo.dsl.EchoServices.imageProcessor] are always available without declaring permissions. All other host services (`http`, `webSocket`, `tcp`, `udp`, `webView`, `extensions`, `files`, `nativeDriver`) are allowlisted and enforced by the host.

---

## 2. Anatomy of an Extension (`EchoScope`, `EchoServices` & Lifecycle)

Every extension starts with [Extension][dev.brahmkshatriya.echo.Extension] and [extension][dev.brahmkshatriya.echo.dsl.extension], which produces an [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition]. Inside the lambda, `this` is [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope], and every nested capability scope implements [EchoServices][dev.brahmkshatriya.echo.dsl.EchoServices] directly — so [http][dev.brahmkshatriya.echo.dsl.EchoServices.http], [storage][dev.brahmkshatriya.echo.dsl.EchoServices.storage], [packageStorage][dev.brahmkshatriya.echo.dsl.EchoServices.packageStorage], [accounts][dev.brahmkshatriya.echo.dsl.EchoServices.accounts], [messages][dev.brahmkshatriya.echo.dsl.EchoServices.messages] ([EchoMessages][dev.brahmkshatriya.echo.dsl.EchoMessages]), [webView][dev.brahmkshatriya.echo.dsl.EchoServices.webView], [extensions][dev.brahmkshatriya.echo.dsl.EchoServices.extensions], [network][dev.brahmkshatriya.echo.dsl.EchoServices.network] ([EchoNetwork][dev.brahmkshatriya.echo.dsl.EchoNetwork] / [NetworkState][dev.brahmkshatriya.echo.models.NetworkState]), [log][dev.brahmkshatriya.echo.dsl.EchoServices.log] ([EchoLogger][dev.brahmkshatriya.echo.dsl.EchoLogger]), [events][dev.brahmkshatriya.echo.dsl.EchoServices.events], [driver][dev.brahmkshatriya.echo.dsl.EchoServices.driver], [files][dev.brahmkshatriya.echo.dsl.EchoServices.files], [imageProcessor][dev.brahmkshatriya.echo.dsl.EchoServices.imageProcessor] ([EchoImageProcessor][dev.brahmkshatriya.echo.dsl.EchoImageProcessor]), and [info][dev.brahmkshatriya.echo.dsl.EchoServices.info] ([ExtensionInfo][dev.brahmkshatriya.echo.models.ExtensionInfo], [PlatformKind][dev.brahmkshatriya.echo.models.PlatformKind], [RuntimeTier][dev.brahmkshatriya.echo.models.RuntimeTier]) are directly in scope everywhere.

[EchoDsl][dev.brahmkshatriya.echo.EchoDsl] isolates capability blocks from accidental outer-scope calls, while [EchoModelDsl][dev.brahmkshatriya.echo.EchoModelDsl] isolates media builders without hiding [EchoServices][dev.brahmkshatriya.echo.dsl.EchoServices]. Missing required declarations (e.g., `home` without `page`, or `tracks` without `load`) fail fast with [EchoDslException][dev.brahmkshatriya.echo.dsl.EchoDslException].

```kotlin
package com.example.myprovider

import dev.brahmkshatriya.echo.Extension
import dev.brahmkshatriya.echo.dsl.extension
import kotlinx.serialization.json.Json

private val ApiJson = Json { ignoreUnknownKeys = true }

@Extension("music_demo")
val musicDemo = extension {
    onStart {
        log.info("Started ${info.name} v${info.version} on ${info.platform} (${network.current()})")
    }
    onSelected {
        log.debug("Extension selected by user")
    }
    onStop {
        // Close derived HttpClients, EchoDatabase handles, or sockets (3.5s shutdown budget)
    }
}
```

See lifecycle hooks [onStart][dev.brahmkshatriya.echo.dsl.EchoScope.onStart], [onSelected][dev.brahmkshatriya.echo.dsl.EchoScope.onSelected], and [onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop].

---

## 3. Feeds, Tabs, Pagination & Dynamic Child Feeds

Every scrollable feed in Echo — [home][dev.brahmkshatriya.echo.dsl.EchoScope.home] ([FeedFeatureScope][dev.brahmkshatriya.echo.dsl.FeedFeatureScope]), [library][dev.brahmkshatriya.echo.dsl.EchoScope.library], [search][dev.brahmkshatriya.echo.dsl.EchoScope.search], [feeds][dev.brahmkshatriya.echo.dsl.EchoScope.feeds] ([DynamicFeedsScope][dev.brahmkshatriya.echo.dsl.DynamicFeedsScope]), and detail feeds on media pages — shares the same [FeedScope][dev.brahmkshatriya.echo.dsl.FeedScope] DSL:

- **[tabs][dev.brahmkshatriya.echo.dsl.FeedScope.tabs]** *(optional)*: register static `"id" to "Title"` pairs, [Tab][dev.brahmkshatriya.echo.models.Tab] objects with custom [Tab.extras][dev.brahmkshatriya.echo.models.Tab.extras], or a `suspend` tab loader.
- **[page][dev.brahmkshatriya.echo.dsl.FeedScope.page]** *(required)*: receives `(tab: Tab?, cursor: String?)` (`cursor == null` on page 1) and returns a [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] ([items][dev.brahmkshatriya.echo.models.FeedPage.items], [nextCursor][dev.brahmkshatriya.echo.models.FeedPage.nextCursor], [buttons][dev.brahmkshatriya.echo.models.FeedPage.buttons]) via [toFeedPage][dev.brahmkshatriya.echo.models.toFeedPage] or [toMediaFeedPage][dev.brahmkshatriya.echo.models.toMediaFeedPage]. Return `nextCursor = null` on the last page.

### [FeedItem][dev.brahmkshatriya.echo.models.FeedItem] Building Blocks
- [FeedItem.Section][dev.brahmkshatriya.echo.models.FeedItem.Section] (helpers: [toSection][dev.brahmkshatriya.echo.models.toSection], [section][dev.brahmkshatriya.echo.models.section] / [SectionBuilder][dev.brahmkshatriya.echo.models.SectionBuilder]): unified shelf of [FeedCard][dev.brahmkshatriya.echo.models.FeedCard]s ([FeedItem.Media][dev.brahmkshatriya.echo.models.FeedItem.Media] and/or [FeedItem.Category][dev.brahmkshatriya.echo.models.FeedItem.Category]) with [SectionLayout][dev.brahmkshatriya.echo.models.SectionLayout] (`Horizontal(rows = 1..4)`, `Grid`, `Vertical`), [MediaCardStyle][dev.brahmkshatriya.echo.models.MediaCardStyle] (`Auto`, `Row`, `Square`, `Tile`, `Portrait`, `Wide`, `Rich`), [CategoryStyle][dev.brahmkshatriya.echo.models.CategoryStyle] (`Auto`, `Chip`, `Tile`, `Card`, `Poster`), optional `numbered` ranking, and optional [more][dev.brahmkshatriya.echo.models.FeedItem.Section.more] ([FeedRef][dev.brahmkshatriya.echo.models.FeedRef]). Inspect items in tests via [mediaItems][dev.brahmkshatriya.echo.models.mediaItems], [mediaCards][dev.brahmkshatriya.echo.models.mediaCards], and [categories][dev.brahmkshatriya.echo.models.categories].
- [FeedItem.Category][dev.brahmkshatriya.echo.models.FeedItem.Category]: mood/genre tile styled with [CardColor][dev.brahmkshatriya.echo.models.CardColor] (`None`, `Auto`, `Custom`), [CategoryStyle][dev.brahmkshatriya.echo.models.CategoryStyle] (`Auto` by default), and [CategoryImage][dev.brahmkshatriya.echo.models.CategoryImage] (`Start`, `Angled`, `Cover`) that opens [FeedItem.Category.feed][dev.brahmkshatriya.echo.models.FeedItem.Category.feed].
- [FeedItem.Media][dev.brahmkshatriya.echo.models.FeedItem.Media] (helper: [toFeedItem][dev.brahmkshatriya.echo.models.toFeedItem]): standalone or in-section [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] card with optional `style`, `kicker`, `rank`, `tint` ([CardColor][dev.brahmkshatriya.echo.models.CardColor]), and inline `tracks` / lazy `loadTracks = true` for carded [MediaList][dev.brahmkshatriya.echo.models.MediaList] (`Album`, `Playlist`, `Radio`) views rendered as cover-tinted `Rich` cards with horizontally paged 4-row track columns (extract tracks in tests via [extractTracks][dev.brahmkshatriya.echo.models.extractTracks]).
- [FeedItem.Header][dev.brahmkshatriya.echo.models.FeedItem.Header]: section banner/heading.
- [FeedItem.Custom][dev.brahmkshatriya.echo.models.FeedItem.Custom]: interactive declarative Material 3 UI block built via [renderCustomFeedItem][dev.brahmkshatriya.echo.dsl.EchoServices.renderCustomFeedItem].

Leaving `style = MediaCardStyle.Auto` and `categoryStyle = CategoryStyle.Auto` lets Echo pick card presentation deterministically from media types (`Track.Type`, `Album.Type`), metadata (`description`, `kicker`, `numbered`), inline tracks (`tracks`/`loadTracks`), and `SectionLayout` consistently across phone and desktop widths:
- Carded `MediaList`s (`tracks.isNotEmpty() || loadTracks`) resolve to `Rich`; `Track.Type.HorizontalVideo` / `Episode` resolve to `Wide` (and `VideoSong` resolves to `Wide` on 1-row `Horizontal` / `Grid`, `Row` on multi-row `Horizontal` / `Vertical`); `Track.Type.Video` / `Movie`, `numbered = true` pure-`Artist` shelves, and `kicker` shelves in 1-row `Horizontal` / `Grid` resolve to `Portrait`; `Track.Type.Podcast` and `Album.Type.Audiobook` / `Book` resolve to `Rich` on `Vertical` / `Grid` and on 1-row `Horizontal` when descriptions are present; standalone pure non-track runs resolve to `Square` while tracks and mixed runs stay `Row`.
- `CategoryStyle.Auto` resolves `CategoryImage.Cover` -> `Poster` (`16:10`), `Angled` -> `Card`, `Start` -> `Tile`, and imageless 1-row `Horizontal` entries without subtitle or tint -> `Chip` (otherwise `Tile`).

### Interactive Feed Controls ([FeedButtons][dev.brahmkshatriya.echo.models.FeedButtons])
Attach [FeedButtons][dev.brahmkshatriya.echo.models.FeedButtons] to any [FeedPage][dev.brahmkshatriya.echo.models.FeedPage] to expose local or server-backed [FeedSearch][dev.brahmkshatriya.echo.models.FeedSearch] (`Disabled`, `Local`, `Custom`), [FeedSort][dev.brahmkshatriya.echo.models.FeedSort] ([FeedSortOption][dev.brahmkshatriya.echo.models.FeedSortOption]), and [FeedFilter][dev.brahmkshatriya.echo.models.FeedFilter] ([FeedFilterGroup][dev.brahmkshatriya.echo.models.FeedFilterGroup]: `Single`, `Multi`, `Toggle`, with [FeedFilterOption][dev.brahmkshatriya.echo.models.FeedFilterOption]). Server-backed selections arrive in [FeedRef.query][dev.brahmkshatriya.echo.models.FeedRef.query] ([FeedQuery][dev.brahmkshatriya.echo.models.FeedQuery]).

```kotlin
import dev.brahmkshatriya.echo.models.CardColor
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.FeedSortOption
import dev.brahmkshatriya.echo.models.section
import dev.brahmkshatriya.echo.models.toFeedPage
import dev.brahmkshatriya.echo.models.toMediaFeedPage
import dev.brahmkshatriya.echo.models.toSection

home {
    feed {
        tabs("discover" to "Discover", "charts" to "Charts")
        page { tab, cursor ->
            val pageNum = cursor?.toIntOrNull() ?: 1
            val tabId = tab?.id ?: "discover"
            val tracks = fetchFeedTracks(tabId, pageNum)

            val shelves = buildList<FeedItem> {
                add(
                    tracks.toSection(
                        id = "$tabId-$pageNum",
                        title = if (tabId == "charts") "Top Charts" else "Fresh Picks",
                        more = FeedRef(id = "more:$tabId", title = "All $tabId"),
                    ),
                )
                if (pageNum == 1) {
                    add(
                        section("moods", "Browse Moods") {
                            category(
                                id = "synthwave",
                                title = "Synthwave",
                                backgroundColor = CardColor.Custom("#6C5CE7"),
                                feed = FeedRef(id = "genre:synthwave", title = "Synthwave"),
                            )
                        },
                    )
                }
            }
            shelves.toFeedPage(nextCursor = if (tracks.size == 20) "${pageNum + 1}" else null)
        }
    }
}

// Handles every FeedRef opened from `more`, `Category.feed`, or FeedButtons queries
feeds {
    feed { ref ->
        page { _, cursor ->
            val sort = ref.query?.sort ?: "popular"
            val searchText = ref.query?.search
            val result = fetchDynamicFeed(ref.id, sort, searchText, cursor)
            result.items.toMediaFeedPage(
                nextCursor = result.nextCursor,
                buttons = FeedButtons(
                    sort = FeedSort.Custom(
                        options = listOf(
                            FeedSortOption("popular", "Popular"),
                            FeedSortOption("newest", "Newest"),
                        ),
                        default = "popular",
                    ),
                ),
            )
        }
    }
}
```

---

## 4. Search & Autocomplete Suggestions

Configure catalog search via [EchoScope.search][dev.brahmkshatriya.echo.dsl.EchoScope.search] ([SearchFeatureScope][dev.brahmkshatriya.echo.dsl.SearchFeatureScope]). Wire [SearchFeatureScope.suggestions][dev.brahmkshatriya.echo.dsl.SearchFeatureScope.suggestions] ([SearchSuggestionsScope][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope]) with [load][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.load] and optional [delete][dev.brahmkshatriya.echo.dsl.SearchSuggestionsScope.delete] to serve [QuickSearchItem.Query][dev.brahmkshatriya.echo.models.QuickSearchItem.Query] (including recent history when `query` is blank) and [QuickSearchItem.Media][dev.brahmkshatriya.echo.models.QuickSearchItem.Media] shortcuts, and wire [SearchFeatureScope.feed][dev.brahmkshatriya.echo.dsl.SearchFeatureScope.feed] for tabbed results.

```kotlin
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.toMediaFeedPage

search {
    suggestions {
        load { query ->
            if (query.isBlank()) {
                return@load loadRecentQueries().map { QuickSearchItem.Query(it, isHistory = true) }
            }
            fetchSuggestions(query)
        }
        delete { item ->
            if (item is QuickSearchItem.Query && item.isHistory) {
                removeRecentQuery(item.query)
            }
        }
    }

    feed { query ->
        tabs("all" to "All", "tracks" to "Tracks", "albums" to "Albums", "artists" to "Artists")
        page { tab, cursor ->
            val result = fetchSearch(query = query, type = tab?.id ?: "all", cursor = cursor)
            result.items.toMediaFeedPage(nextCursor = result.nextCursor)
        }
    }
}
```

---

## 5. Media Catalog & Two-Phase Playback (`tracks`, `albums`, `artists`, `playlists`, `radio`)

Construct [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] and [MediaList][dev.brahmkshatriya.echo.models.MediaList] models with the `@EchoModelDsl` builders [track][dev.brahmkshatriya.echo.models.track] ([TrackBuilder][dev.brahmkshatriya.echo.models.TrackBuilder]), [album][dev.brahmkshatriya.echo.models.album] ([AlbumBuilder][dev.brahmkshatriya.echo.models.AlbumBuilder]), [artist][dev.brahmkshatriya.echo.models.artist] ([ArtistBuilder][dev.brahmkshatriya.echo.models.ArtistBuilder]), [playlist][dev.brahmkshatriya.echo.models.playlist] ([PlaylistBuilder][dev.brahmkshatriya.echo.models.PlaylistBuilder]), and [radio][dev.brahmkshatriya.echo.models.radio] ([RadioBuilder][dev.brahmkshatriya.echo.models.RadioBuilder]).

### Why Playback Is Two-Phase (`load` -> `stream`)
Feed items are intentionally lightweight and signed stream URLs often expire. Inside [EchoScope.tracks][dev.brahmkshatriya.echo.dsl.EchoScope.tracks] ([TrackFeatureScope][dev.brahmkshatriya.echo.dsl.TrackFeatureScope]):

1. **[load][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.load]** receives a partial [Track][dev.brahmkshatriya.echo.models.Track], refreshes full metadata ([Track.Type][dev.brahmkshatriya.echo.models.Track.Type], [Track.isrc][dev.brahmkshatriya.echo.models.Track.isrc], [Track.playability][dev.brahmkshatriya.echo.models.Track.playability], [PartialDate][dev.brahmkshatriya.echo.models.PartialDate], [AiGenerated][dev.brahmkshatriya.echo.models.AiGenerated]), and populates [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] using [TrackBuilder.streamable][dev.brahmkshatriya.echo.models.TrackBuilder.streamable]. Higher [Streamable.quality][dev.brahmkshatriya.echo.models.Streamable.quality] values sort first; pass tokens or format hints in [Streamable.extras][dev.brahmkshatriya.echo.models.Streamable.extras], and choose [Streamable.Kind][dev.brahmkshatriya.echo.models.Streamable.Kind] (`Audio`, `Video`, `BackgroundVideo`, `Subtitle`).
2. **[stream][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.stream]** runs right when playback starts, resolving the selected `(Track, Streamable)` into a [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia]:
   - [StreamMedia.Http][dev.brahmkshatriya.echo.models.StreamMedia.Http] (helper: [toStreamMedia][dev.brahmkshatriya.echo.models.toStreamMedia]) with [StreamMedia.Http.Format][dev.brahmkshatriya.echo.models.StreamMedia.Http.Format], [HttpMethod][dev.brahmkshatriya.echo.models.HttpMethod], custom `headers`, `proxyUrl`, [ReplayGain][dev.brahmkshatriya.echo.models.ReplayGain], and optional Android [DrmConfig][dev.brahmkshatriya.echo.models.DrmConfig].
   - [StreamMedia.LocalFile][dev.brahmkshatriya.echo.models.StreamMedia.LocalFile], [StreamMedia.Raw][dev.brahmkshatriya.echo.models.StreamMedia.Raw], [StreamMedia.Merged][dev.brahmkshatriya.echo.models.StreamMedia.Merged] (separate audio+video), [StreamMedia.Subtitle][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle] ([SubtitleFormat][dev.brahmkshatriya.echo.models.StreamMedia.Subtitle.SubtitleFormat]), and [StreamMedia.BackgroundVideo][dev.brahmkshatriya.echo.models.StreamMedia.BackgroundVideo] (with `showAbstractShapes` and `showKineticLyrics` overlay defaults).
3. Optional **[chapters][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.chapters]** returns [Chapter][dev.brahmkshatriya.echo.models.Chapter] markers with [SkipBehavior][dev.brahmkshatriya.echo.models.SkipBehavior], and **[feed][dev.brahmkshatriya.echo.dsl.TrackFeatureScope.feed]** adds related tracks beneath the track page.

```kotlin
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.SkipBehavior
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.album
import dev.brahmkshatriya.echo.models.artist
import dev.brahmkshatriya.echo.models.playlist
import dev.brahmkshatriya.echo.models.radio
import dev.brahmkshatriya.echo.models.toMediaFeedPage
import dev.brahmkshatriya.echo.models.toStreamMedia
import dev.brahmkshatriya.echo.models.track

tracks {
    load { partial ->
        val dto = fetchTrackDetails(partial.id)
        track(dto.id, dto.title) {
            artist(dto.artistId, dto.artistName)
            coverUrl(dto.coverUrl)
            durationMs = dto.durationMs
            releaseDate = PartialDate(dto.year)
            actions(ItemAction.Like, ItemAction.Share, ItemAction.Radio)
            streamable(id = "flac", quality = 1000, label = "FLAC", mimeType = "audio/flac", bitrate = 900)
            streamable(id = "aac_256", quality = 256, label = "AAC 256k", mimeType = "audio/mp4", bitrate = 256)
        }
    }

    stream { track, streamable ->
        val signed = fetchSignedStream(track.id, streamable.id)
        signed.url.toStreamMedia(
            headers = mapOf("Authorization" to "Bearer ${signed.token}"),
            format = StreamMedia.Http.Format.Auto,
            mimeType = streamable.mimeType,
            replayGain = ReplayGain(trackGainDb = signed.gainDb),
            // proxyUrl = "http://127.0.0.1:8080",
        )
    }

    chapters { _ ->
        listOf(
            Chapter("Intro", startMs = 0L, endMs = 12_000L, skipBehavior = SkipBehavior.Skip),
            Chapter("Main Track", startMs = 12_000L),
        )
    }

    feed { track ->
        page { _, _ -> fetchRelatedTracks(track.id).toMediaFeedPage() }
    }
}

albums {
    load { partial ->
        val dto = fetchAlbumDetails(partial.id)
        album(dto.id, dto.title) {
            artist(dto.artistId, dto.artistName)
            coverUrl(dto.coverUrl)
            releaseDate = PartialDate(dto.year, dto.month)
            trackCount = dto.trackCount
            actions(ItemAction.Save, ItemAction.Share)
        }
    }
    tracks { album, cursor -> fetchAlbumTracks(album.id, cursor) }
}

artists {
    load { partial ->
        val dto = fetchArtistDetails(partial.id)
        artist(dto.id, dto.name) {
            bio = dto.bio
            coverUrl(dto.avatarUrl)
            actions(ItemAction.Follow, ItemAction.Share)
        }
    }
    feed { artist ->
        tabs("popular" to "Top Tracks", "albums" to "Discography")
        page { tab, cursor -> fetchArtistFeed(artist.id, tab?.id ?: "popular", cursor) }
    }
}

playlists {
    load { partial ->
        val dto = fetchPlaylistDetails(partial.id)
        playlist(dto.id, dto.title) {
            description = dto.description
            coverUrl(dto.coverUrl)
            isEditable = dto.ownedByCurrentUser
        }
    }
    tracks { playlist, cursor -> fetchPlaylistTracks(playlist.id, cursor) }

    editing {
        editablePlaylists { _ -> fetchUserPlaylists().map { it to true } }
        create { title, description -> createRemotePlaylist(title, description) }
        delete { playlist -> deleteRemotePlaylist(playlist.id) }
        editMetadata { playlist, title, description -> updateRemotePlaylist(playlist.id, title, description) }
        addTracks { playlist, _, index, newTracks -> addRemoteTracks(playlist.id, index, newTracks) }
        removeTracks { playlist, existing, indices -> removeRemoteTracks(playlist.id, existing, indices) }
        moveTrack { playlist, existing, fromIndex, toIndex -> moveRemoteTrack(playlist.id, existing, fromIndex, toIndex) }
    }
}

radio {
    from { item, _ -> radio("radio:${item.id}", "${item.title} Radio") }
    tracks { radio, cursor -> fetchRadioTracks(radio.id, cursor) }
}
```

Explore every handler signature on [AlbumFeatureScope][dev.brahmkshatriya.echo.dsl.AlbumFeatureScope] (`load`, `tracks`, `feed`), [ArtistFeatureScope][dev.brahmkshatriya.echo.dsl.ArtistFeatureScope] (`load`, `feed`), [PlaylistFeatureScope][dev.brahmkshatriya.echo.dsl.PlaylistFeatureScope] (`load`, `tracks`, `feed`, `editing`), [PlaylistEditScope][dev.brahmkshatriya.echo.dsl.PlaylistEditScope] (`editablePlaylists`, `create`, `delete`, `editMetadata`, `addTracks`, `removeTracks`, `moveTrack`, `editCover`, `editPrivacy`, `onChanged`), and [RadioFeatureScope][dev.brahmkshatriya.echo.dsl.RadioFeatureScope] (`from`, `tracks`).

---

## 6. Networking: HTTP, Error Handling, Proxies, WebSockets & Sockets

[EchoServices.http][dev.brahmkshatriya.echo.dsl.EchoServices.http] is a host-managed Ktor `HttpClient` backed by OkHttp (Android/JVM), Curl (Linux), WinHTTP (Windows), Darwin (macOS/iOS), and browser `fetch` (Web).

- **`expectSuccess = false`:** Non-2xx responses never throw automatically. Inspect `response.status.value` and throw typed [EchoError][dev.brahmkshatriya.echo.models.EchoError] exceptions via [asException][dev.brahmkshatriya.echo.models.asException] — [EchoError.Network][dev.brahmkshatriya.echo.models.EchoError.Network], [EchoError.LoginRequired][dev.brahmkshatriya.echo.models.EchoError.LoginRequired], [EchoError.Unauthorized][dev.brahmkshatriya.echo.models.EchoError.Unauthorized], [EchoError.RateLimited][dev.brahmkshatriya.echo.models.EchoError.RateLimited], [EchoError.RegionLocked][dev.brahmkshatriya.echo.models.EchoError.RegionLocked], [EchoError.NotSupported][dev.brahmkshatriya.echo.models.EchoError.NotSupported], or [EchoError.Custom][dev.brahmkshatriya.echo.models.EchoError.Custom] — so Echo displays appropriate retry, cooldown, or sign-in UI.
- **Parallel HTTP & non-blocking WebSockets:** Concurrent `async` HTTP requests and Ktor `WebSockets` sessions run cooperatively and in parallel on the host without blocking the guest VM. Bodies up to 1 MiB transfer inline; larger responses, SSE (`text/event-stream`), and NDJSON stream incrementally, uploads over 1 MiB stream in chunks up to 128 MiB, and host WebSocket clients are decoupled from HTTP request/socket timeouts so long-lived connections stay open.
- **Derived clients, proxies & sockets:** Close any derived `http.config { ... }` or dedicated `HttpClient { engine { proxy = ... } }` inside [EchoScope.onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop]. Extension-configured proxies require no extra permission for the proxy server itself; target hosts are still checked against `permissions { http(...); webSocket(...) }`.

```kotlin
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException
import io.ktor.client.HttpClient
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import kotlinx.serialization.Serializable

@Serializable
private data class ApiTrack(val id: String, val title: String, val artist: String)

suspend fun fetchApiTracks(token: String?): List<ApiTrack> {
    val response = http.get("https://api.music.example/v1/tracks") {
        if (token != null) header("Authorization", "Bearer $token")
    }
    return when (response.status.value) {
        in 200..299 -> ApiJson.decodeFromString(response.bodyAsText())
        401 -> throw EchoError.LoginRequired.asException("Session expired")
        429 -> {
            val retryAfterSec = response.headers["Retry-After"]?.toLongOrNull()
            throw EchoError.RateLimited(retryAfterSec?.times(1000L)).asException()
        }
        else -> throw EchoError.Network(response.status.value, "Failed to fetch tracks").asException()
    }
}

val noRedirectClient = http.config {
    followRedirects = false
    install(HttpTimeout) { requestTimeoutMillis = 15_000L }
}
val wsClient = http.config { install(WebSockets) } // requires permissions { webSocket(...) }
val proxyClient = HttpClient {
    expectSuccess = false
    engine {
        proxy = ProxyBuilder.http(Url("http://127.0.0.1:8080"))
        // or: proxy = ProxyBuilder.socks("127.0.0.1", 1080)
    }
}

onStop {
    noRedirectClient.close()
    wsClient.close()
    proxyClient.close()
}
```

For raw TCP/UDP sockets via Ktor `aSocket`, declare `permissions { tcp("host:port"); udp("host:port") }` (unsupported on browser Web/WasmJS).

---

## 7. Settings, Persistent Storage & SQLite Databases

### Declarative Settings ([SettingsScope][dev.brahmkshatriya.echo.dsl.SettingsScope])
Settings declared on [EchoScope.settings][dev.brahmkshatriya.echo.dsl.EchoScope.settings] render natively across every platform and hydrate synchronously into [SettingProperty.value][dev.brahmkshatriya.echo.dsl.SettingProperty.value] before [onStart][dev.brahmkshatriya.echo.dsl.EchoScope.onStart]:

- **Controls:** [switch][dev.brahmkshatriya.echo.dsl.SettingsScope.switch], [text][dev.brahmkshatriya.echo.dsl.SettingsScope.text], [slider][dev.brahmkshatriya.echo.dsl.SettingsScope.slider], [choice][dev.brahmkshatriya.echo.dsl.SettingsScope.choice] ([ChoiceOption][dev.brahmkshatriya.echo.models.ChoiceOption]), [multiChoice][dev.brahmkshatriya.echo.dsl.SettingsScope.multiChoice], [extensionPicker][dev.brahmkshatriya.echo.dsl.SettingsScope.extensionPicker], and [action][dev.brahmkshatriya.echo.dsl.SettingsScope.action].
- **Structure & state:** [category][dev.brahmkshatriya.echo.dsl.SettingsScope.category], [page][dev.brahmkshatriya.echo.dsl.SettingsScope.page] (dedicated child screen with optional `searchBar`), [custom][dev.brahmkshatriya.echo.dsl.SettingsScope.custom] ([CustomSettingScope][dev.brahmkshatriya.echo.dsl.CustomSettingScope]), [visibleWhen][dev.brahmkshatriya.echo.dsl.SettingsScope.visibleWhen] (and per-item `visibleWhen: SettingCondition?` on every control/category/page/custom/action to dynamically show/hide native rows without waking a hibernated extension), and unrendered persisted [state][dev.brahmkshatriya.echo.dsl.SettingStateScope.state] / [jsonState][dev.brahmkshatriya.echo.dsl.jsonState] ([SettingStateScope][dev.brahmkshatriya.echo.dsl.SettingStateScope]).
- **Change listeners:** [SettingProperty.onChange][dev.brahmkshatriya.echo.dsl.SettingProperty.onChange] and [SettingsScope.onChange][dev.brahmkshatriya.echo.dsl.SettingsScope.onChange] wake hibernated extensions automatically when edits happen.

```kotlin
import dev.brahmkshatriya.echo.dsl.isEqualTo
import dev.brahmkshatriya.echo.dsl.isNotBlank
import dev.brahmkshatriya.echo.dsl.isTrue
import dev.brahmkshatriya.echo.models.ChoiceOption
import dev.brahmkshatriya.echo.models.and

val quality by settings.choice(
    key = "audio_quality",
    title = "Audio Quality",
    options = listOf(
        ChoiceOption("lossless", "FLAC (Lossless)"),
        ChoiceOption("high", "AAC 256 kbps"),
        ChoiceOption("normal", "AAC 128 kbps"),
    ),
    default = "high",
)

val debugMode = settings.page("advanced", "Advanced", searchBar = true) {
    val verbose by switch("verbose_logs", "Verbose Logging")
    val useProxy by switch("use_proxy", "Custom Proxy", default = false)
    visibleWhen(useProxy.isTrue()) {
        val host by text("proxy_host", "Proxy Host")
        val port by slider("proxy_port", "Proxy Port", range = 1..65535, default = 8080)
        action("test_proxy", "Test Proxy", visibleWhen = host.isNotBlank()) {
            messages.show("Testing ${host.value}:${port.value}")
        }
    }
    action("clear_cache", "Clear Cache", summary = "Delete cached API responses") {
        storage.cache.delete("home.json")
        messages.show("Cache cleared")
    }
    verbose
}
```

Use [SettingProperty][dev.brahmkshatriya.echo.dsl.SettingProperty] condition helpers (`isTrue`, `isFalse`, `isEqualTo`, `isNotEqualTo`, `isIn`, `isNotIn`, `isBlank`, `isNotBlank`, `contains`, `isEmpty`, `isNotEmpty`, `isGreaterThan`, `isAtLeast`, `isLessThan`, `isAtMost`) or [SettingCondition][dev.brahmkshatriya.echo.models.SettingCondition] directly, combined with [and][dev.brahmkshatriya.echo.models.and], [or][dev.brahmkshatriya.echo.models.or], and [not][dev.brahmkshatriya.echo.models.not]. Defaults for unset schema controls are resolved automatically, and categories whose children all become hidden collapse cleanly.

### Sandboxed Files & Host SQLite ([EchoStorage][dev.brahmkshatriya.echo.dsl.EchoStorage] & [EchoDatabase][dev.brahmkshatriya.echo.dsl.EchoDatabase])
Because idle `.ewasm` workers hibernate automatically, store durable state and caches in [EchoServices.storage][dev.brahmkshatriya.echo.dsl.EchoServices.storage] (per-extension) or [EchoServices.packageStorage][dev.brahmkshatriya.echo.dsl.EchoServices.packageStorage] (shared package-wide) using [EchoStorageBucket][dev.brahmkshatriya.echo.dsl.EchoStorageBucket]s (`persistent`, `cache`, `temp`; [EchoStorage.StorageArea][dev.brahmkshatriya.echo.dsl.EchoStorage.StorageArea]), JSON helpers [readJson][dev.brahmkshatriya.echo.dsl.readJson] / [writeJson][dev.brahmkshatriya.echo.dsl.writeJson], or native SQLite via [EchoStorage.openDatabase][dev.brahmkshatriya.echo.dsl.EchoStorage.openDatabase]:

```kotlin
import dev.brahmkshatriya.echo.dsl.readJson
import dev.brahmkshatriya.echo.dsl.writeJson
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.dbSchema
import dev.brahmkshatriya.echo.models.getString

storage.cache.writeJson("recent.json", listOf("track-1", "track-2"))
val cached: List<String> = storage.cache.readJson("recent.json") ?: emptyList()

val librarySchema = dbSchema(version = 1) {
    table("tracks") {
        text("id")
        text("title")
        text("artist")
        primaryKey("id")
        index("idx_title", "title")
    }
}

val db = storage.openDatabase("catalog", librarySchema)
db.write {
    put("tracks") {
        text("id", "track-1")
        text("title", "Midnight Signal")
        text("artist", "Nova")
    }
}
val matches = db.query(DbQuery("tracks", filter = DbFilter.Contains("title", "midnight")))
val firstTitle = matches.firstOrNull()?.getString("title")
// Close `db` inside `onStop { db.close() }`
```

See [dbSchema][dev.brahmkshatriya.echo.models.dbSchema], [DbSchema][dev.brahmkshatriya.echo.models.DbSchema], [DbColumnType][dev.brahmkshatriya.echo.models.DbColumnType], [DbQuery][dev.brahmkshatriya.echo.models.DbQuery], [DbFilter][dev.brahmkshatriya.echo.models.DbFilter], [DbMutation][dev.brahmkshatriya.echo.models.DbMutation], [DbPageResult][dev.brahmkshatriya.echo.models.DbPageResult], and [DbValue][dev.brahmkshatriya.echo.models.DbValue].

---

## 8. Authentication, Multi-Account & Encrypted Secrets

Configure sign-in methods inside [EchoScope.auth][dev.brahmkshatriya.echo.dsl.EchoScope.auth] ([AuthFeatureScope][dev.brahmkshatriya.echo.dsl.AuthFeatureScope]). Echo handles multi-account switching natively and stores secrets in OS-encrypted vault storage via [EchoAccounts][dev.brahmkshatriya.echo.dsl.EchoAccounts] — never save passwords, cookies, or OAuth tokens in plain `storage` or `settings`.

- **[formLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.formLogin]** ([FormLoginScope][dev.brahmkshatriya.echo.dsl.FormLoginScope]): native dialog built from [FormField][dev.brahmkshatriya.echo.models.FormField] ([FormField.FieldType][dev.brahmkshatriya.echo.models.FormField.FieldType]) returning [AuthResult][dev.brahmkshatriya.echo.models.AuthResult] ([Account][dev.brahmkshatriya.echo.models.Account] + encrypted [AuthResult.secrets][dev.brahmkshatriya.echo.models.AuthResult.secrets]).
- **[webLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.webLogin]** ([WebLoginScope][dev.brahmkshatriya.echo.dsl.WebLoginScope]): interactive browser WebView configured with [profile][dev.brahmkshatriya.echo.dsl.WebLoginScope.profile] ([WebProfile.Ephemeral][dev.brahmkshatriya.echo.models.WebProfile.Ephemeral] / [WebProfile.Persistent][dev.brahmkshatriya.echo.models.WebProfile.Persistent]), [stopUrlPattern][dev.brahmkshatriya.echo.dsl.WebLoginScope.stopUrlPattern], [captureCookieUrls][dev.brahmkshatriya.echo.dsl.WebLoginScope.captureCookieUrls], [evaluateJsOnStop][dev.brahmkshatriya.echo.dsl.WebLoginScope.evaluateJsOnStop], or [awaitPostMessage][dev.brahmkshatriya.echo.dsl.WebLoginScope.awaitPostMessage] (requires `permissions { webView(...) }`).
- **[customLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.customLogin]** ([CustomLoginScope][dev.brahmkshatriya.echo.dsl.CustomLoginScope] & [CustomLoginStepScope][dev.brahmkshatriya.echo.dsl.CustomLoginStepScope]): declarative Material 3 flows for 2FA/OTP or device codes, finishing via [EchoAccounts.upsert][dev.brahmkshatriya.echo.dsl.EchoAccounts.upsert].
- **[onAccountChanged][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.onAccountChanged]**: notified on sign-in, account switch, or sign-out (`account == null`).

```kotlin
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.asException

auth {
    formLogin("api_key", "Sign in with Server & API Key") {
        field("server", "Server URL", FormField.FieldType.Url, hint = "https://music.example")
        field("token", "API Key", FormField.FieldType.Password)
        onSubmit { values ->
            val server = values.getValue("server").trimEnd('/')
            val token = values.getValue("token")
            val user = verifyToken(server, token)
            AuthResult(
                account = Account(id = user.id, name = user.displayName, subtitle = server),
                secrets = mapOf("server" to server, "token" to token),
            )
        }
    }

    webLogin("browser", "Sign in with Browser", "https://music.example/login") {
        profile = WebProfile.Persistent("music-session")
        stopUrlPattern = "^https://music\\.example/home"
        captureCookieUrls = listOf("https://music.example")
        onComplete { result ->
            val sid = result.cookies.values.flatten()
                .firstOrNull { it.name == "session_id" }?.value
                ?: throw EchoError.LoginRequired.asException("Missing session cookie")
            AuthResult(Account(id = "web-user", name = "Signed-in User"), secrets = mapOf("sid" to sid))
        }
    }

    onAccountChanged { account, secrets ->
        log.info("Active account: ${account?.name ?: "signed out"} (${secrets.keys})")
    }
}

suspend fun requireToken(): String =
    accounts.getSecret("token") ?: run {
        accounts.requestReauth("Please sign in to access your library")
        throw EchoError.LoginRequired.asException()
    }
```

Inspect [EchoAccounts.current][dev.brahmkshatriya.echo.dsl.EchoAccounts.current], [getSecret][dev.brahmkshatriya.echo.dsl.EchoAccounts.getSecret], [putSecret][dev.brahmkshatriya.echo.dsl.EchoAccounts.putSecret], [select][dev.brahmkshatriya.echo.dsl.EchoAccounts.select], [signOut][dev.brahmkshatriya.echo.dsl.EchoAccounts.signOut], and [requestReauth][dev.brahmkshatriya.echo.dsl.EchoAccounts.requestReauth]. For standalone WebView tasks outside login, call [EchoWebView.run][dev.brahmkshatriya.echo.dsl.EchoWebView.run] with a [WebViewTask][dev.brahmkshatriya.echo.models.WebViewTask] returning [WebViewResult][dev.brahmkshatriya.echo.models.WebViewResult].

---

## 9. Actions, Deep Links & Images

### Library, Social & Custom Actions ([ActionsFeatureScope][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope])
Advertise matching [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags (`Like`, `Save`, `Follow`, `Hide`, `Share`, `Radio`) on your [Actionable][dev.brahmkshatriya.echo.models.Actionable] items, then implement [EchoScope.actions][dev.brahmkshatriya.echo.dsl.EchoScope.actions] using [like][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.like], [save][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.save], [hide][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.hide] ([ToggleActionScope][dev.brahmkshatriya.echo.dsl.ToggleActionScope]), [follow][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.follow] ([FollowActionScope][dev.brahmkshatriya.echo.dsl.FollowActionScope]), [share][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.share], and [custom][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.custom] ([ActionTarget][dev.brahmkshatriya.echo.models.ActionTarget], [ActionContext][dev.brahmkshatriya.echo.models.ActionContext]):

```kotlin
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.Track

actions {
    like {
        check { item -> isTrackLiked(item.id) }
        set { item, liked ->
            setTrackLiked(item.id, liked)
            events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
        }
    }
    follow {
        check { item -> isArtistFollowed(item.id) }
        count { item -> fetchFollowerCount(item.id) }
        set { item, following -> setArtistFollowed(item.id, following) }
    }
    share { item -> "https://music.example/item/${item.id}" }
    custom(
        id = "show_isrc",
        label = "Show Track Info",
        targets = setOf(ActionTarget.Track, ActionTarget.Player),
    ) { ctx ->
        val t = ctx.item as? Track ?: return@custom
        messages.show("ISRC: ${t.isrc ?: "Unknown"}")
    }
}
```

### Deep Links ([LinksFeatureScope][dev.brahmkshatriya.echo.dsl.LinksFeatureScope])
Pair `links { https("music.example"); custom("musicdemo") }` in `build.gradle.kts` ([EchoLinkRule][dev.brahmkshatriya.echo.manifest.EchoLinkRule]) with [EchoScope.links][dev.brahmkshatriya.echo.dsl.EchoScope.links] returning [DeepLinkTarget.Media][dev.brahmkshatriya.echo.models.DeepLinkTarget.Media], [DeepLinkTarget.Feed][dev.brahmkshatriya.echo.models.DeepLinkTarget.Feed], or [DeepLinkTarget.Search][dev.brahmkshatriya.echo.models.DeepLinkTarget.Search]:

```kotlin
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.track

links {
    resolve { url ->
        when {
            "/track/" in url -> {
                val id = url.substringAfter("/track/").substringBefore('?')
                DeepLinkTarget.Media(track(id, id))
            }
            "/search?q=" in url -> DeepLinkTarget.Search(url.substringAfter("q="))
            else -> null
        }
    }
}
```

### Lazy Custom Images ([ImagesFeatureScope][dev.brahmkshatriya.echo.dsl.ImagesFeatureScope])
When artwork requires a separate API lookup or embedded file extraction, attach [ImageSource.Custom][dev.brahmkshatriya.echo.models.ImageSource.Custom] on your media model so feeds render instantly and Echo resolves images on demand via [EchoScope.images][dev.brahmkshatriya.echo.dsl.EchoScope.images] into [ImageSource.Url][dev.brahmkshatriya.echo.models.ImageSource.Url] ([toImageSource][dev.brahmkshatriya.echo.models.toImageSource]), [ImageSource.Bytes][dev.brahmkshatriya.echo.models.ImageSource.Bytes], [ImageSource.Uri][dev.brahmkshatriya.echo.models.ImageSource.Uri], [ImageSource.Asset][dev.brahmkshatriya.echo.models.ImageSource.Asset], or [ImageSource.HexColor][dev.brahmkshatriya.echo.models.ImageSource.HexColor]:

```kotlin
import dev.brahmkshatriya.echo.models.toImageSource

images {
    load { id ->
        val url = fetchArtworkUrl(id.removePrefix("art:")) ?: return@load null
        url.toImageSource()
    }
}
```

### Host-Backed Image Resizing & Re-encoding ([EchoImageProcessor][dev.brahmkshatriya.echo.dsl.EchoImageProcessor])
Use [EchoServices.imageProcessor][dev.brahmkshatriya.echo.dsl.EchoServices.imageProcessor] (always available with no extra Gradle permission) to decode, proportionally downscale (never upscale), and re-encode image bytes into [ImageFormat.Jpeg][dev.brahmkshatriya.echo.models.ImageFormat.Jpeg], [ImageFormat.Png][dev.brahmkshatriya.echo.models.ImageFormat.Png], or [ImageFormat.Webp][dev.brahmkshatriya.echo.models.ImageFormat.Webp] using platform codecs on the host (up to 16 MiB input, 16,384 px per side, and 33.5 MP). Return [EncodedImage.toImageSource][dev.brahmkshatriya.echo.models.EncodedImage.toImageSource] directly or upload the resized [EncodedImage.bytes][dev.brahmkshatriya.echo.models.EncodedImage.bytes]:

```kotlin
import dev.brahmkshatriya.echo.models.ImageFormat

val thumb = imageProcessor.reencode(
    bytes = rawCoverBytes,
    format = ImageFormat.Jpeg,
    quality = 80,
    maxWidth = 512,
    maxHeight = 512,
)
val coverSource = thumb.toImageSource()
```

---

## 10. Lyrics, Playback Tracking & Custom Player Backgrounds

### Lyrics ([LyricsFeatureScope][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope])
Wire [forTrack][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.forTrack], [search][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.search], and optional [load][dev.brahmkshatriya.echo.dsl.LyricsFeatureScope.load] inside [EchoScope.lyrics][dev.brahmkshatriya.echo.dsl.EchoScope.lyrics]. Return [Lyrics][dev.brahmkshatriya.echo.models.Lyrics] containing [Lyrics.Simple][dev.brahmkshatriya.echo.models.Lyrics.Simple] (plain text), [Lyrics.Line][dev.brahmkshatriya.echo.models.Lyrics.Line] ([Lyrics.LineLyric][dev.brahmkshatriya.echo.models.Lyrics.LineLyric]), or [Lyrics.Word][dev.brahmkshatriya.echo.models.Lyrics.Word] ([Lyrics.WordsLyric][dev.brahmkshatriya.echo.models.Lyrics.WordsLyric], [Lyrics.TimedToken][dev.brahmkshatriya.echo.models.Lyrics.TimedToken], [Lyrics.Translation][dev.brahmkshatriya.echo.models.Lyrics.Translation], [Lyrics.Position][dev.brahmkshatriya.echo.models.Lyrics.Position]).

```kotlin
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.toFeedPage

lyrics {
    forTrack { track, _ ->
        listOf(Lyrics(id = "lrc:${track.id}", title = track.title)).toFeedPage()
    }
    search { query, _ -> fetchLyricsCandidates(query).toFeedPage() }
    load { candidate ->
        candidate.copy(content = Lyrics.Line(fetchTimedLines(candidate.id)))
    }
}
```

### Playback Tracker & Scrobbler ([TrackerFeatureScope][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope])
Inside [EchoScope.tracker][dev.brahmkshatriya.echo.dsl.EchoScope.tracker], set [scope][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.scope] to [TrackerScope.AllExtensions][dev.brahmkshatriya.echo.models.TrackerScope.AllExtensions] (for scrobblers/RPC across all music sources) or [TrackerScope.OwnExtension][dev.brahmkshatriya.echo.models.TrackerScope.OwnExtension] (default). Observe [TrackPlaybackDetails][dev.brahmkshatriya.echo.models.TrackPlaybackDetails] ([PlaybackContext][dev.brahmkshatriya.echo.models.PlaybackContext]) via [onTrackChanged][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onTrackChanged], [onPlayingChanged][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onPlayingChanged], [onSeek][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onSeek], [onProgress][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.onProgress], and [mark][dev.brahmkshatriya.echo.dsl.TrackerFeatureScope.mark] ([TrackerMarkScope][dev.brahmkshatriya.echo.dsl.TrackerMarkScope]: [thresholdMs][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.thresholdMs] + [handle][dev.brahmkshatriya.echo.dsl.TrackerMarkScope.handle]).

When a track begins from a feed or playlist before `tracks { load { ... } }` finishes, `onTrackChanged` and `onPlayingChanged` emit an initial snapshot with [TrackPlaybackDetails.isLoaded][dev.brahmkshatriya.echo.models.TrackPlaybackDetails.isLoaded] set to `false` (carrying partial metadata) and emit again with `isLoaded == true` once full track metadata (such as ISRC, album, or full duration) has loaded.

```kotlin
import dev.brahmkshatriya.echo.models.TrackerScope

tracker {
    scope = TrackerScope.AllExtensions
    onTrackChanged { details ->
        if (details != null && details.isLoaded) updateNowPlaying(details.track)
    }
    onProgress(intervalMs = 15_000L) { details ->
        log.debug("${details.track.title} @ ${details.positionMs} ms")
    }
    mark {
        thresholdMs { d -> ((d.durationMs ?: 0L) / 2L).coerceIn(30_000L, 240_000L) }
        handle { d -> submitScrobble(d.track, d.positionMs) }
    }
}
```

### Custom Player Backgrounds ([BackgroundFeatureScope][dev.brahmkshatriya.echo.dsl.BackgroundFeatureScope])
Supply looping muted video canvases, images, or SkSL/AGSL runtime shaders in Echo's song player background picker via [EchoScope.background][dev.brahmkshatriya.echo.dsl.EchoScope.background] (`Capability.Background`). Set [scope][dev.brahmkshatriya.echo.dsl.BackgroundFeatureScope.scope] to [BackgroundScope.OwnExtension][dev.brahmkshatriya.echo.models.BackgroundScope.OwnExtension] (default, track-specific) or [BackgroundScope.AllExtensions][dev.brahmkshatriya.echo.models.BackgroundScope.AllExtensions] (available across all music extensions), return [PlayerBackground][dev.brahmkshatriya.echo.models.PlayerBackground] candidates from [forTrack][dev.brahmkshatriya.echo.dsl.BackgroundFeatureScope.forTrack] with [BackgroundMedia.Video][dev.brahmkshatriya.echo.models.BackgroundMedia.Video], [BackgroundMedia.Image][dev.brahmkshatriya.echo.models.BackgroundMedia.Image], or [BackgroundMedia.Shader][dev.brahmkshatriya.echo.models.BackgroundMedia.Shader], and optionally omit `media` to resolve it lazily inside [load][dev.brahmkshatriya.echo.dsl.BackgroundFeatureScope.load]. Control default overlay visibility with `showAbstractShapes` (`false` by default) and `showKineticLyrics` (`true` by default).

For [BackgroundMedia.Shader][dev.brahmkshatriya.echo.models.BackgroundMedia.Shader], declare only the standard uniforms your `half4 main(float2 fragCoord)` shader reads and Echo feeds them automatically each frame: `uResolution` (`float2`), `uTime` (`float`), `uBeat` (`float`), `uEnergy` (`float`), `uTilt` (`float2`), `uIsDark` (`float`), `uColorPrimary` / `uColorSecondary` / `uColorTertiary` / `uColorSurface` (`float3`), `uArtwork` (`shader`), `uArtworkSize` (`float2`), and `uArtworkMix` (`float`).

```kotlin
import dev.brahmkshatriya.echo.models.BackgroundMedia
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.PlayerBackground

background {
    scope = BackgroundScope.AllExtensions
    forTrack { track, _ ->
        listOf(
            PlayerBackground(
                id = "aurora",
                title = "Aurora",
                subtitle = "Shader",
                media = BackgroundMedia.Shader(sksl = auroraSksl),
                showAbstractShapes = false,
                showKineticLyrics = true,
            ),
            PlayerBackground(
                id = "canvas:${track.id}",
                title = "Track Canvas",
                subtitle = "Video",
                media = null, // resolved lazily in `load` when selected
            ),
        )
    }
    load { candidate ->
        val videoUrl = fetchCanvasUrl(candidate.id.removePrefix("canvas:"))
        candidate.copy(media = BackgroundMedia.Video(url = videoUrl))
    }
}
```

---

## 11. Declarative Material 3 UI (`ui`, `settings.custom`, `auth.customLogin`)

Build interactive cards and full-page screens rendered natively on every platform using [EchoScope.ui][dev.brahmkshatriya.echo.dsl.EchoScope.ui] ([EchoUiScope][dev.brahmkshatriya.echo.dsl.EchoUiScope]: [block][dev.brahmkshatriya.echo.dsl.EchoUiScope.block] / [screen][dev.brahmkshatriya.echo.dsl.EchoUiScope.screen]; [CustomUiBlockScope][dev.brahmkshatriya.echo.dsl.CustomUiBlockScope] / [CustomUiScreenScope][dev.brahmkshatriya.echo.dsl.CustomUiScreenScope]). Compose trees on [EchoUiContainerScope][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope] (or standalone [echoUi][dev.brahmkshatriya.echo.dsl.echoUi]) using [column][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.column], [row][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.row], [flowRow][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.flowRow], [card][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.card], [text][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.text], [icon][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.icon], [image][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.image], [progressBar][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.progressBar], [button][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.button], [iconButton][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.iconButton], [listItem][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.listItem], [switchRow][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.switchRow], [chip][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.chip], [textField][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.textField], [divider][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.divider], and [spacer][dev.brahmkshatriya.echo.dsl.EchoUiContainerScope.spacer] — styled with [UiTextStyle][dev.brahmkshatriya.echo.models.UiTextStyle], [UiColorRole][dev.brahmkshatriya.echo.models.UiColorRole], [UiButtonStyle][dev.brahmkshatriya.echo.models.UiButtonStyle], [UiIcon][dev.brahmkshatriya.echo.models.UiIcon], and [UiAlignment][dev.brahmkshatriya.echo.models.UiAlignment].

```kotlin
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.UiButtonStyle
import dev.brahmkshatriya.echo.models.UiIcon
import dev.brahmkshatriya.echo.models.UiTextStyle

ui {
    block("sync_banner") {
        render {
            card(title = "Library Sync", subtitle = "Last synced 5m ago") {
                row {
                    button("Sync Now", actionId = "sync", style = UiButtonStyle.Filled, icon = UiIcon.Refresh)
                    button("Details", actionId = "open_details", style = UiButtonStyle.Tonal)
                }
            }
        }
        onAction { actionId, _, _ ->
            when (actionId) {
                "sync" -> {
                    syncLibrary()
                    EchoUiActionResponse(message = "Library synced", refresh = true)
                }
                "open_details" -> EchoUiActionResponse(navigateTo = EchoUiSurfaceId.screen("sync_details"))
                else -> EchoUiActionResponse(refresh = false)
            }
        }
    }

    screen("sync_details", title = "Sync Details", searchBar = true) {
        render {
            text("Connected servers", style = UiTextStyle.TitleMedium)
            listItem("Primary Server", subtitle = "Healthy", leadingIcon = UiIcon.Check)
        }
    }
}
```

Embed any registered block in a feed via [renderCustomFeedItem][dev.brahmkshatriya.echo.dsl.EchoServices.renderCustomFeedItem], navigate between surfaces using [EchoUiActionResponse][dev.brahmkshatriya.echo.models.EchoUiActionResponse] and [EchoUiSurfaceId][dev.brahmkshatriya.echo.models.EchoUiSurfaceId] (`block`, `screen`, `setting`, `auth`), and trigger live refreshes with [ExtensionEvent.UiInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.UiInvalidated].

---

## 12. Real-Time Push Events & Background Streams

- **Inline push events ([EchoServices.events][dev.brahmkshatriya.echo.dsl.EchoServices.events] / [EchoEventEmitter.emit][dev.brahmkshatriya.echo.dsl.EchoEventEmitter.emit]):** Emit [ExtensionEvent.FeedInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.FeedInvalidated] ([Scope][dev.brahmkshatriya.echo.models.ExtensionEvent.FeedInvalidated.Scope]: `All`, `Home`, `Library`, `MediaItem`, `Dynamic`), [ExtensionEvent.Progress][dev.brahmkshatriya.echo.models.ExtensionEvent.Progress], [ExtensionEvent.LiveMetadata][dev.brahmkshatriya.echo.models.ExtensionEvent.LiveMetadata], or [ExtensionEvent.UiInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.UiInvalidated] inside any handler. Echo automatically invalidates affected playlists and Library after direct `playlists { editing { ... } }` mutations.
- **Persistent background streams ([EchoScope.backgroundEvents][dev.brahmkshatriya.echo.dsl.EchoScope.backgroundEvents]):** Return an [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader] ([next][dev.brahmkshatriya.echo.models.ExtensionEventReader.next], [close][dev.brahmkshatriya.echo.models.ExtensionEventReader.close], [asFlow][dev.brahmkshatriya.echo.models.asFlow]) for unsolicited updates like live radio ICY titles or WebSocket subscriptions. Because `backgroundEvents` disables idle hibernation while running, prefer `events.emit(...)` whenever updates happen during normal handler calls.

```kotlin
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionEventReader

backgroundEvents {
    val subscription = openRemoteEventStream()
    object : ExtensionEventReader {
        override suspend fun next(): ExtensionEvent? = subscription.receiveOrNull()
        override suspend fun close() = subscription.close()
    }
}
```

---

## 13. Advanced Integrations: IPC, Local Files, CLI, Player Engines & Native Drivers

- **Cross-extension IPC ([EchoExtensions][dev.brahmkshatriya.echo.dsl.EchoExtensions] & [RemoteExtension][dev.brahmkshatriya.echo.dsl.RemoteExtension]):** Declare `permissions { extensions("target_id") }` (or `extensions()` for any loaded extension) to discover via [list][dev.brahmkshatriya.echo.dsl.EchoExtensions.list] / [listWith][dev.brahmkshatriya.echo.dsl.EchoExtensions.listWith] ([RemoteExtensionInfo][dev.brahmkshatriya.echo.models.RemoteExtensionInfo]) and call read-only methods on [get][dev.brahmkshatriya.echo.dsl.EchoExtensions.get] — including feeds (`home*`, `library*`, `search*`, `loadFeed*`), media details/tracks/chapters/feeds, radio (`radioFrom`, `loadRadioTracks`), lyrics, player backgrounds (`backgroundsForTrack`, `loadBackground`), share URLs ([shareUrl][dev.brahmkshatriya.echo.dsl.RemoteExtension.shareUrl]), deep links ([resolveLink][dev.brahmkshatriya.echo.dsl.RemoteExtension.resolveLink]), custom images ([loadImage][dev.brahmkshatriya.echo.dsl.RemoteExtension.loadImage]), and user-state checks (`isLiked`, `isSaved`, `isFollowing`, `followCount`, `isHidden`). Calls are limited to 3 hops, cycle-protected by [EchoCrossExtensionGuard][dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard], and restricted by a host-enforced read-only allowlist:
  ```kotlin
  val provider = extensions.listWith(Capability.LyricsForTrack).firstOrNull()
  val lyrics = provider?.let { extensions.get(it.id) }?.lyricsForTrack(currentTrack)
  ```
- **Local files & folders ([EchoFiles][dev.brahmkshatriya.echo.dsl.EchoFiles]):** Declare `permissions { files() }`, inspect [capabilities][dev.brahmkshatriya.echo.dsl.EchoFiles.capabilities] ([EchoFilesCapabilities][dev.brahmkshatriya.echo.models.EchoFilesCapabilities]), pick or discover [EchoFileRoot][dev.brahmkshatriya.echo.models.EchoFileRoot]s via [pickFolder][dev.brahmkshatriya.echo.dsl.EchoFiles.pickFolder] / [suggestedMusicFolders][dev.brahmkshatriya.echo.dsl.EchoFiles.suggestedMusicFolders], scan incrementally with [startScan][dev.brahmkshatriya.echo.dsl.EchoFiles.startScan] / [pollScanChunk][dev.brahmkshatriya.echo.dsl.EchoFiles.pollScanChunk] ([EchoFileScanChunk][dev.brahmkshatriya.echo.models.EchoFileScanChunk]) / [finishScan][dev.brahmkshatriya.echo.dsl.EchoFiles.finishScan], slice audio tags with [readHeaderAndTail][dev.brahmkshatriya.echo.dsl.EchoFiles.readHeaderAndTail] ([EchoFileSliceResult][dev.brahmkshatriya.echo.models.EchoFileSliceResult]) / [readRange][dev.brahmkshatriya.echo.dsl.EchoFiles.readRange], cache covers with [extractToCache][dev.brahmkshatriya.echo.dsl.EchoFiles.extractToCache], and watch roots via [setWatchedRoots][dev.brahmkshatriya.echo.dsl.EchoFiles.setWatchedRoots] / [pollWatchChanges][dev.brahmkshatriya.echo.dsl.EchoFiles.pollWatchChanges].
- **Interactive CLI commands ([EchoScope.cli][dev.brahmkshatriya.echo.dsl.EchoScope.cli] / [CliFeatureScope][dev.brahmkshatriya.echo.dsl.CliFeatureScope]):** Register subcommands runnable via `echoapp --cli ext <id> <command>` with [CliCommandBuilderScope][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope] ([arg][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope.arg], [option][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope.option], [flag][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope.flag], [alias][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope.alias], [run][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope.run], [handle][dev.brahmkshatriya.echo.dsl.CliCommandBuilderScope.handle]), reading [CliArgs][dev.brahmkshatriya.echo.dsl.CliArgs] and interacting via [CliExecutionScope][dev.brahmkshatriya.echo.dsl.CliExecutionScope] / [EchoCliSession][dev.brahmkshatriya.echo.dsl.EchoCliSession] ([println][dev.brahmkshatriya.echo.dsl.EchoCliSession.println], [prompt][dev.brahmkshatriya.echo.dsl.EchoCliSession.prompt], [confirm][dev.brahmkshatriya.echo.dsl.EchoCliSession.confirm], [choose][dev.brahmkshatriya.echo.dsl.EchoCliSession.choose] with [CliChoiceOption][dev.brahmkshatriya.echo.models.CliChoiceOption]) returning [CliCommandResult][dev.brahmkshatriya.echo.models.CliCommandResult].
- **Custom playback engines ([EchoScope.player][dev.brahmkshatriya.echo.dsl.EchoScope.player] / [EchoPlayerEngineScope][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope]):** Implement [createDeck][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.createDeck] ([EchoPlayerDeckConfig][dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig] -> [EchoPlayerDeckCreated][dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated]), [load][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.load] ([EchoPlayerSource][dev.brahmkshatriya.echo.models.EchoPlayerSource]), [play][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.play], [pause][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.pause], [stop][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.stop], [seekTo][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.seekTo], [setVolume][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.setVolume], [setMuted][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.setMuted], [setSpeed][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.setSpeed], [pollState][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.pollState] ([EchoPlayerDeckPollResult][dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult]), and [closeDeck][dev.brahmkshatriya.echo.dsl.EchoPlayerEngineScope.closeDeck] advertising [EchoPlayerCapabilities][dev.brahmkshatriya.echo.models.EchoPlayerCapabilities]. Returning a non-null [EchoPlayerDeckCreated.nativeDriverDeckId][dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated.nativeDriverDeckId] binds hot playback and video surfaces directly to a bundled native driver.
- **Bundled native drivers ([EchoNativeDriver][dev.brahmkshatriya.echo.dsl.EchoNativeDriver]):** Bundle platform-specific binaries in Gradle via `echoExtensionRepo { drivers { desktopProcess(...); androidDex(...); webJs(...) } }` ([EchoDriverArtifact][dev.brahmkshatriya.echo.manifest.EchoDriverArtifact]) with `permissions { nativeDriver() }`. Always check [driver.isAvailable][dev.brahmkshatriya.echo.dsl.EchoNativeDriver.isAvailable] (third-party native drivers are not supported on iOS) and invoke typed CBOR RPCs via [call][dev.brahmkshatriya.echo.dsl.EchoNativeDriver.call], [callCbor][dev.brahmkshatriya.echo.dsl.callCbor], or [callCborUnit][dev.brahmkshatriya.echo.dsl.callCborUnit]. On Android, `EchoAndroidDriver` optionally supports `attachVideoTextureView(...)` (falling back to `attachVideoSurface(...)`), and the host caches `DexClassLoader` instances across hibernation cycles so bundled `.so` libraries reload cleanly.

---

## 14. Parallel Workers, Hibernation & Runtime Limits

Keep these NanoWasm runtime rules in mind for production extensions:

- **Parallel workers ([EchoScope.workers][dev.brahmkshatriya.echo.dsl.EchoScope.workers]):** Defaults to `1` (host I/O suspends in parallel while CPU work shares one VM). Set `workers = 2..4` to run independent read, feed, search, metadata, stream, and image calls across isolated VMs in true parallel — `resolveStream` prefers secondary workers so primary worker `0` stays responsive for stateful calls during sustained `StreamMedia.Raw` playback, and setting writes broadcast asynchronously to sibling workers. Persist shared state in [storage][dev.brahmkshatriya.echo.dsl.EchoServices.storage], [accounts][dev.brahmkshatriya.echo.dsl.EchoServices.accounts], or [settings][dev.brahmkshatriya.echo.dsl.EchoScope.settings] rather than mutable singletons.
- **Idle hibernation:** Idle workers hibernate automatically (45 s foreground, 8 s player-only, 5 s background) unless pinned by active playback, WebView, progress, or [backgroundEvents][dev.brahmkshatriya.echo.dsl.EchoScope.backgroundEvents]. [onStart][dev.brahmkshatriya.echo.dsl.EchoScope.onStart] runs on every wake, [onSelected][dev.brahmkshatriya.echo.dsl.EchoScope.onSelected] replays while selected, and [SettingsScope.onChange][dev.brahmkshatriya.echo.dsl.SettingsScope.onChange] wakes hibernated extensions automatically.
- **Resource ceilings:** 128 MiB linear memory and 128 MiB WasmGC heap per VM on native targets (~64 MiB live object headroom; 64 MiB linear memory on Web); 45 s per-invocation CPU timeout (paused during host HTTP, streaming chunks, WebSockets, TCP/UDP, WebView, native driver, `EchoFiles`, `EchoImageProcessor`, and interactive UI waits); 3.5 s [onStop][dev.brahmkshatriya.echo.dsl.EchoScope.onStop] shutdown budget; 16 MiB CBOR frame cap for non-streaming RPC payloads; 56 concurrent guest async host-call slots. Raw byte streams (`StreamMedia.Raw`) are served through a host loopback proxy with a bounded 2 MiB per-route cache, HTTP/1.1 keep-alive, and short-TTL parked sequential reader reuse.
- **Versioned runtimes ([EchoManifest.runtimeId][dev.brahmkshatriya.echo.manifest.EchoManifest.runtimeId]):** Every `.ewasm` stamps its `runtimeId` in `manifest.json` so older extensions remain compatible across Echo app updates.

---

## 15. Testing, Verification & Packaging

`dev.brahmkshatriya.echo:test` is added to `commonTest` automatically and executes your real [EchoExtensionRuntime][dev.brahmkshatriya.echo.dsl.EchoExtensionRuntime] with permission enforcement, seeded settings/accounts/storage, custom `imageProcessor(...)` / `files(...)` / `driver(...)` stubs, sibling extensions, and offline HTTP stubbing:

```kotlin
package com.example.myprovider

import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.track
import dev.brahmkshatriya.echo.testing.jsonResponse
import dev.brahmkshatriya.echo.testing.test
import dev.brahmkshatriya.echo.testing.textResponse
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MusicDemoTest {
    @Test
    fun homeAndPlaybackWorkOffline() = runTest {
        musicDemo.test(
            start = true,
            configure = {
                id = "music_demo"
                setting("audio_quality", "high")
                permissions { http("api.music.example", "*.cdn.music.example") }
                http { req ->
                    when {
                        req.url.endsWith("/v1/tracks") ->
                            jsonResponse("""[{"id":"t1","title":"Midnight Signal","artist":"Nova"}]""")
                        else -> textResponse("Not Found", statusCode = 404)
                    }
                }
            },
        ) {
            assertTrue(Capability.HomeFeed in extension.capabilities)
            val page = extension.homePage()
            assertTrue(page.items.isNotEmpty())
            assertEquals(1, httpRequests.size)

            val loaded = extension.loadTrack(track("t1", "Midnight Signal"))
            val media = extension.resolveStream(loaded, loaded.streamables.first())
            assertIs<StreamMedia.Http>(media)
        }
    }
}
```

### Build & Verification Workflow

```bash
# 1. Run unit tests in Wasm/WASI (Wasmtime)
./gradlew wasmWasiWasmtimeTest

# 2. Validate @Extension IDs, assets, manifest.json, and offline Wasm instantiation
./gradlew echoCheck

# 3. Run headless Echo host smoke checks (add -PechoTestLive=true for live HTTP)
./gradlew echoTest

# 4. Package build/echo/<id>-<version>.ewasm (or echoPackagePortable without desktop drivers)
./gradlew echoPackage

# 5. Generate an offline version-matched DSL cheat sheet at build/echo/echo-dsl-reference.md
./gradlew echoDocs
```

Open, share, or drag-and-drop `build/echo/<id>-<version>.ewasm` into Echo on Android, Desktop, iOS, or Web to install and test it live.

# Package dev.brahmkshatriya.echo

Entry-point [Extension][dev.brahmkshatriya.echo.Extension] annotation and DSL scope markers ([EchoDsl][dev.brahmkshatriya.echo.EchoDsl], [EchoModelDsl][dev.brahmkshatriya.echo.EchoModelDsl]).

# Package dev.brahmkshatriya.echo.dsl

Declarative extension authoring DSL ([extension][dev.brahmkshatriya.echo.dsl.extension], [EchoScope][dev.brahmkshatriya.echo.dsl.EchoScope], [EchoServices][dev.brahmkshatriya.echo.dsl.EchoServices]), capability scopes (including [BackgroundFeatureScope][dev.brahmkshatriya.echo.dsl.BackgroundFeatureScope]), settings, storage/SQLite, accounts, WebView, cross-extension IPC, local files, [EchoImageProcessor][dev.brahmkshatriya.echo.dsl.EchoImageProcessor], declarative UI, CLI commands, player engines, and native drivers.

# Package dev.brahmkshatriya.echo.models

Serializable media, feed, streaming, lyrics, tracker, player background, image encoding, auth, database, push-event, declarative UI, CLI, player engine, and [EchoError][dev.brahmkshatriya.echo.models.EchoError] models and builders.

# Package dev.brahmkshatriya.echo.manifest

`.ewasm` package manifest ([EchoManifest][dev.brahmkshatriya.echo.manifest.EchoManifest]), sandbox [EchoExtensionPermissions][dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions], deep-link rules, and bundled native driver descriptors.

# Package dev.brahmkshatriya.echo.protocol

Host/guest CBOR wire protocol, [EchoBridgeDispatcher][dev.brahmkshatriya.echo.protocol.EchoBridgeDispatcher], and streaming RPC envelopes.

# Package dev.brahmkshatriya.echo.sandbox

Host/guest permission validation ([EchoSandboxPermissions][dev.brahmkshatriya.echo.sandbox.EchoSandboxPermissions]), HTTP forwarding helpers, sandbox storage path normalization, and [EchoCrossExtensionGuard][dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard].

# Package dev.brahmkshatriya.echo.wasm

Kotlin/Wasm-WASI NanoWasm extension bridge and cooperative parallel streaming HTTP / WebSocket client engine.
