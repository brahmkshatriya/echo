package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.roleLabel
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoSliderSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSwitchSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.formatMultiSelectionPreview
import dev.brahmkshatriya.echo.dsl.EchoSettingCodec
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_restart_alt
import org.jetbrains.compose.resources.painterResource

private const val MAX_EXTENSION_SLIDER_STEPS = 200L

internal data class SettingsSectionGroup(
    val title: String,
    val summary: String?,
    val items: List<SettingSchemaItem>,
)

internal fun partitionSettingsSchema(
    schema: List<SettingSchemaItem>,
    defaultTitle: String = "Settings",
): List<SettingsSectionGroup> {
    if (schema.isEmpty()) return emptyList()
    val groups = mutableListOf<SettingsSectionGroup>()
    val loose = mutableListOf<SettingSchemaItem>()

    fun flushLoose() {
        if (loose.isNotEmpty()) {
            groups += SettingsSectionGroup(
                title = if (groups.isEmpty()) defaultTitle else "More settings",
                summary = null,
                items = loose.toList(),
            )
            loose.clear()
        }
    }

    for (item in schema) {
        if (item is SettingSchemaItem.Category) {
            flushLoose()
            val flattened = flattenCategoryItems(item.items)
            if (flattened.isNotEmpty()) {
                groups += SettingsSectionGroup(
                    title = item.title,
                    summary = item.summary,
                    items = flattened,
                )
            }
        } else {
            loose += item
        }
    }
    flushLoose()
    return groups
}

private fun flattenCategoryItems(items: List<SettingSchemaItem>): List<SettingSchemaItem> = buildList {
    for (item in items) {
        if (item is SettingSchemaItem.Category) {
            addAll(flattenCategoryItems(item.items))
        } else {
            add(item)
        }
    }
}

@Composable
internal fun SwitchSettingRow(
    item: SettingSchemaItem.Switch,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    EchoSwitchSettingRow(
        title = item.title,
        summary = item.summary,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
    )
}

