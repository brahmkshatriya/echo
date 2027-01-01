package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CardColors
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionLoadState
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.errors.AppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.LocalAppErrorReporter
import dev.brahmkshatriya.echo.app.ui.errors.formatExtensionSubtitle
import dev.brahmkshatriya.echo.app.ui.errors.report
import dev.brahmkshatriya.echo.dsl.EchoSettingCodec
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.filterVisible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Single source of truth for rendering and interacting with a [ManagedExtension]'s settings,
 * shared by both [ExtensionDetailPage] and inline settings hosts (such as Player Settings).
 */
@Stable
internal class ExtensionSettingsHostState(
    val extensionComponent: ExtensionComponent,
    private val scope: CoroutineScope,
) {
    var activeTextSetting by mutableStateOf<SettingSchemaItem.Text?>(null)
    var activeChoiceSetting by mutableStateOf<SettingSchemaItem.Choice?>(null)
    var activeMultiChoiceSetting by mutableStateOf<SettingSchemaItem.MultiChoice?>(null)
    var activeExtensionPickerSetting by mutableStateOf<SettingSchemaItem.ExtensionPicker?>(null)
    var runningActionKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    fun clearActiveModals() {
        activeTextSetting = null
        activeChoiceSetting = null
        activeMultiChoiceSetting = null
        activeExtensionPickerSetting = null
    }

    fun updateSetting(
        extensionId: String,
        key: String,
        encodedValue: String,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            extensionComponent.updateSetting(extensionId, key, encodedValue)
                .onFailure { onError(it.message ?: "Failed to save setting") }
        }
    }

    fun invokeSettingAction(
        extension: ManagedExtension,
        item: SettingSchemaItem.Action,
        onMessage: (String) -> Unit,
        errorReporter: AppErrorReporter?,
    ) {
        val actionId = "${extension.id}:${item.key}"
        if (actionId in runningActionKeys) return
        runningActionKeys += actionId
        scope.launch {
            try {
                val result = extensionComponent.invokeSettingAction(extension.id, item.key)
                val err = result.exceptionOrNull()
                if (err == null) {
                    if (!result.getOrDefault(false)) {
                        onMessage("${item.title} completed")
                    }
                } else {
                    reportActionError(extension, item, err, onMessage, errorReporter)
                }
            } finally {
                runningActionKeys -= actionId
            }
        }
    }

    private fun reportActionError(
        extension: ManagedExtension,
        item: SettingSchemaItem.Action,
        err: Throwable,
        onMessage: (String) -> Unit,
        errorReporter: AppErrorReporter?,
    ) {
        val fallback = "Failed to run ${item.title}"
        errorReporter?.report(
            error = err,
            fallbackMessage = fallback,
            header = "Extension Error",
            extensionId = extension.id,
            subtitle = formatExtensionSubtitle(extension),
            onRetry = { invokeSettingAction(extension, item, onMessage, errorReporter) },
        ) ?: onMessage(err.message ?: fallback)
    }
}

@Composable
internal fun rememberExtensionSettingsHostState(
    extensionComponent: ExtensionComponent,
): ExtensionSettingsHostState {
    val scope = rememberCoroutineScope()
    return remember(extensionComponent, scope) {
        ExtensionSettingsHostState(extensionComponent, scope)
    }
}

internal fun LazyListScope.inlineExtensionSettingsSections(
    listState: LazyListState,
    cardColors: CardColors,
    extension: ManagedExtension,
    hostState: ExtensionSettingsHostState,
    keyPrefix: String,
    onMessage: (String) -> Unit,
) {
    extensionSettingsSections(
        listState = listState,
        cardColors = cardColors,
        extension = extension,
        hostState = hostState,
        keyPrefix = keyPrefix,
        itemKeyPrefix = "$keyPrefix-${extension.id}-setting-",
        defaultSectionTitle = "${extension.name} settings",
        animateItems = false,
        onMessage = onMessage,
    )
}

