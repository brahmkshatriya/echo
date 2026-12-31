package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.SettingSchemaItem

/**
 * Minimal archive-backed built-in extension descriptor. All metadata (`manifest.json`, extension
 * entries, icons, permissions, capabilities) is read directly from the bundled `.ewasm` archive.
 */
data class BuiltInExtensionArchive(
    val name: String,
    val loadBytes: suspend () -> ByteArray,
    val canDisable: Boolean = true,
)

/**
 * Generic descriptor for any Echo extension bundled directly into an app binary as a universal
 * `.ewasm` package archive (with an optional in-process [EchoNativeDriverHost] for bundled drivers).
 * All built-in extensions register through the exact same runtime and capability contracts
 * as externally installed extensions; `:client` holds no hardcoded extension references.
 */
data class BuiltInExtensionRegistration(
    val manifest: EchoManifest,
    val entry: EchoExtensionEntry,
    val capabilities: Set<Capability> = emptySet(),
    val settingsSchema: List<SettingSchemaItem> = emptyList(),
    val canDisable: Boolean = true,
    val packageArchiveLoader: (suspend () -> ByteArray?)? = null,
    val inProcessDriverFactory: (() -> EchoNativeDriverHost)? = null,
    val iconLoader: (suspend () -> ByteArray?)? = null,
)
