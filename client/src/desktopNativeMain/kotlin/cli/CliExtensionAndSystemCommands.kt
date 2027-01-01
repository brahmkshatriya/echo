package dev.brahmkshatriya.echo.app.cli

import dev.brahmkshatriya.echo.app.extensions.ECHO_CLI_COMMAND
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.isLikelyLocalFilePath
import dev.brahmkshatriya.echo.app.extensions.resolveDesktopLocalFilePath
import dev.brahmkshatriya.echo.app.settings.AppSettingsSnapshot
import dev.brahmkshatriya.echo.app.settings.AppThemeMode
import dev.brahmkshatriya.echo.app.settings.ReplayGainMode
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.app.settings.TrayIconColor
import dev.brahmkshatriya.echo.core.coreReadTextFile
import dev.brahmkshatriya.echo.core.coreWriteTextFileAtomic
import dev.brahmkshatriya.echo.host.EchoResolvedSource
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.isVisible
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.cli.CliChoice
import dev.brahmkshatriya.ktui.style.TuiColor
import dev.brahmkshatriya.ktui.style.TuiStyle
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
private data class CliExtensionSummary(
    val id: String,
    val packageId: String,
    val name: String,
    val version: String,
    val source: String,
    val state: String,
    val enabled: Boolean,
    val selected: Boolean,
    val capabilities: List<String>,
    val cliCommands: List<String>,
)

@Serializable
private data class CliDaemonStatusOutput(
    val pid: Int,
    val traySupported: Boolean,
    val trayActive: Boolean,
    val uiAttached: Boolean,
    val cliClients: Int,
    val extensionsLoaded: Int,
)

@Serializable
private data class CliAuthStatusOutput(
    val extensionId: String,
    val extensionName: String,
    val activeAccountId: String? = null,
    val activeAccountName: String? = null,
    val accountCount: Int = 0,
    val methods: List<String> = emptyList(),
)

internal suspend fun handleExtensionAndSystemSubcommand(
    ctx: CliRuntimeContext,
    cmd: String,
    args: List<String>,
): Int = when (cmd) {
    "ext", "extension", "extensions" -> cmdExt(ctx, args)
    "auth" -> cmdAuth(ctx, args)
    "settings" -> cmdSettings(ctx, args)
    "audio-outputs", "outputs" -> cmdAudioOutputs(ctx, args)
    "daemon" -> cmdDaemon(ctx, args)
    else -> 2
}

// ---- `ext` ----

private suspend fun cmdExt(ctx: CliRuntimeContext, args: List<String>): Int {
    val sub = args.firstOrNull()?.lowercase() ?: "list"
    val rest = args.drop(1)
    return when (sub) {
        "list", "ls" -> cmdExtList(ctx)
        "install", "add" -> cmdExtInstall(ctx, rest)
        "uninstall", "remove", "rm" -> cmdExtUninstall(ctx, rest)
        "enable" -> cmdExtToggleEnabled(ctx, rest.firstOrNull(), enabled = true)
        "disable" -> cmdExtToggleEnabled(ctx, rest.firstOrNull(), enabled = false)
        "reload" -> cmdExtReload(ctx, rest.firstOrNull())
        "select" -> cmdExtSelect(ctx, rest.firstOrNull())
        "updates" -> cmdExtUpdates(ctx)
        "update" -> cmdExtUpdate(ctx, rest)
        "stores" -> cmdExtStores(ctx, rest)
        "permissions", "perms" -> cmdExtPermissions(ctx, rest)
        "settings" -> cmdExtSettings(ctx, rest)
        "ui" -> cmdExtUi(ctx, rest)
        else -> cmdExtInvokePluginCommand(ctx, extQuery = args.first(), rest = rest)
    }
}

private suspend fun cmdExtList(ctx: CliRuntimeContext): Int {
    ctx.refreshStatusFromCore()
    val selectedId = ctx.extensions.selectedContentExtensionId
    val list = ctx.extensions.extensions.map { ext ->
        CliExtensionSummary(
            id = ext.id,
            packageId = ext.packageId,
            name = ext.name,
            version = ext.version,
            source = ext.source.name,
            state = formatExtLoadState(ext.state),
            enabled = ext.enabled,
            selected = ext.id == selectedId,
            capabilities = ext.capabilities.map { it.name }.sorted(),
            cliCommands = ext.cliCommands.map { it.name },
        )
    }
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(list))
        return 0
    }
    if (list.isEmpty()) {
        ctx.console.println("No extensions yet.")
        return 0
    }
    ctx.console.printTable(
        headers = listOf("ID", "Name", "Ver", "State", "CLI Commands"),
        rows = list.map { item ->
            val idCol = if (item.selected) "* ${item.id}" else "  ${item.id}"
            listOf(
                idCol,
                item.name,
                item.version.ifBlank { "-" },
                item.state,
                item.cliCommands.joinToString(", ").ifBlank { "-" },
            )
        },
    )
    return 0
}

