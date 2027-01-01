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
import dev.brahmkshatriya.echo.models.filterVisible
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
        val pageKeyPath: List<String> = emptyList(),
        val pageTitle: String? = null,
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
        subtitle = null,
        breadcrumb = "Settings",
        keywords = listOf("playback", "audio", "engine", "sound", "music", "loudness"),
        icon = Res.drawable.ic_play_circle,
        target = SettingsSearchTarget.Section(AppSettingsSection.Player),
    ),
    SettingsSearchEntry(
        id = "section:look",
        title = "Look and Feel",
        subtitle = null,
        breadcrumb = "Settings",
        keywords = listOf("appearance", "theme", "ui", "colors", "visuals", "animations", "motion"),
        icon = Res.drawable.ic_palette,
        target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel),
    ),
    SettingsSearchEntry(
        id = "section:other",
        title = "Other",
        subtitle = null,
        breadcrumb = "Settings",
        keywords = listOf("storage", "cache", "backup", "export", "import", "reset", "system", "links", "history", "logs"),
        icon = Res.drawable.ic_more_horiz,
        target = SettingsSearchTarget.Section(AppSettingsSection.Other),
    ),
    SettingsSearchEntry(
        id = "section:extensions",
        title = "Extensions",
        subtitle = null,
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
            subtitle = "Pick your playback engine",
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
            subtitle = "Auto, highest, balanced, or data saver",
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
            subtitle = "Crossfade between tracks",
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
                subtitle = "Output device",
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
            title = "Keep queue",
            subtitle = "Remember queue on restart",
            breadcrumb = "Player · Behavior",
            keywords = listOf("keep player queue", "resume", "restore", "queue", "playlist", "startup"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-keep-queue"),
        ),
    )
    if (isAndroid) {
        add(
            SettingsSearchEntry(
                id = "player:stop-on-remove",
                title = "Stop on swipe",
                subtitle = "Kill music when swiped from recents",
                breadcrumb = "Player · Behavior",
                keywords = listOf("stop player", "recents", "swipe", "service", "notification", "background"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-stop-on-remove"),
            ),
        )
    }
    add(
        SettingsSearchEntry(
            id = "player:auto-radio",
            title = "Auto-radio",
            subtitle = "Queue more tracks before silence wins",
            breadcrumb = "Player · Behavior",
            keywords = listOf("auto-start radio", "autoplay", "radio", "similar", "queue"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-auto-radio"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "player:auto-skip-unplayable",
            title = "Auto-skip unplayable songs",
            subtitle = "Skip up to 2 broken songs in a row",
            breadcrumb = "Player · Behavior",
            keywords = listOf("auto-skip", "skip", "unplayable", "broken", "failed", "not working", "error", "next song"),
            icon = Res.drawable.ic_play_circle,
            target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-auto-skip-unplayable"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "player:replay-gain-mode",
            title = "ReplayGain",
            subtitle = "Level track or album loudness",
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
                subtitle = "Extra gain for tagged tracks",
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
                subtitle = "Gain for tracks without tags",
                breadcrumb = "Player · Loudness",
                keywords = listOf("replaygain", "fallback", "db", "untagged", "loudness"),
                icon = Res.drawable.ic_play_circle,
                target = SettingsSearchTarget.Section(AppSettingsSection.Player, "player-replay-gain-fallback-preamp"),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "player:replay-gain-clipping",
                title = "Protect speakers",
                subtitle = "Caps volume gain. Can distort, keeps speakers safe",
                breadcrumb = "Player · Loudness",
                keywords = listOf("prevent clipping", "clipping", "replaygain", "peak", "distortion", "limiter", "speakers", "cap"),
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
            title = "Theme",
            subtitle = "System, light, or dark",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("theme mode", "dark mode", "light mode", "system theme", "night"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-theme-mode"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:amoled",
            title = "Amoled",
            subtitle = "Pitch black dark, flashbang light",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("oled", "black", "pitch black", "true black", "white", "contrast"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-amoled"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:custom-theme",
            title = "Custom theme",
            subtitle = "Pick a color or steal from an image",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("seed color", "material you", "accent", "image theme", "palette"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-custom-theme-toggle"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:dynamic-page-colors",
            title = "Dynamic page colors",
            subtitle = "Page theming & palette style",
            breadcrumb = "Look and Feel · Colors",
            keywords = listOf("rainbow", "content", "tonal spot", "expressive", "echo", "generator", "artwork", "palette"),
            icon = Res.drawable.ic_palette,
            target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-dynamic-page-colors"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "look:dynamic-player-colors",
            title = "Dynamic player colors",
            subtitle = "Match player to cover art",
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
            subtitle = "Colorful, Surface, or Shader",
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
            subtitle = "Sperm Bar or Flat",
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
            subtitle = "Funky blobs in headers & player",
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
            subtitle = "Boingy spring physics",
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
            subtitle = "Make stuff bigger or smol",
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
                title = "Device motion",
                subtitle = "Player reacts when you tilt",
                breadcrumb = "Look and Feel · Visuals & Motion",
                keywords = listOf("device motion effects", "gyroscope", "tilt", "parallax", "accelerometer", "sensors"),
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
                subtitle = "Use OS window bar",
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
                id = "look:system-tray",
                title = "System tray",
                subtitle = "Hide in tray on close",
                breadcrumb = "Look and Feel · Desktop",
                keywords = listOf("tray", "system tray", "close", "quit", "exit", "minimize", "background", "desktop"),
                icon = Res.drawable.ic_palette,
                target = SettingsSearchTarget.Section(AppSettingsSection.LookAndFeel, "look-system-tray"),
            ),
        )
        add(
            SettingsSearchEntry(
                id = "look:tray-icon-color",
                title = "Tray icon color",
                subtitle = "Colored, white, or black",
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
                subtitle = "Open web links in Echo",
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
                subtitle = "Browser engine for logins & web tasks",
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
            subtitle = "Wipe cached home & library pages",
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
            subtitle = "Wipe saved lyrics",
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
            subtitle = "Wipe past searches",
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
            subtitle = "Wipe local plays & stats",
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
            subtitle = "Inspect or export crashes",
            breadcrumb = "Other · Diagnostics",
            keywords = listOf("crash", "crashes", "logs", "error", "errors", "bug", "export", "zip", "diagnostics", "stacktrace"),
            icon = Res.drawable.ic_error,
            target = SettingsSearchTarget.CrashLogs(),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:export",
            title = "Export backup",
            subtitle = "App settings and all extension data (ZIP)",
            breadcrumb = "Other · Backup",
            keywords = listOf("export app settings", "backup", "save", "zip", "extensions", "storage", "file", "export"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-export"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:import",
            title = "Import backup",
            subtitle = "Restore from ZIP backup archive",
            breadcrumb = "Other · Backup",
            keywords = listOf("import app settings", "restore", "load", "zip", "extensions", "storage", "file", "backup"),
            icon = Res.drawable.ic_more_horiz,
            target = SettingsSearchTarget.Section(AppSettingsSection.Other, "other-import"),
        ),
    )
    add(
        SettingsSearchEntry(
            id = "other:reset",
            title = "Reset settings",
            subtitle = "Nuke it back to defaults",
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
    collectSchemaEntries(
        extension = extension,
        items = extension.settingsSchema.filterVisible(extension.settingsValues),
        categoryPath = null,
        pageKeyPath = emptyList(),
        pageTitle = null,
        seenKeys = hashMapOf(),
        out = this,
    )
}

private fun collectSchemaEntries(
    extension: ManagedExtension,
    items: List<SettingSchemaItem>,
    categoryPath: String?,
    pageKeyPath: List<String>,
    pageTitle: String?,
    seenKeys: MutableMap<String, Int>,
    out: MutableList<SettingsSearchEntry>,
) {
    val breadcrumb = if (categoryPath.isNullOrBlank()) {
        "${extension.name} · Settings"
    } else {
        "${extension.name} · $categoryPath"
    }
    val pathPrefix = if (pageKeyPath.isEmpty()) "" else "${pageKeyPath.joinToString("/")}:"
    for (item in items) {
        if (item is SettingSchemaItem.Category) {
            val nextPath = if (categoryPath.isNullOrBlank()) item.title else "$categoryPath · ${item.title}"
            collectSchemaEntries(
                extension = extension,
                items = item.items,
                categoryPath = nextPath,
                pageKeyPath = pageKeyPath,
                pageTitle = pageTitle,
                seenKeys = seenKeys,
                out = out,
            )
            continue
        }
        val seen = seenKeys[item.key] ?: 0
        seenKeys[item.key] = seen + 1
        val uniqueSuffix = if (seen == 0) "" else "#dup$seen"
        if (item is SettingSchemaItem.Page) {
            val nextPagePath = pageKeyPath + item.key
            val nextCategoryPath = if (categoryPath.isNullOrBlank()) item.title else "$categoryPath · ${item.title}"
            out += SettingsSearchEntry(
                id = "ext-page:${extension.id}:${nextPagePath.joinToString("/")}$uniqueSuffix",
                title = item.title,
                subtitle = item.summary?.takeIf(String::isNotBlank),
                breadcrumb = breadcrumb,
                keywords = schemaItemKeywords(extension, item, categoryPath),
                extension = extension,
                target = SettingsSearchTarget.Extension(
                    extensionId = extension.id,
                    targetKey = null,
                    pageKeyPath = nextPagePath,
                    pageTitle = item.title,
                ),
            )
            collectSchemaEntries(
                extension = extension,
                items = item.items,
                categoryPath = nextCategoryPath,
                pageKeyPath = nextPagePath,
                pageTitle = item.title,
                seenKeys = hashMapOf(),
                out = out,
            )
            continue
        }
        val displayTitle = item.title.takeIf(String::isNotBlank)
            ?: item.summary?.takeIf(String::isNotBlank)
            ?: humanizeSettingKey(item.key)
        val displaySubtitle = if (item.title.isNotBlank()) {
            item.summary?.takeIf(String::isNotBlank)
        } else {
            null
        }
        out += SettingsSearchEntry(
            id = "ext-setting:${extension.id}:$pathPrefix${item.key}$uniqueSuffix",
            title = displayTitle,
            subtitle = displaySubtitle,
            breadcrumb = breadcrumb,
            keywords = schemaItemKeywords(extension, item, categoryPath),
            extension = extension,
            target = SettingsSearchTarget.Extension(
                extensionId = extension.id,
                targetKey = "ext-setting-${item.key}$uniqueSuffix",
                pageKeyPath = pageKeyPath,
                pageTitle = pageTitle,
            ),
        )
    }
}

private fun humanizeSettingKey(key: String): String =
    key.replace('_', ' ')
        .replace('-', ' ')
        .trim()
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        .ifEmpty { "Settings" }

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
        is SettingSchemaItem.Page -> item.items.forEach { child ->
            if (child.title.isNotBlank()) add(child.title)
        }
        is SettingSchemaItem.Switch,
        is SettingSchemaItem.Slider,
        is SettingSchemaItem.ExtensionPicker,
        is SettingSchemaItem.Action,
        is SettingSchemaItem.Category,
        is SettingSchemaItem.Custom,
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
        is SettingsSearchTarget.Extension -> t.targetKey != null || t.pageKeyPath.isNotEmpty()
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
            .filter { it.settingsSchema.isNotEmpty() }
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
                text = "Nothing for \"$trimmed\"",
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
