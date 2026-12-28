package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_more_horiz
import echo.client.generated.resources.ic_palette
import echo.client.generated.resources.ic_play_circle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal sealed interface SettingsSearchTarget {
    data class Section(
        val section: AppSettingsSection,
        val targetKey: String? = null,
    ) : SettingsSearchTarget

    data class Extension(
        val extensionId: String,
        val targetKey: String? = null,
    ) : SettingsSearchTarget

    data object ExtensionsList : SettingsSearchTarget

    data class CrashLogs(
        val extensionId: String? = null,
    ) : SettingsSearchTarget
}

@Immutable
internal data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val subtitle: String?,
    val breadcrumb: String,
    val keywords: List<String> = emptyList(),
    val icon: DrawableResource? = null,
    val extension: ManagedExtension? = null,
    val target: SettingsSearchTarget,
)

internal fun buildSettingsSearchIndex(
    extensions: List<ManagedExtension>,
    isAndroid: Boolean,
    supportsDirectAudioOutput: Boolean,
    supportsLinkOpener: Boolean,
    hasMultipleWebViewBackends: Boolean,
    replayGainEnabled: Boolean = true,
    supportsMotionEffects: Boolean = true,
    supportsNativeTitleBar: Boolean = false,
    supportsTrayIcon: Boolean = false,
): List<SettingsSearchEntry> = buildList {
    addAll(AppSectionShortcutEntries)
    addAll(playerSettingsEntries(isAndroid, supportsDirectAudioOutput, replayGainEnabled))
    addAll(lookAndFeelSettingsEntries(supportsMotionEffects, supportsNativeTitleBar, supportsTrayIcon))
    addAll(otherSettingsEntries(supportsLinkOpener, hasMultipleWebViewBackends))
    extensions.forEach { ext ->
        addAll(extensionSearchEntries(ext))
    }
}

private val AppSectionShortcutEntries: List<SettingsSearchEntry> = listOf(
    SettingsSearchEntry(
        id = "section:player",
        title = "Player",
        subtitle = "Playback, engine, loudness & audio settings",
        breadcrumb = "Settings",
        keywords = listOf("playback", "audio", "engine", "sound", "music"),
        icon = Res.drawable.ic_play_circle,
        target = SettingsSearchTarget.Section(AppSettingsSection.Player),
    ),
    SettingsSearchEntry(
        id = "section:look",
        title = "Look and Feel",
        subtitle = "Theme, colors, player style & motion",
        breadcrumb = "Settings",
        keywords = listOf("appearance", "theme", "ui", "colors", "visuals", "animations"),
        icon = Res.drawable.ic_palette,
        target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel),
    ),
    SettingsSearchEntry(
        id = "section:other",
        title = "Other",
        subtitle = "System links, caches, history & backup",
        breadcrumb = "Settings",
        keywords = listOf("storage", "cache", "backup", "export", "import", "reset", "system"),
        icon = Res.drawable.ic_more_horiz,
        target = SettingsSearchTarget.Section(AppSettingsSection.Other),
    ),
    SettingsSearchEntry(
        id = "section:extensions",
        title = "Extensions",
        subtitle = "Manage installed music, lyrics, tracker & player extensions",
        breadcrumb = "Settings",
        keywords = listOf("plugins", "addons", "stores", "install", "update"),
        icon = Res.drawable.ic_extension,
        target = SettingsSearchTarget.ExtensionsList,
    ),
)