private suspend fun cmdExtInstall(ctx: CliRuntimeContext, args: List<String>): Int {
    val target = args.firstOrNull()?.trim()
    if (target.isNullOrEmpty()) {
        ctx.console.error("Usage: $ECHO_CLI_COMMAND ext install <path|url|owner/repo>")
        return 2
    }
    val localPath = resolveDesktopLocalFilePath(target)
    val result = when {
        localPath != null -> ctx.client.installLocalFilePath(localPath)
        isLikelyLocalFilePath(target) ->
            Result.failure(IllegalArgumentException("Extension file not found: $target"))
        else -> ctx.client.installFromSource(target)
    }
    return result.fold(
        onSuccess = { ids ->
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(ids))
            } else {
                ctx.console.println("Installed: ${ids.joinToString(", ")}")
            }
            0
        },
        onFailure = { err ->
            ctx.console.error("Install failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdExtUninstall(ctx: CliRuntimeContext, args: List<String>): Int {
    val target = args.firstOrNull()?.trim()
    if (target.isNullOrEmpty()) {
        ctx.console.error("Usage: $ECHO_CLI_COMMAND ext uninstall <id-or-package>")
        return 2
    }
    return ctx.client.uninstallByIdOrPackage(target).fold(
        onSuccess = { pkg ->
            if (ctx.options.json) ctx.emitJsonOk("ext_uninstall", mapOf("packageId" to pkg))
            else ctx.console.println("Uninstalled $pkg.")
            0
        },
        onFailure = { err ->
            ctx.console.error("Uninstall failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdExtToggleEnabled(ctx: CliRuntimeContext, extId: String?, enabled: Boolean): Int {
    val ext = findExtension(ctx, extId) ?: return missingExt(ctx, extId)
    return ctx.client.setExtensionEnabled(ext.id, enabled).fold(
        onSuccess = {
            if (ctx.options.json) ctx.emitJsonOk("ext_toggle", mapOf("id" to ext.id, "enabled" to enabled))
            else ctx.console.println("${if (enabled) "Enabled" else "Disabled"} ${ext.name} (${ext.id}).")
            0
        },
        onFailure = { err ->
            ctx.console.error("Failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdExtReload(ctx: CliRuntimeContext, extId: String?): Int {
    val ext = findExtension(ctx, extId) ?: return missingExt(ctx, extId)
    return ctx.client.reloadExtension(ext.id).fold(
        onSuccess = {
            if (ctx.options.json) ctx.emitJsonOk("ext_reload", mapOf("id" to ext.id))
            else ctx.console.println("Reloaded ${ext.name} (${ext.id}).")
            0
        },
        onFailure = { err ->
            ctx.console.error("Reload failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdExtSelect(ctx: CliRuntimeContext, extId: String?): Int {
    val ext = findExtension(ctx, extId) ?: return missingExt(ctx, extId)
    return ctx.client.selectContentExtension(ext.id).fold(
        onSuccess = {
            if (ctx.options.json) ctx.emitJsonOk("ext_select", mapOf("id" to ext.id))
            else ctx.console.println("Switched to ${ext.name} (${ext.id}).")
            0
        },
        onFailure = { err ->
            ctx.console.error("Select failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdExtUpdates(ctx: CliRuntimeContext): Int {
    val updates = ctx.client.checkForUpdates(force = true).getOrElse { err ->
        ctx.console.error("Update check failed: ${err.message ?: err}")
        return 1
    }
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(updates))
        return 0
    }
    if (updates.isEmpty()) {
        ctx.console.println("Everything's up to date.")
        return 0
    }
    ctx.console.printTable(
        headers = listOf("Package", "Current", "Available", "Source"),
        rows = updates.values.map { u ->
            listOf(u.packageId, u.currentVersion, u.latestVersion, u.downloadUrl)
        },
    )
    return 0
}

private suspend fun cmdExtUpdate(ctx: CliRuntimeContext, args: List<String>): Int {
    val target = args.firstOrNull()?.trim()
    if (target == null || target == "--all" || target == "all") {
        return ctx.client.updateAllExtensions().fold(
            onSuccess = {
                if (ctx.options.json) ctx.emitJsonOk("ext_update_all")
                else ctx.console.println("Updated all extensions.")
                0
            },
            onFailure = { err ->
                ctx.console.error("Update failed: ${err.message ?: err}")
                1
            },
        )
    }
    val pkg = findExtension(ctx, target)?.packageId ?: target
    return ctx.client.updateExtensionPackage(pkg).fold(
        onSuccess = { ids ->
            if (ctx.options.json) ctx.console.println(CliOutputJson.encodeToString(ids))
            else ctx.console.println("Updated ${ids.joinToString(", ")}.")
            0
        },
        onFailure = { err ->
            ctx.console.error("Update failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdExtStores(ctx: CliRuntimeContext, args: List<String>): Int {
    val sub = args.firstOrNull()?.lowercase() ?: "list"
    return when (sub) {
        "list", "ls" -> {
            ctx.refreshStatusFromCore()
            val stores = ctx.extensions.savedStores
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(stores))
            } else if (stores.isEmpty()) {
                ctx.console.println("No stores saved.")
            } else {
                ctx.console.printTable(
                    headers = listOf("Name", "URL"),
                    rows = stores.map { listOf(it.name, it.url) },
                )
            }
            0
        }
        "add" -> {
            val url = args.getOrNull(1)?.trim()
            if (url.isNullOrEmpty()) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND ext stores add <url>")
                return 2
            }
            val resolved = ctx.client.resolveInstallSource(url).getOrElse { err ->
                ctx.console.error("Failed to resolve store: ${err.message ?: err}")
                return 1
            }
            val store = (resolved as? EchoResolvedSource.Store)?.store
            if (store == null) {
                ctx.console.error("Doesn't look like a store URL: $url")
                return 1
            }
            ctx.client.saveExtensionStore(store)
            if (ctx.options.json) ctx.emitJsonOk("store_add", mapOf("name" to store.name, "url" to store.storeUrl))
            else ctx.console.println("Saved store '${store.name}' (${store.storeUrl}).")
            0
        }
        "remove", "rm" -> {
            val url = args.getOrNull(1)?.trim()
            if (url.isNullOrEmpty()) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND ext stores remove <url>")
                return 2
            }
            ctx.client.removeExtensionStore(url)
            if (ctx.options.json) ctx.emitJsonOk("store_remove", mapOf("url" to url))
            else ctx.console.println("Removed store $url.")
            0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND ext stores [list|add <url>|remove <url>]")
            2
        }
    }
}

private suspend fun cmdExtPermissions(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = findExtension(ctx, args.firstOrNull()) ?: return missingExt(ctx, args.firstOrNull())
    val action = args.getOrNull(1)?.lowercase()
    if (action == null || action == "show" || action == "list") {
        if (ctx.options.json) {
            ctx.console.println(CliOutputJson.encodeToString(ext.permissionPolicy))
        } else {
            val p = ext.permissionPolicy
            ctx.console.println("Permissions for ${ext.name} (${ext.id}):")
            ctx.console.println("  files: ${p.files}")
            ctx.console.println("  nativeDriver: ${p.nativeDriver}")
            ctx.console.println("  http default: ${p.http.isDefault}")
            ctx.console.println("  webView default: ${p.webView.isDefault}")
            ctx.console.println("  extensions default: ${p.extensions.isDefault}")
        }
        return 0
    }
    val usage = "Usage: $ECHO_CLI_COMMAND ext permissions <extId> [show|grant <files|nativeDriver>|revoke <files|nativeDriver>]"
    if (action != "grant" && action != "revoke") {
        ctx.console.error(usage)
        return 2
    }
    val permName = when (args.getOrNull(2)?.lowercase()) {
        "files" -> "files"
        "nativedriver" -> "nativeDriver"
        else -> {
            ctx.console.error(usage)
            return 2
        }
    }
    val granted = action == "grant"
    val nextPolicy = if (permName == "files") {
        ext.permissionPolicy.copy(files = granted)
    } else {
        ext.permissionPolicy.copy(nativeDriver = granted)
    }
    ctx.client.updatePermissionPolicy(ext.id, nextPolicy).onFailure { err ->
        ctx.console.error("Failed to update permission: ${err.message ?: err}")
        return 1
    }
    if (ctx.options.json) {
        ctx.emitJsonOk("permissions_update", mapOf("id" to ext.id, permName to granted))
    } else {
        ctx.console.println("Updated $permName=$granted for ${ext.id}.")
    }
    return 0
}

private suspend fun cmdExtSettings(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = findExtension(ctx, args.firstOrNull()) ?: return missingExt(ctx, args.firstOrNull())
    val action = args.getOrNull(1)?.lowercase() ?: "list"
    return when (action) {
        "list", "get" -> {
            printExtensionSettingsList(ctx, ext, key = args.getOrNull(2))
            0
        }
        "set" -> {
            val key = args.getOrNull(2)
            val value = args.getOrNull(3)
            if (key.isNullOrBlank() || value == null) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND ext settings <extId> set <key> <value>")
                return 2
            }
            ctx.client.updateSetting(ext.id, key, value).fold(
                onSuccess = {
                    if (ctx.options.json) ctx.emitJsonOk("ext_setting_set", mapOf("id" to ext.id, "key" to key, "value" to value))
                    else ctx.console.println("Set ${ext.id}.$key = $value")
                    0
                },
                onFailure = { err ->
                    ctx.console.error("Failed: ${err.message ?: err}")
                    1
                },
            )
        }
        "action" -> {
            val key = args.getOrNull(2)
            if (key.isNullOrBlank()) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND ext settings <extId> action <key>")
                return 2
            }
            ctx.client.invokeSettingAction(ext.id, key).fold(
                onSuccess = {
                    if (ctx.options.json) ctx.emitJsonOk("ext_setting_action", mapOf("id" to ext.id, "key" to key))
                    else ctx.console.println("Invoked action '$key' on ${ext.name}.")
                    0
                },
                onFailure = { err ->
                    ctx.console.error("Action failed: ${err.message ?: err}")
                    1
                },
            )
        }
        "export" -> {
            val raw = ctx.client.exportSettingsJson(ext.id)
            val outPath = args.getOrNull(2)
            if (outPath != null) {
                val written = coreWriteTextFileAtomic(outPath, raw, privateOwnerOnly = true)
                if (!written) {
                    ctx.console.error("Failed to write settings to $outPath.")
                    return 1
                }
                if (ctx.options.json) ctx.emitJsonOk("ext_settings_export", mapOf("id" to ext.id, "path" to outPath))
                else ctx.console.println("Exported settings to $outPath.")
            } else {
                ctx.console.println(raw)
            }
            0
        }
        "import" -> {
            val path = args.getOrNull(2)
            val content = path?.let(::coreReadTextFile)
            if (content == null) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND ext settings <extId> import <file.json>")
                return 2
            }
            ctx.client.importSettingsJson(ext.id, content).fold(
                onSuccess = { count ->
                    if (ctx.options.json) ctx.emitJsonOk("ext_settings_import", mapOf("id" to ext.id, "count" to count))
                    else ctx.console.println("Imported $count setting(s) into ${ext.name}.")
                    0
                },
                onFailure = { err ->
                    ctx.console.error("Import failed: ${err.message ?: err}")
                    1
                },
            )
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND ext settings <extId> [list|get <k>|set <k> <v>|action <k>|export|import <file>]")
            2
        }
    }
}

private fun printExtensionSettingsList(
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    key: String?,
) {
    if (key != null) {
        val rawValue = ext.settingsValues[key]
        if (ctx.options.json) {
            val payload = buildJsonObject {
                put("key", key)
                if (rawValue != null) put("value", rawValue) else put("value", JsonNull)
            }
            ctx.console.println(CliOutputJson.encodeToString(JsonObject.serializer(), payload))
            return
        }
        val display = rawValue
            ?: if (hasCustomSettingKey(ext.settingsSchema, key)) "[UI: ${EchoUiSurfaceId.setting(key)}]" else "(unset)"
        ctx.console.println("$key = $display")
        return
    }
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(ext.settingsValues))
        return
    }
    if (ext.settingsSchema.isEmpty()) {
        if (ext.settingsValues.isEmpty()) {
            ctx.console.println("No settings for ${ext.name}.")
        } else {
            ctx.console.printTable(
                headers = listOf("Key", "Value"),
                rows = ext.settingsValues.entries.map { [k, v] -> listOf(k, v) },
            )
        }
        return
    }
    val rows = mutableListOf<CliSettingSchemaRow>()
    val seenKeys = hashSetOf<String>()
    collectSettingSchemaRows(
        items = ext.settingsSchema,
        rootSchema = ext.settingsSchema,
        values = ext.settingsValues,
        path = emptyList(),
        out = rows,
        seenKeys = seenKeys,
    )
    for ([k, v] in ext.settingsValues) {
        if (k !in seenKeys) {
            rows += CliSettingSchemaRow(k, "Persisted", k, v)
        }
    }
    if (rows.isEmpty()) {
        ctx.console.println("No settings for ${ext.name}.")
        return
    }
    ctx.console.printTable(
        headers = listOf("Key", "Type", "Title", "Value"),
        rows = rows.map { listOf(it.key, it.type, it.title, it.value) },
    )
}

private data class CliSettingSchemaRow(
    val key: String,
    val type: String,
    val title: String,
    val value: String,
)

internal fun ManagedExtension.firstCustomSettingSurfaceId(): String? =
    findFirstCustomSettingKey(settingsSchema)?.let(EchoUiSurfaceId::setting)

internal fun ManagedExtension.hasCustomSettingsUi(): Boolean =
    findFirstCustomSettingKey(settingsSchema) != null

private fun findFirstCustomSettingKey(items: List<SettingSchemaItem>): String? {
    for (item in items) {
        when (item) {
            is SettingSchemaItem.Custom -> return item.key
            is SettingSchemaItem.Category -> findFirstCustomSettingKey(item.items)?.let { return it }
            is SettingSchemaItem.Page -> findFirstCustomSettingKey(item.items)?.let { return it }
            is SettingSchemaItem.Switch,
            is SettingSchemaItem.Text,
            is SettingSchemaItem.Slider,
            is SettingSchemaItem.Choice,
            is SettingSchemaItem.MultiChoice,
            is SettingSchemaItem.ExtensionPicker,
            is SettingSchemaItem.Action,
            -> Unit
        }
    }
    return null
}

private fun hasCustomSettingKey(items: List<SettingSchemaItem>, key: String): Boolean {
    for (item in items) {
        when (item) {
            is SettingSchemaItem.Custom -> if (item.key == key) return true
            is SettingSchemaItem.Category -> if (hasCustomSettingKey(item.items, key)) return true
            is SettingSchemaItem.Page -> if (hasCustomSettingKey(item.items, key)) return true
            is SettingSchemaItem.Switch,
            is SettingSchemaItem.Text,
            is SettingSchemaItem.Slider,
            is SettingSchemaItem.Choice,
            is SettingSchemaItem.MultiChoice,
            is SettingSchemaItem.ExtensionPicker,
            is SettingSchemaItem.Action,
            -> Unit
        }
    }
    return false
}

private fun collectSettingSchemaRows(
    items: List<SettingSchemaItem>,
    rootSchema: List<SettingSchemaItem>,
    values: Map<String, String>,
    path: List<String>,
    out: MutableList<CliSettingSchemaRow>,
    seenKeys: MutableSet<String>,
) {
    for (item in items) {
        if (!item.isVisible(values, rootSchema)) {
            markSchemaKeysSeen(item, seenKeys)
            continue
        }
        when (item) {
            is SettingSchemaItem.Category -> {
                val nextPath = (path + item.title).filter(String::isNotBlank)
                collectSettingSchemaRows(item.items, rootSchema, values, nextPath, out, seenKeys)
            }
            is SettingSchemaItem.Page -> {
                val pagePath = (path + item.title).filter(String::isNotBlank)
                if (item.items.isEmpty()) {
                    seenKeys += item.key
                    out += CliSettingSchemaRow(item.key, "Page", pagePath.joinToString(" > "), "(empty)")
                } else {
                    collectSettingSchemaRows(item.items, rootSchema, values, pagePath, out, seenKeys)
                }
            }
            is SettingSchemaItem.Custom -> {
                seenKeys += item.key
                val label = (path + item.title.ifBlank { item.key }).joinToString(" > ")
                out += CliSettingSchemaRow(item.key, "Custom UI", label, "[UI: ${EchoUiSurfaceId.setting(item.key)}]")
            }
            else -> {
                seenKeys += item.key
                val label = (path + item.title).filter(String::isNotBlank).joinToString(" > ")
                out += formatLeafSettingRow(item, values, label)
            }
        }
    }
}

private fun markSchemaKeysSeen(
    item: SettingSchemaItem,
    seenKeys: MutableSet<String>,
) {
    when (item) {
        is SettingSchemaItem.Category -> item.items.forEach { markSchemaKeysSeen(it, seenKeys) }
        is SettingSchemaItem.Page -> item.items.forEach { markSchemaKeysSeen(it, seenKeys) }
        is SettingSchemaItem.Switch,
        is SettingSchemaItem.Text,
        is SettingSchemaItem.Slider,
        is SettingSchemaItem.Choice,
        is SettingSchemaItem.MultiChoice,
        is SettingSchemaItem.ExtensionPicker,
        is SettingSchemaItem.Action,
        is SettingSchemaItem.Custom,
        -> seenKeys += item.key
    }
}

private fun formatLeafSettingRow(
    item: SettingSchemaItem,
    values: Map<String, String>,
    label: String,
): CliSettingSchemaRow {
    val raw = values[item.key]
    return when (item) {
        is SettingSchemaItem.Switch ->
            CliSettingSchemaRow(item.key, "Switch", label, raw ?: "${item.default} (default)")
        is SettingSchemaItem.Text -> {
            val display = when {
                item.secret && !raw.isNullOrEmpty() -> "••••••"
                raw != null -> raw
                item.default.isNotEmpty() -> "${item.default} (default)"
                else -> "(empty)"
            }
            CliSettingSchemaRow(item.key, "Text", label, display)
        }
        is SettingSchemaItem.Slider ->
            CliSettingSchemaRow(item.key, "Slider", label, raw ?: "${item.default} (default)")
        is SettingSchemaItem.Choice ->
            CliSettingSchemaRow(item.key, "Choice", label, raw ?: "${item.default} (default)")
        is SettingSchemaItem.MultiChoice -> {
            val fallback = item.default.joinToString(",").ifEmpty { "(none)" }
            CliSettingSchemaRow(item.key, "MultiChoice", label, raw ?: "$fallback (default)")
        }
        is SettingSchemaItem.ExtensionPicker -> {
            val fallback = item.default.joinToString(",").ifEmpty { "(none)" }
            CliSettingSchemaRow(item.key, "Extensions", label, raw ?: "$fallback (default)")
        }
        is SettingSchemaItem.Action ->
            CliSettingSchemaRow(item.key, "Action", label, "(action)")
        is SettingSchemaItem.Category,
        is SettingSchemaItem.Page,
        is SettingSchemaItem.Custom,
        -> CliSettingSchemaRow(item.key, "Setting", label, raw ?: "(unset)")
    }
}

private fun cmdExtUi(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = findExtension(ctx, args.firstOrNull()) ?: return missingExt(ctx, args.firstOrNull())
    val surfaceId = args.getOrNull(1)?.takeIf(String::isNotBlank)
        ?: ext.firstCustomSettingSurfaceId()
    if (surfaceId == null) {
        ctx.console.error("${ext.name} has no default UI surface. Pass a surfaceId (e.g. setting:<key>).")
        return 1
    }
    val opened = CliComposeBridge.openDeclarativeUiWindowOnMainThread(
        extension = ext,
        surfaceId = surfaceId,
        ctx = ctx,
        title = "${ext.name} - $surfaceId",
    )
    return if (opened) 0 else 1
}

private suspend fun cmdExtInvokePluginCommand(
    ctx: CliRuntimeContext,
    extQuery: String,
    rest: List<String>,
): Int {
    val ext = findExtension(ctx, extQuery) ?: return missingExt(ctx, extQuery)
    val cmdName = rest.firstOrNull()?.trim()
    if (cmdName.isNullOrEmpty() || cmdName == "-h" || cmdName == "--help" || cmdName == "help") {
        printExtensionCliHelp(ctx, ext)
        return 0
    }
    val spec = ext.cliCommands.firstOrNull {
        it.name.equals(cmdName, ignoreCase = true) ||
            it.aliases.any { a -> a.equals(cmdName, ignoreCase = true) }
    }
    val input = parseCliCommandInput(cmdName, rest.drop(1), spec)
    val session = ConsoleEchoCliSession(ctx.console, suppressStdout = ctx.options.json)
    val result = runCatchingNonCancellation {
        ctx.client.invokeExtensionCliCommand(ext.id, input, session)
    }.getOrElse { err ->
        ctx.console.error("Command failed: ${err.message ?: err}")
        return 1
    }
    if (ctx.options.json) {
        ctx.console.println(result.dataJson ?: CliOutputJson.encodeToString(result))
    } else if (!result.message.isNullOrBlank()) {
        if (result.exitCode == 0) ctx.console.println(result.message!!) else ctx.console.error(result.message!!)
    }
    return result.exitCode
}

private fun printExtensionCliHelp(ctx: CliRuntimeContext, ext: ManagedExtension) {
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(ext.cliCommands))
        return
    }
    if (ext.cliCommands.isEmpty()) {
        ctx.console.println("${ext.name} has no custom CLI commands.")
        return
    }
    ctx.console.println(ctx.console.styled("${ext.name} (${ext.id}) CLI commands:", TuiStyle(fg = TuiColor.Cyan, bold = true)))
    for (cmd in ext.cliCommands) {
        val aliasText = if (cmd.aliases.isNotEmpty()) " (${cmd.aliases.joinToString(", ")})" else ""
        val argText = cmd.args.joinToString(" ") { if (it.required) "<${it.name}>" else "[${it.name}]" }
        ctx.console.println("  ${cmd.name}$aliasText ${argText.trim()}  - ${cmd.description}".trimEnd())
        for (opt in cmd.options) {
            val shortPart = opt.shortName?.let { "-$it, " }.orEmpty()
            val valuePart = if (opt.isFlag) "" else " <value>"
            ctx.console.println("      $shortPart--${opt.name}$valuePart  ${opt.description}")
        }
    }
}

// ---- `auth` ----

private suspend fun cmdAuth(ctx: CliRuntimeContext, args: List<String>): Int {
    val sub = args.firstOrNull()?.lowercase() ?: "status"
    val rest = args.drop(1)
    return when (sub) {
        "status" -> cmdAuthStatus(ctx, rest.firstOrNull())
        "login" -> cmdAuthLogin(ctx, rest)
        "switch" -> cmdAuthSwitch(ctx, rest)
        "logout" -> cmdAuthLogout(ctx, rest)
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND auth [status [extId]|login <extId> [method]|switch <extId> <accountId>|logout <extId> [accountId]]")
            2
        }
    }
}

private suspend fun cmdAuthStatus(ctx: CliRuntimeContext, extId: String?): Int {
    ctx.refreshStatusFromCore()
    val targets = if (extId != null) {
        listOfNotNull(findExtension(ctx, extId))
    } else {
        ctx.extensions.extensions.filter { it.supportsLogin }
    }
    if (ctx.options.json) {
        val output = targets.map { ext ->
            CliAuthStatusOutput(
                extensionId = ext.id,
                extensionName = ext.name,
                activeAccountId = ext.activeAccount?.id,
                activeAccountName = ext.activeAccount?.name,
                accountCount = ext.accounts.size,
                methods = ext.authMethods.map { it.id },
            )
        }
        ctx.console.println(CliOutputJson.encodeToString(output))
        return 0
    }
    if (targets.isEmpty()) {
        ctx.console.println("No extensions with login here.")
        return 0
    }
    ctx.console.printTable(
        headers = listOf("Extension", "Active Account", "Accounts", "Methods"),
        rows = targets.map { ext ->
            listOf(
                ext.id,
                ext.activeAccount?.let { "${it.name} [${it.id}]" } ?: "(signed out)",
                ext.accounts.size.toString(),
                ext.authMethods.joinToString(", ") { it.id }.ifBlank { "-" },
            )
        },
    )
    return 0
}

private suspend fun cmdAuthLogin(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = findExtension(ctx, args.firstOrNull()) ?: return missingExt(ctx, args.firstOrNull())
    val methods = ext.authMethods
    if (methods.isEmpty()) {
        ctx.console.error("${ext.name} doesn't have login.")
        return 1
    }
    val chosen = args.getOrNull(1)?.let { id ->
        methods.firstOrNull { it.id.equals(id, ignoreCase = true) || it.label.equals(id, ignoreCase = true) }
    } ?: if (methods.size == 1) {
        methods.first()
    } else {
        val pickedId = ctx.console.choose(
            "Sign in to ${ext.name}",
            methods.map { CliChoice(it.id, it.label) },
        ) ?: return 1
        methods.first { it.id == pickedId }
    }

    return when (chosen) {
        is AuthMethodSpec.FormLogin -> runFormLoginCli(ctx, ext, chosen)
        is AuthMethodSpec.WebLogin -> runWebLoginCli(ctx, ext, chosen)
        is AuthMethodSpec.Custom -> runDeclarativeLoginCli(ctx, ext, chosen)
    }
}

private suspend fun runWebLoginCli(
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    method: AuthMethodSpec.WebLogin,
): Int {
    if (!CliComposeBridge.hasDisplay()) {
        ctx.console.error("Need a display for browser login (${method.label}).")
        return 1
    }
    if (!ctx.options.json) {
        ctx.console.println("Opening WebView login for ${ext.name}…")
    }
    return ctx.client.completeWebLogin(ext.id, method).fold(
        onSuccess = { auth ->
            emitAuthLoginResult(ctx, ext, method.id, auth.accounts.map { it.name })
            0
        },
        onFailure = { err ->
            ctx.console.error("Web login failed: ${err.message ?: err}")
            1
        },
    )
}

private fun runDeclarativeLoginCli(
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    method: AuthMethodSpec.Custom,
): Int {
    val opened = CliComposeBridge.openDeclarativeUiWindowOnMainThread(
        extension = ext,
        surfaceId = EchoUiSurfaceId.auth(method.id),
        ctx = ctx,
        title = "${ext.name} - ${method.label}",
    )
    if (!opened) return 1
    if (ctx.options.json) {
        ctx.emitJsonOk(
            action = "auth_login",
            fields = mapOf("extensionId" to ext.id, "methodId" to method.id),
        )
    }
    return 0
}

private suspend fun runFormLoginCli(
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    method: AuthMethodSpec.FormLogin,
): Int {
    val values = linkedMapOf<String, String>()
    for (field in method.fields) {
        val secret = field.type == FormField.FieldType.Password
        val entered = ctx.console.prompt(
            label = field.label,
            default = field.default.takeIf(String::isNotEmpty),
            secret = secret,
        ) ?: return 1
        if (field.required && entered.isBlank()) {
            ctx.console.error("Field '${field.label}' is required.")
            return 2
        }
        values[field.key] = entered
    }
    return ctx.client.submitFormLogin(ext.id, method.id, values).fold(
        onSuccess = { auth ->
            emitAuthLoginResult(ctx, ext, method.id, auth.accounts.map { it.name })
            0
        },
        onFailure = { err ->
            ctx.console.error("Login failed: ${err.message ?: err}")
            1
        },
    )
}

private fun emitAuthLoginResult(
    ctx: CliRuntimeContext,
    ext: ManagedExtension,
    methodId: String,
    accountNames: List<String>,
) {
    if (ctx.options.json) {
        ctx.emitJsonOk(
            action = "auth_login",
            fields = mapOf(
                "extensionId" to ext.id,
                "methodId" to methodId,
                "accountCount" to accountNames.size,
                "accounts" to accountNames.joinToString(", "),
            ),
        )
    } else {
        ctx.console.println("Signed in to ${ext.name}: ${accountNames.joinToString()}")
    }
}

private suspend fun cmdAuthSwitch(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = findExtension(ctx, args.firstOrNull()) ?: return missingExt(ctx, args.firstOrNull())
    val accountId = args.getOrNull(1)?.takeIf(String::isNotBlank)
    return ctx.client.selectAccount(ext.id, accountId).fold(
        onSuccess = {
            if (ctx.options.json) ctx.emitJsonOk("auth_switch", mapOf("extensionId" to ext.id, "accountId" to accountId))
            else ctx.console.println("Switched account for ${ext.name} to ${accountId ?: "none"}.")
            0
        },
        onFailure = { err ->
            ctx.console.error("Switch failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdAuthLogout(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = findExtension(ctx, args.firstOrNull()) ?: return missingExt(ctx, args.firstOrNull())
    val accountId = args.getOrNull(1)?.takeIf(String::isNotBlank) ?: ext.activeAccountId
    if (accountId == null) {
        ctx.console.error("No active account for ${ext.name}.")
        return 1
    }
    return ctx.client.signOutAccount(ext.id, accountId).fold(
        onSuccess = {
            if (ctx.options.json) ctx.emitJsonOk("auth_logout", mapOf("extensionId" to ext.id, "accountId" to accountId))
            else ctx.console.println("Signed out account '$accountId' from ${ext.name}.")
            0
        },
        onFailure = { err ->
            ctx.console.error("Sign-out failed: ${err.message ?: err}")
            1
        },
    )
}

// ---- `settings`, `audio-outputs`, `daemon` ----

private suspend fun cmdSettings(ctx: CliRuntimeContext, args: List<String>): Int {
    val current = ctx.client.getAppSettings()
    val sub = args.firstOrNull()?.lowercase() ?: "list"
    return when (sub) {
        "list", "get" -> {
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(current))
            } else {
                ctx.console.printTable(
                    headers = listOf("Setting", "Value"),
                    rows = listOf(
                        listOf("streamQuality", current.streamQuality.name),
                        listOf("autoStartRadio", current.autoStartRadio.toString()),
                        listOf("autoSkipUnplayableTracks", current.autoSkipUnplayableTracks.toString()),
                        listOf("keepPlayerQueue", current.keepPlayerQueue.toString()),
                        listOf("audioFadeSeconds", current.audioFadeSeconds.toString()),
                        listOf("replayGainMode", current.replayGainMode.name),
                        listOf("replayGainPreventClipping", current.replayGainPreventClipping.toString()),
                        listOf("themeMode", current.themeMode.name),
                        listOf("systemTrayEnabled", current.systemTrayEnabled.toString()),
                        listOf("trayIconColor", current.trayIconColor.name),
                        listOf("nativeTitleBar", current.nativeTitleBar.toString()),
                        listOf("preferredPlayerExtensionId", current.preferredPlayerExtensionId ?: "(auto)"),
                    ),
                )
            }
            0
        }
        "set" -> {
            val key = args.getOrNull(1)
            val rawVal = args.getOrNull(2)
            if (key.isNullOrBlank() || rawVal == null) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND settings set <key> <value>")
                return 2
            }
            val updated = applyAppSettingUpdate(current, key, rawVal)
            if (updated == null) {
                ctx.console.error("Bad setting or value: $key=$rawVal")
                return 2
            }
            ctx.client.updateAppSettings(updated)
            if (ctx.options.json) ctx.emitJsonOk("settings_set", mapOf("key" to key, "value" to rawVal))
            else ctx.console.println("Updated $key = $rawVal")
            0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND settings [list|set <key> <value>]")
            2
        }
    }
}

private fun applyAppSettingUpdate(s: AppSettingsSnapshot, key: String, v: String): AppSettingsSnapshot? = when (key) {
    "streamQuality" -> StreamQualityPreference.entries.firstOrNull { it.name.equals(v, ignoreCase = true) }?.let { s.copy(streamQuality = it) }
    "autoStartRadio" -> v.toBooleanStrictOrNull()?.let { s.copy(autoStartRadio = it) }
    "autoSkipUnplayableTracks" -> v.toBooleanStrictOrNull()?.let { s.copy(autoSkipUnplayableTracks = it) }
    "keepPlayerQueue" -> v.toBooleanStrictOrNull()?.let { s.copy(keepPlayerQueue = it) }
    "audioFadeSeconds" -> v.toIntOrNull()?.let { s.copy(audioFadeSeconds = it).sanitized() }
    "replayGainMode" -> ReplayGainMode.entries.firstOrNull { it.name.equals(v, ignoreCase = true) }?.let { s.copy(replayGainMode = it) }
    "replayGainPreventClipping" -> v.toBooleanStrictOrNull()?.let { s.copy(replayGainPreventClipping = it) }
    "themeMode" -> AppThemeMode.entries.firstOrNull { it.name.equals(v, ignoreCase = true) }?.let { s.copy(themeMode = it) }
    "systemTrayEnabled" -> v.toBooleanStrictOrNull()?.let { s.copy(systemTrayEnabled = it) }
    "trayIconColor" -> TrayIconColor.entries.firstOrNull { it.name.equals(v, ignoreCase = true) }?.let { s.copy(trayIconColor = it) }
    "nativeTitleBar" -> v.toBooleanStrictOrNull()?.let { s.copy(nativeTitleBar = it) }
    "preferredPlayerExtensionId" -> s.copy(preferredPlayerExtensionId = v.takeIf { it.isNotBlank() && it != "auto" && it != "none" })
    else -> null
}

private suspend fun cmdAudioOutputs(ctx: CliRuntimeContext, args: List<String>): Int {
    val sub = args.firstOrNull()?.lowercase() ?: "list"
    return when (sub) {
        "list", "ls" -> {
            val res = ctx.client.listAudioOutputs()
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(res))
            } else if (res.outputs.isEmpty()) {
                ctx.console.println("No audio outputs found.")
            } else {
                ctx.console.printTable(
                    headers = listOf("Active", "ID", "Name", "Default"),
                    rows = res.outputs.map { dev ->
                        val active = if (res.selectedId == dev.id || (res.selectedId == null && dev.isDefault)) "*" else ""
                        listOf(active, dev.id, dev.name, if (dev.isDefault) "yes" else "")
                    },
                )
            }
            0
        }
        "select", "set" -> {
            val target = args.getOrNull(1)?.trim()
            val id = if (target == null || target.equals("default", ignoreCase = true) || target.equals("auto", ignoreCase = true)) {
                null
            } else {
                target
            }
            ctx.client.selectAudioOutput(id)
            if (ctx.options.json) ctx.emitJsonOk("audio_output_select", mapOf("id" to (id ?: "default")))
            else ctx.console.println("Selected audio output: ${id ?: "system default"}")
            0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND audio-outputs [list|select <id|default>]")
            2
        }
    }
}