internal fun LazyListScope.extensionSettingsSections(
    listState: LazyListState,
    cardColors: CardColors,
    extension: ManagedExtension,
    hostState: ExtensionSettingsHostState,
    keyPrefix: String,
    itemKeyPrefix: String = "$keyPrefix-${extension.id}-setting-",
    defaultSectionTitle: String = "${extension.name} settings",
    sections: List<SettingsSectionGroup>? = null,
    pageKeyPath: List<String> = emptyList(),
    firstSectionTopSpace: Boolean = true,
    animateItems: Boolean = false,
    onMessage: (String) -> Unit,
) {
    val resolvedSections = sections ?: partitionSettingsSchema(
        schema = extension.settingsSchema.filterVisible(extension.settingsValues),
        defaultTitle = defaultSectionTitle,
    )
    val includeCustomBlocks = extension.enabled && extension.isLoaded
    val seenItemKeys = hashMapOf<String, Int>()
    var emittedAnySection = false

    resolvedSections.forEachIndexed { sectionIndex, section ->
        val runs = splitSettingsRenderRuns(section.items, includeCustom = includeCustomBlocks)
        if (runs.isEmpty()) return@forEachIndexed
        if (emittedAnySection || firstSectionTopSpace) {
            item(key = "$keyPrefix-spacer-$sectionIndex", contentType = "spacer") {
                val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
                Spacer(animModifier.height(12.dp))
            }
        }
        emittedAnySection = true
        if (section.title.isNotBlank()) {
            val headerKey = "$keyPrefix-header-$sectionIndex"
            item(key = headerKey, contentType = "section-header") {
                val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
                ExtensionSettingsSectionHeader(
                    listState = listState,
                    key = headerKey,
                    title = section.title,
                    summary = section.summary,
                    modifier = animModifier,
                )
            }
        }
        runs.forEachIndexed { runIndex, run ->
            if (runIndex > 0) {
                item(key = "$keyPrefix-run-gap-$sectionIndex-$runIndex", contentType = "spacer") {
                    val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
                    Spacer(animModifier.height(10.dp))
                }
            }
            when (run) {
                is SettingsRenderRun.StandardRows -> {
                    extensionSettingsGroup(
                        listState = listState,
                        cardColors = cardColors,
                        extension = extension,
                        items = run.items,
                        hostState = hostState,
                        itemKeyPrefix = itemKeyPrefix,
                        pageKeyPath = pageKeyPath,
                        seenItemKeys = seenItemKeys,
                        animateItems = animateItems,
                        onMessage = onMessage,
                    )
                }

                is SettingsRenderRun.CustomBlock -> {
                    val showInlineTitle = !(section.items.size == 1 && section.title == run.item.title)
                    extensionCustomSettingItem(
                        listState = listState,
                        extension = extension,
                        item = run.item,
                        hostState = hostState,
                        itemKeyPrefix = itemKeyPrefix,
                        seenItemKeys = seenItemKeys,
                        showInlineTitle = showInlineTitle,
                        animateItems = animateItems,
                        onMessage = onMessage,
                    )
                }
            }
        }
    }
}

private sealed interface SettingsRenderRun {
    data class StandardRows(val items: List<SettingSchemaItem>) : SettingsRenderRun
    data class CustomBlock(val item: SettingSchemaItem.Custom) : SettingsRenderRun
}

private fun splitSettingsRenderRuns(
    items: List<SettingSchemaItem>,
    includeCustom: Boolean,
): List<SettingsRenderRun> {
    val runs = mutableListOf<SettingsRenderRun>()
    val pendingRows = mutableListOf<SettingSchemaItem>()

    fun flushRows() {
        if (pendingRows.isNotEmpty()) {
            runs += SettingsRenderRun.StandardRows(pendingRows.toList())
            pendingRows.clear()
        }
    }

    for (item in items) {
        when (item) {
            is SettingSchemaItem.Custom -> {
                if (includeCustom) {
                    flushRows()
                    runs += SettingsRenderRun.CustomBlock(item)
                }
            }
            is SettingSchemaItem.Category -> Unit
            else -> pendingRows += item
        }
    }
    flushRows()
    return runs
}

private fun allocateSettingItemKey(
    itemKeyPrefix: String,
    key: String,
    seenItemKeys: MutableMap<String, Int>,
): String {
    val seen = seenItemKeys[key] ?: 0
    seenItemKeys[key] = seen + 1
    return if (seen == 0) "$itemKeyPrefix$key" else "$itemKeyPrefix$key#dup$seen"
}

private fun LazyListScope.extensionCustomSettingItem(
    listState: LazyListState,
    extension: ManagedExtension,
    item: SettingSchemaItem.Custom,
    hostState: ExtensionSettingsHostState,
    itemKeyPrefix: String,
    seenItemKeys: MutableMap<String, Int>,
    showInlineTitle: Boolean,
    animateItems: Boolean,
    onMessage: (String) -> Unit,
) {
    val itemKey = allocateSettingItemKey(itemKeyPrefix, item.key, seenItemKeys)
    item(key = itemKey, contentType = "setting-Custom") {
        val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(animModifier)
                .padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = itemKey,
                    clipAfterContentPadding = true,
                ),
        ) {
            if (showInlineTitle && item.title.isNotBlank()) {
                ExtensionCustomSettingHeading(
                    title = item.title,
                    summary = item.summary,
                )
            }
            ExtensionDeclarativeUiSection(
                extension = extension,
                surfaceId = EchoUiSurfaceId.setting(item.key),
                extensionComponent = hostState.extensionComponent,
                onMessage = onMessage,
                showErrorState = true,
            )
        }
    }
}

