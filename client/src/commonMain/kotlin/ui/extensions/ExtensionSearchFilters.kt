package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.echo.app.extensions.AvailableExtension
import dev.brahmkshatriya.echo.app.extensions.ExtensionInstallSource
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.hasContentCapabilities
import dev.brahmkshatriya.echo.app.extensions.hasLyricsCapabilities
import dev.brahmkshatriya.echo.app.extensions.hasPlayerCapabilities
import dev.brahmkshatriya.echo.app.extensions.hasTrackerCapabilities
import dev.brahmkshatriya.echo.host.EchoAvailableUpdate
import dev.brahmkshatriya.echo.manifest.EchoAdultContent
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Capability

enum class ExtensionFilterCategory(
    val title: String,
    val syntaxPrefix: String,
    val description: String,
) {
    UpdateStatus(
        title = "Update status",
        syntaxPrefix = "is:",
        description = "Filter by whether a newer release is available",
    ),
    InstallSource(
        title = "Install source",
        syntaxPrefix = "is:",
        description = "Where the extension package was loaded from",
    ),
    RuntimeAndType(
        title = "Runtime & type",
        syntaxPrefix = "is:",
        description = "Execution tier and primary extension role",
    ),
    Status(
        title = "Status",
        syntaxPrefix = "is:",
        description = "Current load and activation state",
    ),
    ContentRating(
        title = "18+ content",
        syntaxPrefix = "nsfw:",
        description = "Filter by whether an extension can contain 18+ content",
    ),
    Capabilities(
        title = "Capabilities",
        syntaxPrefix = "has:",
        description = "Features and handlers registered by the extension",
    ),
}

enum class ExtensionSortOption(
    val label: String,
    val description: String,
    val queryKey: String,
    val defaultAscending: Boolean = true,
) {
    CustomOrder(
        label = "Priority",
        description = "Your arranged extension priority order",
        queryKey = "priority",
        defaultAscending = true,
    ),
    Name(
        label = "Name",
        description = "Alphabetical by extension name",
        queryKey = "name",
        defaultAscending = true,
    ),
    Updates(
        label = "Updates",
        description = "Extensions with pending updates first",
        queryKey = "updates",
        defaultAscending = true,
    ),
    Source(
        label = "Source",
        description = "Grouped by Built-in, System, and File",
        queryKey = "source",
        defaultAscending = true,
    ),
    Runtime(
        label = "Runtime",
        description = "Grouped by Wasm and Native",
        queryKey = "runtime",
        defaultAscending = true,
    ),
    Status(
        label = "Status",
        description = "Loaded extensions first",
        queryKey = "status",
        defaultAscending = true,
    ),
    Capabilities(
        label = "Capabilities",
        description = "By number of supported capabilities",
        queryKey = "capabilities",
        defaultAscending = false,
    ),
    ;

    fun directionLabel(ascending: Boolean): String = when (this) {
        CustomOrder -> if (ascending) "Default" else "Reversed"
        Name -> if (ascending) "A → Z" else "Z → A"
        Updates -> if (ascending) "Updates first" else "Up to date first"
        Source -> if (ascending) "Built-in → File" else "File → Built-in"
        Runtime -> if (ascending) "Wasm → Native" else "Native → Wasm"
        Status -> if (ascending) "Loaded first" else "Errors first"
        Capabilities -> if (ascending) "Fewest first" else "Most first"
    }
}

@Immutable
data class ExtensionFilterContext(
    val availableUpdates: Map<String, EchoAvailableUpdate>,
)

@Immutable
data class ExtensionFilterSpec(
    val key: String,
    val value: String,
    val label: String,
    val description: String,
    val category: ExtensionFilterCategory,
    val exclusiveGroup: String? = null,
    val replaceGroupOnToggle: Boolean = false,
    val quickChip: Boolean = true,
    val requiresAdultContentEnabled: Boolean = false,
    val acceptedPrefixes: Set<String> = setOf(key),
    val aliases: Set<String> = emptySet(),
    val predicate: (ExtensionFilterContext, ManagedExtension) -> Boolean,
    val availablePredicate: (ExtensionFilterContext, AvailableExtension) -> Boolean = { _, _ -> false },
) {
    val token: String = "$key:$value"

    private val normalizedValues: Set<String> = buildSet {
        add(normalizeFilterKey(value))
        aliases.forEach { add(normalizeFilterKey(it)) }
    }

    fun matchesToken(prefix: String, rawValue: String): Boolean =
        prefix in acceptedPrefixes && normalizeFilterKey(rawValue) in normalizedValues
}

@Immutable
data class ParsedExtensionFilter(
    val prefix: String,
    val value: String,
    val negated: Boolean,
    val range: IntRange,
    val spec: ExtensionFilterSpec? = null,
    val capability: Capability? = null,
    val dynamicKind: DynamicFilterKind? = null,
) {
    val displayToken: String
        get() {
            val formattedValue = if (value.any(Char::isWhitespace)) "\"$value\"" else value
            val core = spec?.token ?: "$prefix:$formattedValue"
            return if (negated) "-$core" else core
        }
}

enum class DynamicFilterKind {
    Tag,
    Author,
    Format,
    SignedIn,
    HasRepo,
}

@Immutable
data class ParsedSortDirective(
    val option: ExtensionSortOption,
    val ascending: Boolean,
    val range: IntRange,
)

