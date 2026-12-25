package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.SettingSchemaItem

/**
 * Generic descriptor for any Echo extension bundled directly into an app binary.
 * All built-in extensions register through the exact same runtime and capability contracts
 * as externally installed extensions; `:client` holds no hardcoded extension references.
 */
data class BuiltInExtensionRegistration(
    val manifest: EchoManifest,
    val entry: EchoExtensionEntry,
    val capabilities: Set<Capability> = emptySet(),
    val settingsSchema: List<SettingSchemaItem> = emptyList(),
    val canDisable: Boolean = true,
    val bundle: EchoBundle? = null,
    val nativeDefinition: NativeExtensionDefinition? = null,
    val runtimeFactory: ((EchoHostServices) -> EchoRuntimeInstance<FeedItem>)? = null,
    val iconLoader: (suspend () -> ByteArray?)? = null,
)