private fun playerSettingsEntries(
    isAndroid: Boolean,
    supportsDirectAudioOutput: Boolean,
    replayGainEnabled: Boolean,
): List<SettingsSearchEntry> = buildList {
    add(
        SettingsSearchEntry(
            id = "player:current-engine",
            title = "Current player",
            subtitle = "Choose which player extension handles audio and video playback",
            breadcrumb = "Player · Player engine",
            keywords = listOf("player engine", "backend", "switch player", "kmplayer", "mpv"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-current-engine"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "player:stream-quality",
            title = "Stream quality",
            subtitle = "Choose auto, highest, balanced, or data saver bitrate",
            breadcrumb = "Player · Playback",
            keywords = listOf("bitrate", "audio quality", "auto", "adaptive", "network", "highest", "balanced", "lowest", "data saver"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-stream-quality"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "player:audio-fade",
            title = "Audio fade",
            subtitle = "Crossfade smoothly between tracks",
            breadcrumb = "Player · Playback",
            keywords = listOf("crossfade", "gapless", "fade", "seconds", "transition"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-audio-fade"),
        ),
    )
    if (supportsDirectAudioOutput) {
        add(
            SettingsSearchEntry(
                id = "player:audio-output",
                title = "Audio output",
                subtitle = "Choose where Echo routes audio playback",
                breadcrumb = "Player · Audio",
                keywords = listOf("device", "speaker", "headphones", "dac", "routing"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-audio-output"),
            ),
        )
    }
    add(
        SettingsSearchEntry(
            id = "player:keep-queue",
            title = "Keep player queue",
            subtitle = "Restore your player queue when reopening the app",
            breadcrumb = "Player · Behavior",
            keywords = listOf("resume", "restore", "queue", "playlist", "startup"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-keep-queue"),
        ),
    )
    if (isAndroid) {
        add(
            SettingsSearchEntry(
                id = "player:stop-on-remove",
                title = "Stop player",
                subtitle = "Stop playback when the app is removed from recents",
                breadcrumb = "Player · Behavior",
                keywords = listOf("recents", "swipe", "service", "notification", "background"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-stop-on-remove"),
            ),
        )
    }
    add(
        SettingsSearchEntry(
            id = "player:auto-radio",
            title = "Auto-start radio",
            subtitle = "Queue similar tracks automatically after playing a single song",
            breadcrumb = "Player · Behavior",
            keywords = listOf("autoplay", "radio", "similar", "queue"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-auto-radio"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "player:replay-gain-mode",
            title = "ReplayGain",
            subtitle = "Normalize track or album loudness during playback",
            breadcrumb = "Player · Loudness",
            keywords = listOf("loudness", "normalization", "volume", "track gain", "album gain"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-replay-gain-mode"),
        ),
    )
    if (replayGainEnabled) {
        add(
            SettingsSearchEntry(
                id = "player:replay-gain-preamp",
                title = "Preamp",
                subtitle = "Adjust gain applied to streams with ReplayGain data",
                breadcrumb = "Player · Loudness",
                keywords = listOf("replaygain", "db", "gain", "boost", "loudness"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-replay-gain-preamp"),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "player:replay-gain-fallback-preamp",
                title = "Untagged preamp",
                subtitle = "Adjust loudness for streams without ReplayGain data",
                breadcrumb = "Player · Loudness",
                keywords = listOf("replaygain", "fallback", "db", "untagged", "loudness"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-replay-gain-fallback-preamp"),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "player:replay-gain-clipping",
                title = "Prevent clipping",
                subtitle = "Cap gain boosts using stream peak levels to avoid distortion",
                breadcrumb = "Player · Loudness",
                keywords = listOf("replaygain", "peak", "distortion", "limiter"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-replay-gain-clipping"),
            ),
        )
    }
}

private fun lookAndFeelSettingsEntries(
    supportsMotionEffects: Boolean,
    supportsNativeTitleBar: Boolean,
    supportsTrayIcon: Boolean,
): List<SettingsSearchEntry> = buildList {
    add(
        SettingsSearchEntry(
            id = "look:theme-mode",
            title = "Theme mode",
            subtitle = "Follow system, light, or dark appearance",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("dark mode", "light mode", "system theme", "night"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-theme-mode"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:amoled",
            title = "Amoled",
            subtitle = "Use pure black in dark mode and pure white in light mode",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("oled", "black", "pitch black", "true black", "contrast"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-amoled"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:custom-theme",
            title = "Custom theme",
            subtitle = "Customize color source, seed color, or wallpaper image",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("seed color", "material you", "accent", "image theme", "palette"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-custom-theme-toggle"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:dynamic-page-colors",
            title = "Dynamic page colors & palette style",
            subtitle = "Choose page artwork theming and palette generator",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("rainbow", "content", "tonal spot", "expressive", "echo", "generator", "artwork"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-dynamic-page-colors"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:dynamic-player-colors",
            title = "Dynamic player colors",
            subtitle = "Theme the player from the current track's artwork",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("cover art", "now playing", "adaptive colors", "artwork"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-dynamic-player-colors"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:player-style",
            title = "Player Style",
            subtitle = "Switch between Colorful, Surface, and Shader player themes",
            breadcrumb = "Look and Feel · Player Style",
            keywords = listOf("colorful", "surface", "shader", "fluid", "mesh", "background"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-player-style"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:timeline-style",
            title = "Timeline Style",
            subtitle = "Choose wavy or flat playback seekbar",
            breadcrumb = "Look and Feel · Timeline Style",
            keywords = listOf("wavy", "flat", "seekbar", "progress bar", "scrubber", "sperm bar"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-timeline-style"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:abstract-shapes",
            title = "Abstract Shapes",
            subtitle = "Show decorative shapes in page headers and the kinetic player",
            breadcrumb = "Look and Feel · Visuals & Motion",
            keywords = listOf("kinetic", "shapes", "header", "backdrop", "decorative"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-abstract-shapes"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:bouncy-animations",
            title = "Bouncy Animations",
            subtitle = "Use expressive spring motion across transitions and controls",
            breadcrumb = "Look and Feel · Visuals & Motion",
            keywords = listOf("spring", "motion", "transitions", "reduce motion", "animations"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-bouncy-animations"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:ui-zoom",
            title = "Zoom (DPI)",
            subtitle = "Adjust interface scale across the app",
            breadcrumb = "Look and Feel · Display",
            keywords = listOf("zoom", "dpi", "scale", "density", "size", "display", "ui scale", "font", "smaller", "larger"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-ui-zoom"),
        ),
    )
    if (supportsMotionEffects) {
        add(
            SettingsSearchEntry(
                id = "look:motion-effects",
                title = "Device motion effects",
                subtitle = "React to device tilt in the player",
                breadcrumb = "Look and Feel · Visuals & Motion",
                keywords = listOf("gyroscope", "tilt", "parallax", "accelerometer", "sensors"),
                icon = Res.drawable.ic_palette,
                target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-motion-effects"),
            ),
        )
    }
    if (supportsNativeTitleBar) {
        add(
            SettingsSearchEntry(
                id = "look:native-titlebar",
                title = "Native titlebar",
                subtitle = "Use the system window title bar instead of Echo's custom title bar",
                breadcrumb = "Look and Feel · Desktop",
                keywords = listOf("titlebar", "title bar", "window", "frame", "decorations", "chrome", "desktop", "native"),
                icon = Res.drawable.ic_palette,
                target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-native-titlebar"),
            ),
        )
    }
    if (supportsTrayIcon) {
        add(
            SettingsSearchEntry(
                id = "look:tray-icon-color",
                title = "Tray icon color",
                subtitle = "Choose colored, white, or black for the system tray icon",
                breadcrumb = "Look and Feel · Desktop",
                keywords = listOf("tray", "system tray", "icon", "colored", "white", "black", "monochrome", "desktop"),
                icon = Res.drawable.ic_palette,
                target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-tray-icon-color"),
            ),
        )
    }
}

private fun otherSettingsEntries(
    supportsLinkOpener: Boolean,
    hasMultipleWebViewBackends: Boolean,
): List<SettingsSearchEntry> = buildList {
    if (supportsLinkOpener) {
        add(
            SettingsSearchEntry(
                id = "other:link-opener",
                title = "Echo Link Opener",
                subtitle = "Manage supported web links and default link handling",
                breadcrumb = "Other · System",
                keywords = listOf("links", "urls", "deep link", "browser", "default app"),
                icon = Res.drawable.ic_more_horiz,
                target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-link-opener"),
            ),
        )
    }
    if (hasMultipleWebViewBackends) {
        add(
            SettingsSearchEntry(
                id = "other:webview-backend",
                title = "WebView backend",
                subtitle = "Choose the browser engine used for extension login and web tasks",
                breadcrumb = "Other · System",
                keywords = listOf("browser", "webview", "login", "engine"),
                icon = Res.drawable.ic_more_horiz,
                target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-webview-backend"),
            ),
        )
    }
    add(
        SettingsSearchEntry(
            id = "other:clear-feed-cache",
            title = "Clear feed cache",
            subtitle = "Remove cached home, library, and media detail entries",
            breadcrumb = "Other · Storage & cache",
            keywords = listOf("storage", "cache", "clear", "feed", "disk"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-clear-feed-cache"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:clear-lyrics-cache",
            title = "Clear lyrics cache",
            subtitle = "Remove locally cached synced and plain lyrics",
            breadcrumb = "Other · Storage & cache",
            keywords = listOf("storage", "cache", "clear", "lyrics"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-clear-lyrics-cache"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:clear-search-history",
            title = "Clear search history",
            subtitle = "Delete saved search queries",
            breadcrumb = "Other · Storage & cache",
            keywords = listOf("privacy", "recent", "queries", "history", "clear"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-clear-search-history"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:clear-listening-history",
            title = "Clear listening history",
            subtitle = "Remove locally recorded plays and track statistics",
            breadcrumb = "Other · Storage & cache",
            keywords = listOf("plays", "stats", "scrobble", "history", "clear"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-clear-listening-history"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:crash-logs",
            title = "Crash logs",
            subtitle = "Browse, filter, delete, or export app and extension crashes as ZIP",
            breadcrumb = "Other · Diagnostics",
            keywords = listOf("crash", "crashes", "logs", "error", "errors", "bug", "export", "zip", "diagnostics", "stacktrace"),
            icon = Res.drawable.ic_error,
            target = SettingsSearchTarget.CrashLogs(),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:export",
            title = "Export app settings",
            subtitle = "Save theme and playback preferences to JSON",
            breadcrumb = "Other · Backup",
            keywords = listOf("backup", "save", "json", "file", "export"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-export"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:import",
            title = "Import app settings",
            subtitle = "Restore preferences from a saved JSON file",
            breadcrumb = "Other · Backup",
            keywords = listOf("restore", "load", "json", "file", "backup"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-import"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:reset",
            title = "Reset settings",
            subtitle = "Restore all app settings to their defaults",
            breadcrumb = "Other · Backup",
            keywords = listOf("defaults", "factory", "reset", "wipe"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-reset"),
        ),
    )
}

private fun extensionSearchEntries(extension: ManagedExtension): List<SettingsSearchEntry> = buildList {
    add(
        SettingsSearchEntry(
            id = "ext:${extension.id}",
            title = extension.name,
            subtitle = extension.description.takeIf(String::isNotBlank),
            breadcrumb = "Extension · v${extension.version}",
            keywords = buildList {
                add(extension.id)
                add(extension.packageId)
                addAll(extension.entry.tags)
                add("extension")
                add("settings")
            },
            extension = extension,
            target = SettingsSearchTarget.Extension(extension.id),
        ),
    )
    if (extension.customSettingsUi != null) {
        add(
            SettingsSearchEntry(
                id = "ext-custom:${extension.id}",
                title = "${extension.name} configuration",
                subtitle = "Open custom settings for ${extension.name}",
                breadcrumb = "${extension.name} · Extension settings",
                keywords = listOf(extension.name, extension.id, "folders", "configure", "manage"),
                extension = extension,
                target = SettingsSearchTarget.Extension(extension.id, "detail-custom-settings-ui"),
            ),
        )
    }
    collectSchemaEntries(
        extension = extension,
        items = extension.settingsSchema,
        categoryPath = null,
        seenKeys = hashMapOf(),
        out = this,
    )
}

private fun collectSchemaEntries(
    extension: ManagedExtension,
    items: List<SettingSchemaItem>,
    categoryPath: String?,
    seenKeys: MutableMap<String, Int>,
    out: MutableList<SettingsSearchEntry>,
) {
    for (item in items) {
        if (item is SettingSchemaItem.Category) {
            val nextPath = if (categoryPath.isNullOrBlank()) item.title else "$categoryPath · ${item.title}"
            collectSchemaEntries(extension, item.items, nextPath, seenKeys, out)
            continue
        }
        val breadcrumb = if (categoryPath.isNullOrBlank()) {
            "${extension.name} · Settings"
        } else {
            "${extension.name} · $categoryPath"
        }
        val seen = seenKeys[item.key] ?: 0
        seenKeys[item.key] = seen + 1
        val uniqueSuffix = if (seen == 0) "" else "#dup$seen"
        out += SettingsSearchEntry(
            id = "ext-setting:${extension.id}:${item.key}$uniqueSuffix",
            title = item.title,
            subtitle = item.summary?.takeIf(String::isNotBlank),
            breadcrumb = breadcrumb,
            keywords = schemaItemKeywords(extension, item, categoryPath),
            extension = extension,
            target = SettingsSearchTarget.Extension(extension.id, "ext-setting-${item.key}$uniqueSuffix"),
        )
    }
}

private fun schemaItemKeywords(
    extension: ManagedExtension,
    item: SettingSchemaItem,
    categoryPath: String?,
): List<String> = buildList {
    add(extension.name)
    add(extension.id)
    add(item.key.replace('_', ' '))
    categoryPath?.let { add(it) }
    when (item) {
        is SettingSchemaItem.Choice -> item.options.forEach { add(it.label) }
        is SettingSchemaItem.MultiChoice -> item.options.forEach { add(it.label) }
        is SettingSchemaItem.Text -> item.hint?.let { add(it) }
        is SettingSchemaItem.Switch,
        is SettingSchemaItem.Slider,
        is SettingSchemaItem.ExtensionPicker,
        is SettingSchemaItem.Action,
        is SettingSchemaItem.Category,
        -> Unit
    }
}

internal fun filterSettingsSearchEntries(
    entries: List<SettingsSearchEntry>,
    rawQuery: String,
): List<SettingsSearchEntry> {
    val trimmed = rawQuery.trim().lowercase()
    if (trimmed.isEmpty()) return emptyList()
    val tokens = trimmed.split(Regex("\\s+")).filter(String::isNotBlank)
    if (tokens.isEmpty()) return emptyList()

    return entries.mapNotNull { entry ->
        val score = scoreSettingsEntry(entry, trimmed, tokens)
        if (score > 0) entry to score else null
    }
        .sortedWith(compareByDescending<Pair<SettingsSearchEntry, Int>> { it.second }.thenBy { it.first.title.lowercase() })
        .map { it.first }
}

private fun scoreSettingsEntry(
    entry: SettingsSearchEntry,
    fullQuery: String,
    tokens: List<String>,
): Int {
    val title = entry.title.lowercase()
    val breadcrumb = entry.breadcrumb.lowercase()
    val subtitle = entry.subtitle.orEmpty().lowercase()
    val keywords = entry.keywords.joinToString(" ").lowercase()
    val combined = "$title $breadcrumb $subtitle $keywords"
    if (tokens.any { it !in combined }) return 0

    var score = 0
    when {
        title == fullQuery -> score += 120
        title.startsWith(fullQuery) -> score += 90
        fullQuery in title -> score += 70
        tokens.all { it in title } -> score += 55
    }
    if (fullQuery in breadcrumb || tokens.all { it in breadcrumb }) score += 35
    if (fullQuery in subtitle) score += 25
    if (fullQuery in keywords) score += 20
    if (score == 0) score = 15
    // Prefer specific settings slightly over broad section shortcuts when scores tie on substring match.
    val isLeafSetting = when (val t = entry.target) {
        is SettingsSearchTarget.Section -> t.targetKey != null
        is SettingsSearchTarget.Extension -> t.targetKey != null
        is SettingsSearchTarget.CrashLogs -> true
        SettingsSearchTarget.ExtensionsList -> false
    }
    if (isLeafSetting && title != fullQuery) score += 4
    return score
}

@Composable
internal fun SettingsSearchResultsContent(
    query: String,
    allEntries: List<SettingsSearchEntry>,
    installedExtensions: List<ManagedExtension>,
    cardColors: CardColors,
    fillHeight: Boolean,
    bottomSpacerHeight: Dp = 0.dp,
    onSelect: (SettingsSearchTarget) -> Unit,
) {
    val trimmed = query.trim()
    val results = remember(allEntries, trimmed) {
        filterSettingsSearchEntries(allEntries, trimmed)
    }
    val extensionsWithSettings = remember(installedExtensions) {
        installedExtensions
            .filter { it.settingsSchema.isNotEmpty() || it.customSettingsUi != null }
            .distinctBy { it.id }
    }
    val listState = rememberLazyListState()
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    if (trimmed.isNotEmpty() && results.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No settings matching \"$trimmed\"",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            top = 6.dp,
            bottom = bottomSpacerHeight + MaterialGroupDefaults.HorizontalPadding,
        ),
    ) {
        if (trimmed.isEmpty()) {
            settingsSearchEmptyQueryContent(
                listState = listState,
                extensionsWithSettings = extensionsWithSettings,
                cardColors = cardColors,
                cardElevation = cardElevation,
                onSelect = onSelect,
            )
        } else {
            settingsSearchMatchList(
                listState = listState,
                results = results,
                cardColors = cardColors,
                cardElevation = cardElevation,
                onSelect = onSelect,
            )
        }
    }
}

private fun LazyListScope.settingsSearchEmptyQueryContent(
    listState: LazyListState,
    extensionsWithSettings: List<ManagedExtension>,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onSelect: (SettingsSearchTarget) -> Unit,
) {
    item(key = "search-quick-sections", contentType = "section-header") {
        EchoSectionHeader(title = "Sections")
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        AppSectionShortcutEntries.forEach { entry ->
            card(
                key = "quick-${entry.id}",
                contentType = "settings-search-row",
                colors = cardColors,
                elevation = cardElevation,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                SettingsSearchResultRow(
                    entry = entry,
                    showBreadcrumb = false,
                    onClick = { onSelect(entry.target) },
                )
            }
        }
    }
    if (extensionsWithSettings.isEmpty()) return
    item(key = "search-quick-exts", contentType = "section-header") {
        EchoSectionHeader(
            title = "Extension settings",
            contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 6.dp),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        extensionsWithSettings.forEach { ext ->
            val entry = SettingsSearchEntry(
                id = "quick-ext:${ext.id}",
                title = ext.name,
                subtitle = ext.description.takeIf(String::isNotBlank),
                breadcrumb = "Extension",
                extension = ext,
                target = SettingsSearchTarget.Extension(ext.id),
            )
            card(
                key = entry.id,
                contentType = "settings-search-row",
                colors = cardColors,
                elevation = cardElevation,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                SettingsSearchResultRow(
                    entry = entry,
                    showBreadcrumb = false,
                    onClick = { onSelect(entry.target) },
                )
            }
        }
    }
}

private fun LazyListScope.settingsSearchMatchList(
    listState: LazyListState,
    results: List<SettingsSearchEntry>,
    cardColors: CardColors,
    cardElevation: CardElevation,
    onSelect: (SettingsSearchTarget) -> Unit,
) {
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        val seenIds = hashMapOf<String, Int>()
        results.forEach { entry ->
            val count = seenIds[entry.id] ?: 0
            seenIds[entry.id] = count + 1
            val itemKey = if (count == 0) "result-${entry.id}" else "result-${entry.id}#$count"
            card(
                key = itemKey,
                contentType = "settings-search-row",
                colors = cardColors,
                elevation = cardElevation,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                SettingsSearchResultRow(
                    entry = entry,
                    showBreadcrumb = true,
                    onClick = { onSelect(entry.target) },
                )
            }
        }
    }
}

@Composable
private fun SettingsSearchResultRow(
    entry: SettingsSearchEntry,
    showBreadcrumb: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsSearchLeadingIcon(entry = entry)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showBreadcrumb) {
                Text(
                    text = entry.breadcrumb,
                    style = typography.labelSmall,
                    color = colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!entry.subtitle.isNullOrBlank()) {
                Text(
                    text = entry.subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            painter = painterResource(Res.drawable.ic_chevron_right),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsSearchLeadingIcon(entry: SettingsSearchEntry) {
    val extension = entry.extension
    if (extension != null) {
        ExtensionIcon(
            extension = extension,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape),
            fallbackIconSize = 18.dp,
        )
        return
    }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(entry.icon ?: Res.drawable.ic_more_horiz),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}