@Immutable
data class ParsedExtensionSearchQuery(
    val raw: String,
    val filters: List<ParsedExtensionFilter>,
    val textTerms: List<String>,
    val sortDirective: ParsedSortDirective?,
    val sortDirectives: List<ParsedSortDirective> = listOfNotNull(sortDirective),
) {
    val hasActiveFilters: Boolean
        get() = filters.isNotEmpty()

    val hasAdultContentFilter: Boolean
        get() = filters.any { it.spec?.requiresAdultContentEnabled == true }

    fun isSpecSelected(spec: ExtensionFilterSpec): Boolean =
        filters.any { !it.negated && it.spec === spec }

    fun isTagSelected(tag: String): Boolean {
        val target = tag.trim().lowercase()
        return filters.any {
            !it.negated && it.dynamicKind == DynamicFilterKind.Tag && it.value.lowercase() == target
        }
    }
}

private val ActionCapabilitySet = setOf(
    Capability.Like,
    Capability.Save,
    Capability.Follow,
    Capability.Hide,
    Capability.Share,
    Capability.DeepLink,
    Capability.CustomActions,
)

private val CustomUiCapabilitySet = setOf(
    Capability.ComposeFeed,
    Capability.CustomScreens,
    Capability.CustomSettingsUi,
    Capability.CustomAuthUi,
    Capability.PlayerUiOverlay,
)

private val CapabilityByNormalizedName: Map<String, Capability> =
    Capability.entries.associateBy { normalizeFilterKey(it.name) }

private val KnownFilterPrefixes = setOf(
    "is",
    "has",
    "source",
    "type",
    "runtime",
    "status",
    "tag",
    "author",
    "format",
    "nsfw",
    "18+",
    "adult",
    "sort",
)