@Composable
internal fun TextSettingRow(
    item: SettingSchemaItem.Text,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val preview = when {
        value.isBlank() -> item.summary?.takeIf { it.isNotBlank() } ?: item.hint ?: "Not set"
        item.secret -> "••••••••"
        else -> value
    }
    EchoSettingRow(
        title = item.title,
        summary = preview,
        summaryMaxLines = 2,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
internal fun SliderSettingRow(
    item: SettingSchemaItem.Slider,
    value: Int,
    enabled: Boolean,
    onCommit: (Int) -> Unit,
) {
    val safeMin = item.min
    val safeMax = item.max.coerceAtLeast(safeMin)
    val clampedValue = value.coerceIn(safeMin, safeMax)
    if (safeMax == safeMin) {
        EchoSettingRow(
            title = item.title,
            value = clampedValue.toString(),
            summary = item.summary,
            enabled = false,
            onClick = {},
            trailingContent = {},
        )
        return
    }
    val spanLong = (safeMax.toLong() - safeMin.toLong()).coerceAtLeast(1L)
    val rawStepLong = item.step.toLong().coerceAtLeast(1L).coerceAtMost(spanLong)
    val minStepForCap = ((spanLong + MAX_EXTENSION_SLIDER_STEPS - 1L) / MAX_EXTENSION_SLIDER_STEPS).coerceAtLeast(1L)
    val safeStep = rawStepLong
        .coerceAtLeast(minStepForCap)
        .coerceAtMost(Int.MAX_VALUE.toLong())
        .toInt()

    EchoSliderSettingRow(
        title = item.title,
        summary = item.summary,
        value = clampedValue,
        min = safeMin,
        max = safeMax,
        step = safeStep,
        enabled = enabled,
        stateKey = item.key,
        onValueCommit = onCommit,
        valueBadge = { label ->
            DetailMetaPill(
                text = label,
                containerColor = colorScheme.secondaryContainer,
                contentColor = colorScheme.onSecondaryContainer,
                monospace = true,
            )
        },
    )
}

@Composable
internal fun ChoiceSettingRow(
    item: SettingSchemaItem.Choice,
    selectedValue: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val selectedOption = item.options.firstOrNull { it.value == selectedValue }
    EchoSettingRow(
        title = item.title,
        value = selectedOption?.label ?: selectedValue,
        valueColor = colorScheme.primary,
        valueMaxLines = 1,
        summary = item.summary,
        summaryMaxLines = 2,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
internal fun MultiChoiceSettingRow(
    item: SettingSchemaItem.MultiChoice,
    selectedValues: Set<String>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val selectedLabels = item.options
        .filter { it.value in selectedValues }
        .map { it.label }
    EchoSettingRow(
        title = item.title,
        value = formatMultiSelectionPreview(selectedLabels),
        valueColor = if (selectedLabels.isNotEmpty()) colorScheme.primary else colorScheme.onSurfaceVariant,
        valueMaxLines = 2,
        summary = item.summary,
        summaryMaxLines = 2,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
internal fun ExtensionPickerSettingRow(
    item: SettingSchemaItem.ExtensionPicker,
    candidates: List<ManagedExtension>,
    selectedValues: Set<String>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val labelsById = remember(candidates) { candidates.associate { it.id to it.name } }
    val selectedLabels = remember(candidates, selectedValues) {
        val ordered = candidates.filter { it.id in selectedValues }.map { it.name }
        val unmatched = selectedValues.filter { it !in labelsById }
        ordered + unmatched
    }
    EchoSettingRow(
        title = item.title,
        value = formatMultiSelectionPreview(selectedLabels),
        valueColor = if (selectedLabels.isNotEmpty()) colorScheme.primary else colorScheme.onSurfaceVariant,
        valueMaxLines = 2,
        summary = item.summary,
        summaryMaxLines = 2,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
internal fun ActionSettingRow(
    item: SettingSchemaItem.Action,
    enabled: Boolean,
    isRunning: Boolean,
    onClick: () -> Unit,
) {
    EchoSettingRow(
        title = item.title,
        summary = item.summary,
        summaryMaxLines = Int.MAX_VALUE,
        enabled = enabled,
        clickEnabled = enabled && !isRunning,
        onClick = onClick,
        trailingContent = {
            if (isRunning) {
                LoadingIndicator(modifier = Modifier.size(24.dp))
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    )
}

@Composable
internal fun TextSettingDialog(
    extensionId: String,
    item: SettingSchemaItem.Text,
    initialValue: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val draftState = remember(extensionId, item.key) { TextFieldState(initialText = initialValue) }
    var revealed by remember(extensionId, item.key) { mutableStateOf(!item.secret) }

    EchoAlertDialog(
        title = item.title,
        onDismiss = onDismiss,
    ) {
        item.summary?.takeIf { it.isNotBlank() }?.let { summary ->
            Text(
                text = summary,
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
            )
        }
        if (item.secret) {
            EchoSecretTextField(
                state = draftState,
                revealed = revealed,
                onToggleReveal = { revealed = !revealed },
                placeholder = item.hint,
            )
        } else {
            OutlinedTextField(
                state = draftState,
                placeholder = item.hint?.let { hint -> { Text(hint) } },
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            if (draftState.text.toString() != item.default) {
                TextButton(onClick = { draftState.setTextAndPlaceCursorAtEnd(item.default) }) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_restart_alt),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Reset")
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("Cancel") }
            Button(
                onClick = { onSave(draftState.text.toString()) },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Save")
            }
        }
    }
}

@Composable
internal fun ChoiceSettingSheet(
    item: SettingSchemaItem.Choice,
    selectedValue: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val options = remember(item.options) {
        item.options.map { option ->
            EchoChoiceOption(
                value = option.value,
                title = option.label,
                subtitle = option.summary?.takeIf { it.isNotBlank() },
            )
        }
    }
    EchoSingleChoiceSheet(
        title = item.title,
        options = options,
        selected = selectedValue,
        onDismiss = onDismiss,
        onSelect = onSelect,
    )
}

@Composable
internal fun MultiChoiceSettingSheet(
    extensionId: String,
    item: SettingSchemaItem.MultiChoice,
    selectedValues: Set<String>,
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit,
) {
    var draft by remember(extensionId, item.key) { mutableStateOf(selectedValues) }

    MultiSelectSettingSheet(
        title = item.title,
        onDismiss = onDismiss,
        onApply = { onApply(draft) },
    ) {
        item.options.forEach { option ->
            MultiChoiceOptionRow(
                label = option.label,
                summary = option.summary,
                checked = option.value in draft,
                onCheckedChange = { isChecked ->
                    draft = if (isChecked) draft + option.value else draft - option.value
                },
            )
        }
    }
}

@Composable
private fun MultiChoiceOptionRow(
    label: String,
    summary: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = typography.bodyLarge,
                color = colorScheme.onSurface,
            )
            summary?.takeIf { it.isNotBlank() }?.let { sub ->
                Text(
                    text = sub,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun ExtensionPickerSettingSheet(
    extensionId: String,
    item: SettingSchemaItem.ExtensionPicker,
    candidates: List<ManagedExtension>,
    selectedValues: Set<String>,
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit,
) {
    var draft by remember(extensionId, item.key) { mutableStateOf(selectedValues) }

    MultiSelectSettingSheet(
        title = item.title,
        onDismiss = onDismiss,
        onApply = { onApply(draft) },
    ) {
        if (candidates.isEmpty()) {
            Text(
                text = "No matching extensions installed",
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
            return@MultiSelectSettingSheet
        }
        candidates.forEach { candidate ->
            ExtensionPickerOptionRow(
                extension = candidate,
                checked = candidate.id in draft,
                onCheckedChange = { isChecked ->
                    draft = if (isChecked) draft + candidate.id else draft - candidate.id
                },
            )
        }
    }
}

@Composable
private fun MultiSelectSettingSheet(
    title: String,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSafeEchoSheetDismiss(sheetState, onDismiss)
    var applied by remember(title) { mutableStateOf(false) }

    val commitApply: () -> Unit = {
        if (!applied) {
            applied = true
            onApply()
            dismiss()
        }
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            EchoSheetHeader(
                title = title,
                onDismiss = dismiss,
                contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                trailingContent = {
                    Button(onClick = commitApply, shapes = ButtonDefaults.shapes()) {
                        Text("Apply")
                    }
                },
            )
            content()
        }
    }
}

@Composable
private fun ExtensionPickerOptionRow(
    extension: ManagedExtension,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        ExtensionIcon(
            extension = extension,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape),
            fallbackIconSize = 18.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = extension.name,
                style = typography.bodyLarge,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${extension.roleLabel()} · v${extension.version}",
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun decodeMultiChoiceValue(raw: String?, default: Set<String>): Set<String> =
    raw?.let(EchoSettingCodec::decodeStringSet) ?: default

internal fun encodeMultiChoiceValue(values: Set<String>): String =
    EchoSettingCodec.encodeStringSet(values)

internal fun resolveExtensionPickerOptions(
    item: SettingSchemaItem.ExtensionPicker,
    selfExtensionId: String,
    allExtensions: List<ManagedExtension>,
): List<ManagedExtension> = allExtensions.filter { candidate ->
    if (item.excludeSelf && candidate.id == selfExtensionId) return@filter false
    if (item.requiredCapabilities.isNotEmpty()) {
        return@filter candidate.capabilities.any { it in item.requiredCapabilities }
    }
    if (item.contentOnly) candidate.hasContentCapabilities else true
}