@Composable
private fun ExtensionCustomSettingHeading(
    title: String,
    summary: String?,
) {
    Text(
        text = title,
        style = typography.titleSmall,
        color = colorScheme.onSurface,
        modifier = Modifier.padding(
            start = 8.dp,
            end = 8.dp,
            bottom = if (summary.isNullOrBlank()) 6.dp else 2.dp,
        ),
    )
    summary?.takeIf(String::isNotBlank)?.let { subtitle ->
        Text(
            text = subtitle,
            style = typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
        )
    }
}

@Composable
private fun ExtensionSettingsSectionHeader(
    listState: LazyListState,
    key: String,
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.stickyHeaderEdgeMask(
            state = listState,
            key = key,
            clipAfterContentPadding = true,
        ),
    ) {
        EchoSectionHeader(title = title)
        summary?.takeIf { it.isNotBlank() }?.let { subtitle ->
            Text(
                text = subtitle,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            )
        }
    }
}

private fun LazyListScope.extensionSettingsGroup(
    listState: LazyListState,
    cardColors: CardColors,
    extension: ManagedExtension,
    items: List<SettingSchemaItem>,
    hostState: ExtensionSettingsHostState,
    itemKeyPrefix: String,
    pageKeyPath: List<String>,
    seenItemKeys: MutableMap<String, Int>,
    animateItems: Boolean,
    onMessage: (String) -> Unit,
) {
    val interactive = extension.enabled && extension.state is ExtensionLoadState.Loaded
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        animateItems = animateItems,
    ) {
        items.forEach { item ->
            val cardKey = allocateSettingItemKey(itemKeyPrefix, item.key, seenItemKeys)
            card(
                key = cardKey,
                contentType = "setting-${item::class.simpleName}",
                colors = cardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                ExtensionSchemaSettingRow(
                    extension = extension,
                    item = item,
                    interactive = interactive,
                    pageKeyPath = pageKeyPath,
                    hostState = hostState,
                    onMessage = onMessage,
                )
            }
        }
    }
}

@Composable
private fun ExtensionSchemaSettingRow(
    extension: ManagedExtension,
    item: SettingSchemaItem,
    interactive: Boolean,
    pageKeyPath: List<String>,
    hostState: ExtensionSettingsHostState,
    onMessage: (String) -> Unit,
) {
    when (item) {
        is SettingSchemaItem.Switch -> {
            val checked = extension.settingsValues[item.key]
                ?.let(EchoSettingCodec::decodeBoolean)
                ?: item.default
            SwitchSettingRow(
                item = item,
                checked = checked,
                enabled = interactive,
                onCheckedChange = { next ->
                    hostState.updateSetting(
                        extensionId = extension.id,
                        key = item.key,
                        encodedValue = EchoSettingCodec.encodeBoolean(next),
                        onError = onMessage,
                    )
                },
            )
        }

        is SettingSchemaItem.Text -> {
            val value = extension.settingsValues[item.key]
                ?.let(EchoSettingCodec::decodeString)
                ?: item.default
            TextSettingRow(
                item = item,
                value = value,
                enabled = interactive,
                onClick = { hostState.activeTextSetting = item },
            )
        }

        is SettingSchemaItem.Slider -> {
            val safeMax = item.max.coerceAtLeast(item.min)
            val value = extension.settingsValues[item.key]
                ?.let(EchoSettingCodec::decodeInt)
                ?: item.default
            SliderSettingRow(
                item = item,
                value = value.coerceIn(item.min, safeMax),
                enabled = interactive,
                onCommit = { next ->
                    hostState.updateSetting(
                        extensionId = extension.id,
                        key = item.key,
                        encodedValue = EchoSettingCodec.encodeInt(next),
                        onError = onMessage,
                    )
                },
            )
        }

        is SettingSchemaItem.Choice -> {
            val value = extension.settingsValues[item.key]
                ?.let(EchoSettingCodec::decodeString)
                ?: item.default
            ChoiceSettingRow(
                item = item,
                selectedValue = value,
                enabled = interactive,
                onClick = { hostState.activeChoiceSetting = item },
            )
        }

        is SettingSchemaItem.MultiChoice -> {
            val values = decodeMultiChoiceValue(extension.settingsValues[item.key], item.default)
            MultiChoiceSettingRow(
                item = item,
                selectedValues = values,
                enabled = interactive,
                onClick = { hostState.activeMultiChoiceSetting = item },
            )
        }

        is SettingSchemaItem.ExtensionPicker -> {
            val values = decodeMultiChoiceValue(extension.settingsValues[item.key], item.default)
            val candidates = resolveExtensionPickerOptions(
                item = item,
                selfExtensionId = extension.id,
                allExtensions = hostState.extensionComponent.extensions,
            )
            ExtensionPickerSettingRow(
                item = item,
                candidates = candidates,
                selectedValues = values,
                enabled = interactive,
                onClick = { hostState.activeExtensionPickerSetting = item },
            )
        }

        is SettingSchemaItem.Action -> {
            val errorReporter = LocalAppErrorReporter.current
            val actionId = "${extension.id}:${item.key}"
            ActionSettingRow(
                item = item,
                enabled = interactive && extension.isLoaded,
                isRunning = actionId in hostState.runningActionKeys,
                onClick = {
                    hostState.invokeSettingAction(extension, item, onMessage, errorReporter)
                },
            )
        }

        is SettingSchemaItem.Page -> {
            val openSettingsPage = LocalOpenExtensionSettingsPage.current
            PageSettingRow(
                item = item,
                enabled = true,
                onClick = {
                    openSettingsPage?.invoke(extension.id, pageKeyPath + item.key, item.title)
                },
            )
        }

        is SettingSchemaItem.Category,
        is SettingSchemaItem.Custom,
        -> Unit
    }
}