object ExtensionFilterCatalog {
    val all: List<ExtensionFilterSpec> = listOf(
        // Update status
        ExtensionFilterSpec(
            key = "is",
            value = "outdated",
            label = "Not updated",
            description = "Extensions with an available update",
            category = ExtensionFilterCategory.UpdateStatus,
            exclusiveGroup = "update",
            replaceGroupOnToggle = true,
            quickChip = true,
            acceptedPrefixes = setOf("is", "status", "has"),
            aliases = setOf(
                "not-updated",
                "notupdated",
                "update",
                "updates",
                "updatable",
                "update-available",
                "needs-update",
            ),
            predicate = { ctx, ext -> ext.packageId in ctx.availableUpdates },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "updated",
            label = "Updated",
            description = "Extensions already on the latest version",
            category = ExtensionFilterCategory.UpdateStatus,
            exclusiveGroup = "update",
            replaceGroupOnToggle = true,
            quickChip = true,
            acceptedPrefixes = setOf("is", "status"),
            aliases = setOf("up-to-date", "uptodate", "current", "latest"),
            predicate = { ctx, ext -> ext.packageId !in ctx.availableUpdates },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "installed",
            label = "Installed",
            description = "Extensions currently installed on this device",
            category = ExtensionFilterCategory.Status,
            exclusiveGroup = "install-state",
            replaceGroupOnToggle = true,
            quickChip = true,
            acceptedPrefixes = setOf("is", "status"),
            predicate = { _, _ -> true },
            availablePredicate = { _, _ -> false },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "not-installed",
            label = "Not installed",
            description = "Available extensions not currently installed",
            category = ExtensionFilterCategory.Status,
            exclusiveGroup = "install-state",
            replaceGroupOnToggle = true,
            quickChip = true,
            acceptedPrefixes = setOf("is", "status"),
            aliases = setOf("notinstalled", "uninstalled", "available"),
            predicate = { _, _ -> false },
            availablePredicate = { _, _ -> true },
        ),

        // Install source
        ExtensionFilterSpec(
            key = "is",
            value = "builtin",
            label = "Built-in",
            description = "Bundled directly inside Echo",
            category = ExtensionFilterCategory.InstallSource,
            exclusiveGroup = "source",
            quickChip = true,
            acceptedPrefixes = setOf("is", "source"),
            aliases = setOf("built-in", "bundled"),
            predicate = { _, ext -> ext.source == ExtensionInstallSource.BuiltIn },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "system",
            label = "System",
            description = "Discovered from host OS packages or system directories",
            category = ExtensionFilterCategory.InstallSource,
            exclusiveGroup = "source",
            quickChip = true,
            acceptedPrefixes = setOf("is", "source"),
            aliases = setOf("system-installed", "os", "apk"),
            predicate = { _, ext -> ext.source == ExtensionInstallSource.SystemInstalled },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "file",
            label = "File",
            description = "Imported from a package archive (.ewasm, .eapk, .eso, etc.)",
            category = ExtensionFilterCategory.InstallSource,
            exclusiveGroup = "source",
            quickChip = true,
            acceptedPrefixes = setOf("is", "source"),
            aliases = setOf("imported", "local", "package"),
            predicate = { _, ext -> ext.source == ExtensionInstallSource.File },
        ),

        // Runtime & type
        ExtensionFilterSpec(
            key = "is",
            value = "wasm",
            label = "Wasm",
            description = "Sandboxed cross-platform Kotlin/Wasm extension (.ewasm)",
            category = ExtensionFilterCategory.RuntimeAndType,
            exclusiveGroup = "runtime",
            quickChip = true,
            acceptedPrefixes = setOf("is", "type", "runtime"),
            aliases = setOf("ewasm", "sandboxed"),
            predicate = { _, ext -> ext.runtime == EchoRuntimeKind.Wasm },
            availablePredicate = { _, ext -> ext.runtime == EchoRuntimeKind.Wasm },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "native",
            label = "Native",
            description = "Platform-native extension compiled for this host",
            category = ExtensionFilterCategory.RuntimeAndType,
            exclusiveGroup = "runtime",
            quickChip = true,
            acceptedPrefixes = setOf("is", "type", "runtime"),
            predicate = { _, ext -> ext.runtime == EchoRuntimeKind.Native },
            availablePredicate = { _, ext -> ext.runtime == EchoRuntimeKind.Native },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "content",
            label = "Content",
            description = "Music or catalog source (Home, Library, Search, or Tracks)",
            category = ExtensionFilterCategory.RuntimeAndType,
            quickChip = true,
            acceptedPrefixes = setOf("is", "type"),
            aliases = setOf("music", "catalog", "source"),
            predicate = { _, ext -> ext.capabilities.hasContentCapabilities() },
            availablePredicate = { _, ext -> ext.capabilities.hasContentCapabilities() },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "lyrics",
            label = "Lyrics",
            description = "Supplies track lyrics or lyrics search",
            category = ExtensionFilterCategory.RuntimeAndType,
            quickChip = true,
            acceptedPrefixes = setOf("is", "type"),
            predicate = { _, ext -> ext.capabilities.hasLyricsCapabilities() },
            availablePredicate = { _, ext -> ext.capabilities.hasLyricsCapabilities() },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "tracker",
            label = "Tracker",
            description = "Tracks playback activity or scrobbles plays",
            category = ExtensionFilterCategory.RuntimeAndType,
            quickChip = true,
            acceptedPrefixes = setOf("is", "type"),
            aliases = setOf("scrobbler"),
            predicate = { _, ext -> ext.capabilities.hasTrackerCapabilities() },
            availablePredicate = { _, ext -> ext.capabilities.hasTrackerCapabilities() },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "player",
            label = "Player",
            description = "Provides a playback engine or custom player overlay",
            category = ExtensionFilterCategory.RuntimeAndType,
            quickChip = true,
            acceptedPrefixes = setOf("is", "type"),
            aliases = setOf("engine"),
            predicate = { _, ext -> ext.capabilities.hasPlayerCapabilities() },
            availablePredicate = { _, ext -> ext.capabilities.hasPlayerCapabilities() },
        ),

        // Status
        ExtensionFilterSpec(
            key = "is",
            value = "loaded",
            label = "Loaded",
            description = "Initialized and ready to serve requests",
            category = ExtensionFilterCategory.Status,
            exclusiveGroup = "load-state",
            quickChip = false,
            acceptedPrefixes = setOf("is", "status"),
            aliases = setOf("running", "ready"),
            predicate = { _, ext -> ext.state is ExtensionLoadState.Loaded },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "enabled",
            label = "Enabled",
            description = "Currently enabled",
            category = ExtensionFilterCategory.Status,
            quickChip = false,
            acceptedPrefixes = setOf("is", "status"),
            predicate = { _, ext -> ext.enabled },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "disabled",
            label = "Disabled",
            description = "Turned off by the user",
            category = ExtensionFilterCategory.Status,
            exclusiveGroup = "load-state",
            quickChip = false,
            acceptedPrefixes = setOf("is", "status"),
            predicate = { _, ext -> !ext.enabled || ext.state is ExtensionLoadState.Disabled },
        ),
        ExtensionFilterSpec(
            key = "is",
            value = "error",
            label = "Error",
            description = "Failed to load or ABI incompatible",
            category = ExtensionFilterCategory.Status,
            exclusiveGroup = "load-state",
            quickChip = true,
            acceptedPrefixes = setOf("is", "status"),
            aliases = setOf("failed", "broken"),
            predicate = { _, ext -> ext.state is ExtensionLoadState.Error },
        ),

        // 18+ content rating (hidden unless master 18+ toggle is enabled)
        ExtensionFilterSpec(
            key = "nsfw",
            value = "no",
            label = "No",
            description = "Extensions without 18+ content",
            category = ExtensionFilterCategory.ContentRating,
            exclusiveGroup = "adult-content",
            replaceGroupOnToggle = false,
            quickChip = true,
            requiresAdultContentEnabled = true,
            acceptedPrefixes = setOf("nsfw", "18+", "adult"),
            aliases = setOf("sfw", "safe", "normal", "none", "false"),
            predicate = { _, ext -> ext.adultContent == EchoAdultContent.No },
            availablePredicate = { _, ext -> ext.adultContent == EchoAdultContent.No },
        ),
        ExtensionFilterSpec(
            key = "nsfw",
            value = "maybe",
            label = "Maybe",
            description = "Extensions that may contain 18+ content",
            category = ExtensionFilterCategory.ContentRating,
            exclusiveGroup = "adult-content",
            replaceGroupOnToggle = false,
            quickChip = true,
            requiresAdultContentEnabled = true,
            acceptedPrefixes = setOf("nsfw", "18+", "adult"),
            aliases = setOf("mixed", "some", "partial"),
            predicate = { _, ext -> ext.adultContent == EchoAdultContent.Maybe },
            availablePredicate = { _, ext -> ext.adultContent == EchoAdultContent.Maybe },
        ),
        ExtensionFilterSpec(
            key = "nsfw",
            value = "yes",
            label = "Yes (18+)",
            description = "Extensions dedicated to 18+ content",
            category = ExtensionFilterCategory.ContentRating,
            exclusiveGroup = "adult-content",
            replaceGroupOnToggle = false,
            quickChip = true,
            requiresAdultContentEnabled = true,
            acceptedPrefixes = setOf("nsfw", "18+", "adult"),
            aliases = setOf("18+", "18", "adult", "porn", "true", "only"),
            predicate = { _, ext -> ext.adultContent == EchoAdultContent.Yes },
            availablePredicate = { _, ext -> ext.adultContent == EchoAdultContent.Yes },
        ),

        // Capabilities
        ExtensionFilterSpec(
            key = "has",
            value = "home",
            label = "Home feed",
            description = "Populates the Home discovery tab",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("home-feed", "homefeed"),
            predicate = { _, ext -> Capability.HomeFeed in ext.capabilities },
            availablePredicate = { _, ext -> Capability.HomeFeed in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "library",
            label = "Library",
            description = "Populates the Library tab",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("library-feed", "libraryfeed"),
            predicate = { _, ext -> Capability.LibraryFeed in ext.capabilities },
            availablePredicate = { _, ext -> Capability.LibraryFeed in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "search",
            label = "Search",
            description = "Supports catalog search",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("search-feed", "searchfeed"),
            predicate = { _, ext ->
                Capability.SearchFeed in ext.capabilities ||
                    Capability.QuickSearch in ext.capabilities
            },
            availablePredicate = { _, ext ->
                Capability.SearchFeed in ext.capabilities ||
                    Capability.QuickSearch in ext.capabilities
            },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "suggestions",
            label = "Quick search",
            description = "Provides search-as-you-type suggestions",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("quick-search", "quicksearch", "autocomplete"),
            predicate = { _, ext -> Capability.QuickSearch in ext.capabilities },
            availablePredicate = { _, ext -> Capability.QuickSearch in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "tracks",
            label = "Tracks",
            description = "Resolves full track metadata",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("track", "track-load", "trackload"),
            predicate = { _, ext -> Capability.TrackLoad in ext.capabilities },
            availablePredicate = { _, ext -> Capability.TrackLoad in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "stream",
            label = "Streaming",
            description = "Resolves playable audio streams",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("streams", "streaming", "track-stream", "trackstream"),
            predicate = { _, ext -> Capability.TrackStream in ext.capabilities },
            availablePredicate = { _, ext -> Capability.TrackStream in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "chapters",
            label = "Chapters",
            description = "Supplies track chapters or sponsor segments",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("track-chapters", "trackchapters"),
            predicate = { _, ext -> Capability.TrackChapters in ext.capabilities },
            availablePredicate = { _, ext -> Capability.TrackChapters in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "albums",
            label = "Albums",
            description = "Loads album metadata and track listings",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("album", "album-load", "albumload", "album-tracks", "albumtracks"),
            predicate = { _, ext ->
                Capability.AlbumLoad in ext.capabilities ||
                    Capability.AlbumTracks in ext.capabilities
            },
            availablePredicate = { _, ext ->
                Capability.AlbumLoad in ext.capabilities ||
                    Capability.AlbumTracks in ext.capabilities
            },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "artists",
            label = "Artists",
            description = "Loads artist profiles and discography feeds",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("artist", "artist-load", "artistload", "artist-feed", "artistfeed"),
            predicate = { _, ext ->
                Capability.ArtistLoad in ext.capabilities ||
                    Capability.ArtistFeed in ext.capabilities
            },
            availablePredicate = { _, ext ->
                Capability.ArtistLoad in ext.capabilities ||
                    Capability.ArtistFeed in ext.capabilities
            },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "playlists",
            label = "Playlists",
            description = "Loads playlist details and tracks",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("playlist", "playlist-load", "playlistload", "playlist-tracks", "playlisttracks"),
            predicate = { _, ext ->
                Capability.PlaylistLoad in ext.capabilities ||
                    Capability.PlaylistTracks in ext.capabilities
            },
            availablePredicate = { _, ext ->
                Capability.PlaylistLoad in ext.capabilities ||
                    Capability.PlaylistTracks in ext.capabilities
            },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "playlist-edit",
            label = "Playlist editing",
            description = "Creates, edits, or reorders playlists",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("playlistedit", "edit-playlist", "playlist-editing"),
            predicate = { _, ext ->
                Capability.PlaylistEdit in ext.capabilities ||
                    Capability.PlaylistEditCover in ext.capabilities ||
                    Capability.PlaylistEditPrivacy in ext.capabilities
            },
            availablePredicate = { _, ext ->
                Capability.PlaylistEdit in ext.capabilities ||
                    Capability.PlaylistEditCover in ext.capabilities ||
                    Capability.PlaylistEditPrivacy in ext.capabilities
            },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "radio",
            label = "Radio",
            description = "Generates endless radio stations",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            predicate = { _, ext -> Capability.Radio in ext.capabilities },
            availablePredicate = { _, ext -> Capability.Radio in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "lyrics",
            label = "Lyrics",
            description = "Matches or searches song lyrics",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("lyrics-for-track", "lyricsfortrack", "lyrics-search", "lyricssearch"),
            predicate = { _, ext -> ext.capabilities.hasLyricsCapabilities() },
            availablePredicate = { _, ext -> ext.capabilities.hasLyricsCapabilities() },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "tracker",
            label = "Tracker",
            description = "Receives playback updates or scrobble marks",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("scrobble", "tracker-mark", "trackermark"),
            predicate = { _, ext -> ext.capabilities.hasTrackerCapabilities() },
            availablePredicate = { _, ext -> ext.capabilities.hasTrackerCapabilities() },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "auth",
            label = "Auth / Login",
            description = "Supports account sign-in (WebView, OAuth, or form)",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = true,
            aliases = setOf("login", "account", "accounts"),
            predicate = { _, ext -> Capability.Auth in ext.capabilities || ext.authMethods.isNotEmpty() },
            availablePredicate = { _, ext -> Capability.Auth in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "settings",
            label = "Settings",
            description = "Exposes configurable preferences",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("custom-settings", "customsettingsui"),
            predicate = { _, ext ->
                ext.settingsSchema.isNotEmpty() ||
                    Capability.CustomSettingsUi in ext.capabilities
            },
            availablePredicate = { _, ext -> Capability.CustomSettingsUi in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "actions",
            label = "Item actions",
            description = "Supports like, save, follow, share, hide, or custom actions",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("custom-actions", "customactions"),
            predicate = { _, ext ->
                ext.capabilities.any { it in ActionCapabilitySet } ||
                    ext.customActions.isNotEmpty()
            },
            availablePredicate = { _, ext -> ext.capabilities.any { it in ActionCapabilitySet } },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "events",
            label = "Event stream",
            description = "Emits real-time extension events",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("event-stream", "eventstream"),
            predicate = { _, ext -> Capability.EventStream in ext.capabilities },
            availablePredicate = { _, ext -> Capability.EventStream in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "player",
            label = "Player engine",
            description = "Provides a native audio player engine",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("player-engine", "playerengine"),
            predicate = { _, ext -> Capability.PlayerEngine in ext.capabilities },
            availablePredicate = { _, ext -> Capability.PlayerEngine in ext.capabilities },
        ),
        ExtensionFilterSpec(
            key = "has",
            value = "custom-ui",
            label = "Custom UI",
            description = "Provides native Compose feeds, screens, or overlays",
            category = ExtensionFilterCategory.Capabilities,
            quickChip = false,
            aliases = setOf("customui", "compose", "compose-feed", "custom-screens"),
            predicate = { _, ext -> ext.capabilities.any { it in CustomUiCapabilitySet } },
            availablePredicate = { _, ext -> ext.capabilities.any { it in CustomUiCapabilitySet } },
        ),
    )

    val quickChips: List<ExtensionFilterSpec> = all.filter { it.quickChip }

    fun quickChips(allowAdultContent: Boolean): List<ExtensionFilterSpec> =
        if (allowAdultContent) quickChips else quickChips.filterNot { it.requiresAdultContentEnabled }

    val byCategory: Map<ExtensionFilterCategory, List<ExtensionFilterSpec>> =
        all.groupBy { it.category }

    fun findSpec(
        prefix: String,
        rawValue: String,
        allowAdultContent: Boolean = true,
    ): ExtensionFilterSpec? =
        all.firstOrNull { spec ->
            (allowAdultContent || !spec.requiresAdultContentEnabled) &&
                spec.matchesToken(prefix, rawValue)
        }
}

internal fun normalizeFilterKey(value: String): String = buildString(value.length) {
    for (ch in value) {
        if (ch.isLetterOrDigit()) append(ch.lowercaseChar())
    }
}

private data class RawSpan(
    val text: String,
    val start: Int,
    val end: Int, // exclusive
    val wasQuoted: Boolean,
)

private fun scanQuerySpans(input: String): List<RawSpan> {
    val spans = mutableListOf<RawSpan>()
    var i = 0
    val len = input.length
    while (i < len) {
        while (i < len && input[i].isWhitespace()) i++
        if (i >= len) break
        val start = i
        val sb = StringBuilder()
        var wasQuoted = false
        var inQuotes = false
        while (i < len) {
            val c = input[i]
            if (c == '"') {
                wasQuoted = true
                inQuotes = !inQuotes
                i++
            } else if (!inQuotes && c.isWhitespace()) {
                break
            } else {
                sb.append(c)
                i++
            }
        }
        spans += RawSpan(text = sb.toString(), start = start, end = i, wasQuoted = wasQuoted)
    }
    return spans
}

private fun parseSortValue(rawValue: String): Pair<ExtensionSortOption, Boolean>? {
    val lower = rawValue.trim().lowercase()
    if (lower.isEmpty()) return null
    val explicitDesc = lower.endsWith("-desc") || lower.endsWith(":desc") || lower.endsWith("_desc")
    val explicitAsc = lower.endsWith("-asc") || lower.endsWith(":asc") || lower.endsWith("_asc")
    val base = when {
        explicitDesc -> lower.dropLast(5)
        explicitAsc -> lower.dropLast(4)
        else -> lower
    }
    val normalized = normalizeFilterKey(base)
    val option = when (normalized) {
        "order", "priority", "custom", "customorder", "default" -> ExtensionSortOption.CustomOrder
        "name", "alpha", "alphabetical", "title" -> ExtensionSortOption.Name
        "update", "updates", "outdated" -> ExtensionSortOption.Updates
        "source", "origin" -> ExtensionSortOption.Source
        "runtime", "type" -> ExtensionSortOption.Runtime
        "status", "state" -> ExtensionSortOption.Status
        "cap", "caps", "capability", "capabilities" -> ExtensionSortOption.Capabilities
        else -> return null
    }
    val ascending = when {
        explicitDesc -> false
        explicitAsc -> true
        else -> option.defaultAscending
    }
    return option to ascending
}

/**
 * Parses a search query containing optional structured filter tokens (`is:...`, `has:...`,
 * `source:...`, `type:...`, `status:...`, `tag:...`, `author:...`, `format:...`, `sort:...`,
 * negation `-is:...` / `!has:...`, and optional space after colon such as `has: lyrics`)
 * alongside free-text search terms.
 */
fun parseExtensionSearchQuery(
    raw: String,
    allowAdultContent: Boolean = true,
): ParsedExtensionSearchQuery {
    val spans = scanQuerySpans(raw)
    val filters = mutableListOf<ParsedExtensionFilter>()
    val textTerms = mutableListOf<String>()
    val sortDirectives = mutableListOf<ParsedSortDirective>()

    var i = 0
    while (i < spans.size) {
        val span = spans[i]
        val token = span.text
        val negated = token.length > 1 && (token[0] == '-' || token[0] == '!')
        val body = if (negated) token.substring(1) else token
        val colonIndex = body.indexOf(':')

        if (colonIndex > 0) {
            val prefix = body.substring(0, colonIndex).lowercase()
            if (prefix in KnownFilterPrefixes) {
                var value = body.substring(colonIndex + 1)
                var endExclusive = span.end
                // Support space after colon, e.g. `has: lyrics` or `is: wasm`.
                if (value.isEmpty() && i + 1 < spans.size) {
                    val next = spans[i + 1]
                    val nextColon = next.text.indexOf(':')
                    val nextIsPrefix = nextColon > 0 &&
                        next.text.substring(0, nextColon).trimStart('-', '!').lowercase() in KnownFilterPrefixes
                    if (!nextIsPrefix) {
                        value = next.text
                        endExclusive = next.end
                        i++
                    }
                }
                val range = span.start until endExclusive
                val parsedSort = if (value.isNotEmpty() && prefix == "sort" && !negated) parseSortValue(value) else null
                if (parsedSort != null) {
                    sortDirectives += ParsedSortDirective(
                        option = parsedSort.first,
                        ascending = parsedSort.second,
                        range = range,
                    )
                    i++
                    continue
                }
                val parsedFilter = if (value.isNotEmpty()) {
                    resolveFilterToken(prefix, value, negated, range, allowAdultContent)
                } else {
                    null
                }
                if (parsedFilter != null) {
                    filters += parsedFilter
                    i++
                    continue
                }
            }
        }

        if (token.isNotBlank()) {
            textTerms += token
        }
        i++
    }

    return ParsedExtensionSearchQuery(
        raw = raw,
        filters = filters,
        textTerms = textTerms,
        sortDirective = sortDirectives.lastOrNull(),
        sortDirectives = sortDirectives,
    )
}

private fun resolveFilterToken(
    prefix: String,
    value: String,
    negated: Boolean,
    range: IntRange,
    allowAdultContent: Boolean = true,
): ParsedExtensionFilter? {
    ExtensionFilterCatalog.findSpec(prefix, value, allowAdultContent)?.let { spec ->
        return ParsedExtensionFilter(
            prefix = prefix,
            value = value,
            negated = negated,
            range = range,
            spec = spec,
        )
    }

    val normalized = normalizeFilterKey(value)
    return when (prefix) {
        "has" -> {
            when (normalized) {
                "signedin", "loggedin" -> ParsedExtensionFilter(
                    prefix = "has",
                    value = "signed-in",
                    negated = negated,
                    range = range,
                    dynamicKind = DynamicFilterKind.SignedIn,
                )
                "repo", "repository", "sourcecode" -> ParsedExtensionFilter(
                    prefix = "has",
                    value = "repo",
                    negated = negated,
                    range = range,
                    dynamicKind = DynamicFilterKind.HasRepo,
                )
                else -> CapabilityByNormalizedName[normalized]?.let { capability ->
                    ParsedExtensionFilter(
                        prefix = "has",
                        value = value.lowercase(),
                        negated = negated,
                        range = range,
                        capability = capability,
                    )
                }
            }
        }
        "tag" -> ParsedExtensionFilter(
            prefix = "tag",
            value = value,
            negated = negated,
            range = range,
            dynamicKind = DynamicFilterKind.Tag,
        )
        "author" -> ParsedExtensionFilter(
            prefix = "author",
            value = value,
            negated = negated,
            range = range,
            dynamicKind = DynamicFilterKind.Author,
        )
        "format" -> ParsedExtensionFilter(
            prefix = "format",
            value = value.removePrefix(".").lowercase(),
            negated = negated,
            range = range,
            dynamicKind = DynamicFilterKind.Format,
        )
        else -> null
    }
}

private fun evaluateFilter(
    filter: ParsedExtensionFilter,
    context: ExtensionFilterContext,
    extension: ManagedExtension,
): Boolean {
    val rawMatch = when {
        filter.spec != null -> filter.spec.predicate(context, extension)
        filter.capability != null -> filter.capability in extension.capabilities
        else -> when (filter.dynamicKind) {
            DynamicFilterKind.Tag -> extension.entry.tags.any {
                it.equals(filter.value, ignoreCase = true) ||
                    it.contains(filter.value, ignoreCase = true)
            }
            DynamicFilterKind.Author -> extension.manifest.authors.any {
                it.name.contains(filter.value, ignoreCase = true)
            }
            DynamicFilterKind.Format -> extension.format?.fileExtension
                ?.equals(filter.value.removePrefix("."), ignoreCase = true) == true
            DynamicFilterKind.SignedIn -> extension.accounts.isNotEmpty()
            DynamicFilterKind.HasRepo -> !extension.manifest.repoUrl.isNullOrBlank()
            null -> true
        }
    }
    return if (filter.negated) !rawMatch else rawMatch
}

private fun matchesFreeText(extension: ManagedExtension, term: String): Boolean =
    extension.name.contains(term, ignoreCase = true) ||
        extension.id.contains(term, ignoreCase = true) ||
        extension.packageId.contains(term, ignoreCase = true) ||
        extension.description.contains(term, ignoreCase = true) ||
        extension.entry.tags.any { it.contains(term, ignoreCase = true) } ||
        extension.manifest.authors.any { it.name.contains(term, ignoreCase = true) }

private fun matchesGroupedFilters(
    filters: List<ParsedExtensionFilter>,
    evaluate: (ParsedExtensionFilter) -> Boolean,
): Boolean {
    if (filters.isEmpty()) return true

    // Positive filters sharing an exclusive enum group (e.g. `is:builtin is:file`) combine with OR;
    // all other filters and negated filters combine with AND.
    val groupedPositive = linkedMapOf<String, MutableList<ParsedExtensionFilter>>()
    for (filter in filters) {
        val group = if (!filter.negated) filter.spec?.exclusiveGroup else null
        if (group != null) {
            groupedPositive.getOrPut(group) { mutableListOf() }.add(filter)
        } else if (!evaluate(filter)) {
            return false
        }
    }

    for (groupFilters in groupedPositive.values) {
        if (groupFilters.none { evaluate(it) }) {
            return false
        }
    }
    return true
}

fun matchesExtensionQuery(
    extension: ManagedExtension,
    query: ParsedExtensionSearchQuery,
    context: ExtensionFilterContext,
): Boolean {
    if (query.textTerms.isNotEmpty()) {
        if (!query.textTerms.all { term -> matchesFreeText(extension, term) }) {
            return false
        }
    }
    return matchesGroupedFilters(query.filters) { filter ->
        evaluateFilter(filter, context, extension)
    }
}

private fun evaluateAvailableFilter(
    filter: ParsedExtensionFilter,
    context: ExtensionFilterContext,
    extension: AvailableExtension,
): Boolean {
    val rawMatch = when {
        filter.spec != null -> filter.spec.availablePredicate(context, extension)
        filter.capability != null -> filter.capability in extension.capabilities
        else -> when (filter.dynamicKind) {
            DynamicFilterKind.Tag -> extension.tags.any {
                it.equals(filter.value, ignoreCase = true) ||
                    it.contains(filter.value, ignoreCase = true)
            }
            DynamicFilterKind.Author -> extension.author
                ?.contains(filter.value, ignoreCase = true) == true
            DynamicFilterKind.Format -> false
            DynamicFilterKind.SignedIn -> false
            DynamicFilterKind.HasRepo -> extension.sourceUrl.isNotBlank()
            null -> true
        }
    }
    return if (filter.negated) !rawMatch else rawMatch
}

private fun matchesAvailableFreeText(extension: AvailableExtension, term: String): Boolean =
    extension.name.contains(term, ignoreCase = true) ||
        extension.id.contains(term, ignoreCase = true) ||
        extension.packageId.contains(term, ignoreCase = true) ||
        extension.description.contains(term, ignoreCase = true) ||
        extension.repositoryName.contains(term, ignoreCase = true) ||
        extension.tags.any { it.contains(term, ignoreCase = true) } ||
        extension.author?.contains(term, ignoreCase = true) == true

fun matchesAvailableExtensionQuery(
    extension: AvailableExtension,
    query: ParsedExtensionSearchQuery,
    context: ExtensionFilterContext,
): Boolean {
    if (query.textTerms.isNotEmpty()) {
        if (!query.textTerms.all { term -> matchesAvailableFreeText(extension, term) }) {
            return false
        }
    }
    return matchesGroupedFilters(query.filters) { filter ->
        evaluateAvailableFilter(filter, context, extension)
    }
}

@Immutable
sealed interface ExtensionSearchResult {
    val key: String
    val name: String
    val runtime: EchoRuntimeKind
    val capabilities: Set<Capability>

    data class Installed(val extension: ManagedExtension) : ExtensionSearchResult {
        override val key: String get() = "search-ext-installed-${extension.id}"
        override val name: String get() = extension.name
        override val runtime: EchoRuntimeKind get() = extension.runtime
        override val capabilities: Set<Capability> get() = extension.capabilities
    }

    data class NotInstalled(val extension: AvailableExtension) : ExtensionSearchResult {
        override val key: String get() = "search-ext-available-${extension.id}"
        override val name: String get() = extension.name
        override val runtime: EchoRuntimeKind get() = extension.runtime
        override val capabilities: Set<Capability> get() = extension.capabilities
    }
}

fun filterAndSortSearchResults(
    installed: List<ManagedExtension>,
    notInstalled: List<AvailableExtension>,
    query: ParsedExtensionSearchQuery,
    context: ExtensionFilterContext,
    sortOption: ExtensionSortOption,
    sortAscending: Boolean,
): List<ExtensionSearchResult> {
    val effectiveSort = query.sortDirective?.option ?: sortOption
    val effectiveAscending = query.sortDirective?.ascending ?: sortAscending

    val matched = buildList {
        installed.forEach { ext ->
            if (matchesExtensionQuery(ext, query, context)) {
                add(ExtensionSearchResult.Installed(ext))
            }
        }
        notInstalled.forEach { ext ->
            if (matchesAvailableExtensionQuery(ext, query, context)) {
                add(ExtensionSearchResult.NotInstalled(ext))
            }
        }
    }
    if (effectiveSort == ExtensionSortOption.CustomOrder) {
        return if (effectiveAscending) matched else matched.asReversed()
    }

    val orderIndex = matched.withIndex().associate { it.value.key to it.index }
    val comparator = Comparator<ExtensionSearchResult> { a, b ->
        val primary = when (effectiveSort) {
            ExtensionSortOption.CustomOrder -> 0
            ExtensionSortOption.Name -> a.name.compareTo(b.name, ignoreCase = true)
            ExtensionSortOption.Updates -> {
                fun updateRank(result: ExtensionSearchResult): Int = when (result) {
                    is ExtensionSearchResult.Installed ->
                        if (result.extension.packageId in context.availableUpdates) 0 else 1
                    is ExtensionSearchResult.NotInstalled -> 2
                }
                updateRank(a).compareTo(updateRank(b))
            }
            ExtensionSortOption.Source -> {
                fun sourceRank(result: ExtensionSearchResult): Int = when (result) {
                    is ExtensionSearchResult.Installed -> result.extension.source.ordinal
                    is ExtensionSearchResult.NotInstalled -> 3
                }
                val rankCompare = sourceRank(a).compareTo(sourceRank(b))
                if (rankCompare != 0) {
                    rankCompare
                } else if (a is ExtensionSearchResult.NotInstalled && b is ExtensionSearchResult.NotInstalled) {
                    a.extension.repositoryName.compareTo(b.extension.repositoryName, ignoreCase = true)
                } else {
                    0
                }
            }
            ExtensionSortOption.Runtime -> a.runtime.ordinal.compareTo(b.runtime.ordinal)
            ExtensionSortOption.Status -> {
                fun statusRank(result: ExtensionSearchResult): Int = when (result) {
                    is ExtensionSearchResult.Installed -> extensionStatusRank(result.extension)
                    is ExtensionSearchResult.NotInstalled -> 7
                }
                statusRank(a).compareTo(statusRank(b))
            }
            ExtensionSortOption.Capabilities -> a.capabilities.size.compareTo(b.capabilities.size)
        }
        val directed = if (effectiveAscending) primary else -primary
        if (directed != 0) {
            directed
        } else {
            (orderIndex[a.key] ?: Int.MAX_VALUE).compareTo(orderIndex[b.key] ?: Int.MAX_VALUE)
        }
    }
    return matched.sortedWith(comparator)
}

private fun extensionStatusRank(
    extension: ManagedExtension,
): Int = when {
    extension.state is ExtensionLoadState.Loaded -> 1
    extension.state is ExtensionLoadState.Loading -> 2
    extension.state is ExtensionLoadState.Unloaded -> 3
    extension.state is ExtensionLoadState.Disabled || !extension.enabled -> 4
    extension.state is ExtensionLoadState.Error -> 5
    else -> 6
}

private fun removeRangesFromQuery(raw: String, ranges: List<IntRange>): String {
    if (ranges.isEmpty()) return raw
    val sorted = ranges.sortedBy { it.first }
    val sb = StringBuilder(raw.length)
    var cursor = 0
    for (r in sorted) {
        val start = r.first.coerceIn(cursor, raw.length)
        val endExclusive = (r.last + 1).coerceIn(start, raw.length)
        if (start > cursor) {
            sb.append(raw, cursor, start)
        }
        cursor = endExclusive
    }
    if (cursor < raw.length) {
        sb.append(raw, cursor, raw.length)
    }
    return sb.toString().replace(Regex("""\s{2,}"""), " ").trim()
}

private fun appendTokenToQuery(base: String, token: String): String {
    val trimmed = base.trim()
    return if (trimmed.isEmpty()) token else "$trimmed $token"
}

/**
 * Toggles [spec] inside [rawQuery]:
 * - If [spec] is already active (including via any alias), removes its token(s).
 * - Otherwise appends [ExtensionFilterSpec.token], also removing conflicting tokens if [ExtensionFilterSpec.replaceGroupOnToggle].
 */
fun toggleFilterSpecInQuery(rawQuery: String, spec: ExtensionFilterSpec): String {
    val parsed = parseExtensionSearchQuery(rawQuery, allowAdultContent = true)
    val matching = parsed.filters.filter { !it.negated && it.spec === spec }
    if (matching.isNotEmpty()) {
        return removeRangesFromQuery(rawQuery, matching.map { it.range })
    }
    val toRemove = if (spec.replaceGroupOnToggle && spec.exclusiveGroup != null) {
        parsed.filters.filter { !it.negated && it.spec?.exclusiveGroup == spec.exclusiveGroup }
            .map { it.range }
    } else {
        emptyList()
    }
    val cleaned = removeRangesFromQuery(rawQuery, toRemove)
    return appendTokenToQuery(cleaned, spec.token)
}

fun removeAdultContentFiltersFromQuery(rawQuery: String): String {
    val parsed = parseExtensionSearchQuery(rawQuery, allowAdultContent = true)
    val ranges = parsed.filters
        .filter { it.spec?.requiresAdultContentEnabled == true }
        .map { it.range }
    return removeRangesFromQuery(rawQuery, ranges)
}

fun toggleTagFilterInQuery(rawQuery: String, tag: String): String {
    val parsed = parseExtensionSearchQuery(rawQuery)
    val target = tag.trim()
    if (target.isEmpty()) return rawQuery
    val matching = parsed.filters.filter {
        !it.negated && it.dynamicKind == DynamicFilterKind.Tag && it.value.equals(target, ignoreCase = true)
    }
    if (matching.isNotEmpty()) {
        return removeRangesFromQuery(rawQuery, matching.map { it.range })
    }
    val formatted = if (target.any(Char::isWhitespace)) "\"$target\"" else target
    return appendTokenToQuery(rawQuery, "tag:$formatted")
}

fun removeParsedFilterFromQuery(rawQuery: String, filter: ParsedExtensionFilter): String =
    removeRangesFromQuery(rawQuery, listOf(filter.range))

fun removeSortDirectiveFromQuery(rawQuery: String): String {
    val parsed = parseExtensionSearchQuery(rawQuery)
    if (parsed.sortDirectives.isEmpty()) return rawQuery
    return removeRangesFromQuery(rawQuery, parsed.sortDirectives.map { it.range })
}

/**
 * Removes all structured filter tokens and `sort:` directives while keeping free-text search terms.
 */
fun clearAllFiltersFromQuery(rawQuery: String): String {
    val parsed = parseExtensionSearchQuery(rawQuery)
    val ranges = buildList {
        parsed.filters.forEach { add(it.range) }
        parsed.sortDirectives.forEach { add(it.range) }
    }
    return removeRangesFromQuery(rawQuery, ranges)
}