private suspend fun cmdDaemon(ctx: CliRuntimeContext, args: List<String>): Int {
    val sub = args.firstOrNull()?.lowercase() ?: "status"
    return when (sub) {
        "status" -> {
            val st = ctx.client.getRuntimeStatus()
            val out = CliDaemonStatusOutput(
                pid = st.pid,
                traySupported = st.traySupported,
                trayActive = st.trayActive,
                uiAttached = st.uiAttached,
                cliClients = st.cliClients,
                extensionsLoaded = st.extensions.extensions.size,
            )
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(out))
            } else {
                ctx.console.println("echo-core PID:  ${out.pid}")
                ctx.console.println("Tray:           ${if (out.trayActive) "active" else "inactive"} (supported=${out.traySupported})")
                ctx.console.println("UI attached:    ${out.uiAttached}")
                ctx.console.println("CLI clients:    ${out.cliClients}")
                ctx.console.println("Extensions:     ${out.extensionsLoaded}")
            }
            0
        }
        "tray" -> {
            val want = when (args.getOrNull(1)?.lowercase()) {
                "on", "true", "1" -> true
                "off", "false", "0" -> false
                else -> {
                    ctx.console.error("Usage: $ECHO_CLI_COMMAND daemon tray <on|off>")
                    return 2
                }
            }
            val active = ctx.client.setTrayEnabled(want)
            ctx.trayActive = active
            ctx.explicitTrayOverride = want
            ctx.keepCoreRunningOnExit = true
            if (ctx.options.json) ctx.emitJsonOk("daemon_tray", mapOf("trayActive" to active))
            else ctx.console.println("Tray active: $active")
            0
        }
        "quit", "stop", "shutdown" -> {
            ctx.keepCoreRunningOnExit = false
            ctx.client.shutdownCoreAndClose()
            if (ctx.options.json) ctx.emitJsonOk("daemon_quit")
            else ctx.console.println("Stopped echo-core.")
            0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND daemon [status|tray <on|off>|quit]")
            2
        }
    }
}

private fun findExtension(ctx: CliRuntimeContext, query: String?): ManagedExtension? {
    val clean = query?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return ctx.extensions.extensions.firstOrNull { it.id == clean }
        ?: ctx.extensions.extensions.firstOrNull { it.packageId == clean }
        ?: ctx.extensions.extensions.firstOrNull { it.name.equals(clean, ignoreCase = true) }
}

private fun missingExt(ctx: CliRuntimeContext, query: String?): Int {
    val label = query?.takeIf(String::isNotBlank) ?: "(missing)"
    ctx.console.error("No extension found for '$label'.")
    return 1
}

internal fun formatExtLoadState(state: ExtensionLoadState): String = when (state) {
    ExtensionLoadState.Unloaded -> "Unloaded"
    ExtensionLoadState.Loading -> "Loading"
    ExtensionLoadState.Loaded -> "Loaded"
    ExtensionLoadState.Disabled -> "Disabled"
    is ExtensionLoadState.Error -> "Error(${state.message})"
}