@Composable
internal fun ExtensionSettingsOverlays(
    extension: ManagedExtension?,
    hostState: ExtensionSettingsHostState,
    onMessage: (String) -> Unit,
) {
    if (extension == null) return

    hostState.activeTextSetting?.let { item ->
        val currentValue = extension.settingsValues[item.key]
            ?.let(EchoSettingCodec::decodeString)
            ?: item.default
        TextSettingDialog(
            extensionId = extension.id,
            item = item,
            initialValue = currentValue,
            onDismiss = { hostState.activeTextSetting = null },
            onSave = { newValue ->
                hostState.updateSetting(
                    extensionId = extension.id,
                    key = item.key,
                    encodedValue = EchoSettingCodec.encodeString(newValue),
                    onError = onMessage,
                )
                hostState.activeTextSetting = null
            },
        )
    }

    hostState.activeChoiceSetting?.let { item ->
        val currentValue = extension.settingsValues[item.key]
            ?.let(EchoSettingCodec::decodeString)
            ?: item.default
        ChoiceSettingSheet(
            item = item,
            selectedValue = currentValue,
            onDismiss = { hostState.activeChoiceSetting = null },
            onSelect = { newValue ->
                hostState.updateSetting(
                    extensionId = extension.id,
                    key = item.key,
                    encodedValue = EchoSettingCodec.encodeString(newValue),
                    onError = onMessage,
                )
            },
        )
    }

    hostState.activeMultiChoiceSetting?.let { item ->
        val currentValues = decodeMultiChoiceValue(extension.settingsValues[item.key], item.default)
        MultiChoiceSettingSheet(
            extensionId = extension.id,
            item = item,
            selectedValues = currentValues,
            onDismiss = { hostState.activeMultiChoiceSetting = null },
            onApply = { newValues ->
                hostState.updateSetting(
                    extensionId = extension.id,
                    key = item.key,
                    encodedValue = encodeMultiChoiceValue(newValues),
                    onError = onMessage,
                )
            },
        )
    }

    hostState.activeExtensionPickerSetting?.let { item ->
        val currentValues = decodeMultiChoiceValue(extension.settingsValues[item.key], item.default)
        val candidates = resolveExtensionPickerOptions(
            item = item,
            selfExtensionId = extension.id,
            allExtensions = hostState.extensionComponent.extensions,
        )
        ExtensionPickerSettingSheet(
            extensionId = extension.id,
            item = item,
            candidates = candidates,
            selectedValues = currentValues,
            onDismiss = { hostState.activeExtensionPickerSetting = null },
            onApply = { newValues ->
                hostState.updateSetting(
                    extensionId = extension.id,
                    key = item.key,
                    encodedValue = encodeMultiChoiceValue(newValues),
                    onError = onMessage,
                )
            },
        )
    }
}
