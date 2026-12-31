package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.formatMultiSelectionPreview
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.dsl.EchoSettingCodec
import dev.brahmkshatriya.echo.models.ChoiceOption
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
            val hasTitledGroup = groups.any { it.title.isNotBlank() }
            groups += SettingsSectionGroup(
                title = if (!hasTitledGroup) defaultTitle else "More settings",
                summary = null,
                items = loose.toList(),
            )
            loose.clear()
        }
    }

    for (item in schema) {
        when (item) {
            is SettingSchemaItem.Category -> {
                flushLoose()
                val flattened = flattenCategoryItems(item.items)
                if (flattened.isNotEmpty()) {
                    groups += SettingsSectionGroup(
                        title = item.title,
                        summary = item.summary,
                        items = flattened,
                    )
                }
            }
            is SettingSchemaItem.Custom if loose.isEmpty() || item.title.isNotBlank() -> {
                flushLoose()
                groups += SettingsSectionGroup(
                    title = item.title,
                    summary = item.summary,
                    items = listOf(item),
                )
            }
            else -> loose += item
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
internal fun PageSettingRow(
    item: SettingSchemaItem.Page,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    EchoSettingRow(
        title = item.title,
        summary = item.summary,
        summaryMaxLines = 2,
        enabled = enabled,
        onClick = onClick,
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
        searchable = item.searchBar,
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
    val showSearch = item.searchBar ?: (item.options.size >= DEFAULT_CHOICE_SEARCH_THRESHOLD)
    var searchQuery by remember(extensionId, item.key) { mutableStateOf("") }
    val filteredOptions = remember(item.options, searchQuery, showSearch) {
        val needle = if (showSearch) searchQuery.trim() else ""
        val indexed = item.options.withIndex().toList()
        if (needle.isEmpty()) {
            indexed
        } else {
            indexed.filter { [_, option] ->
                option.label.contains(needle, ignoreCase = true) ||
                    option.summary?.contains(needle, ignoreCase = true) == true
            }
        }
    }
    val emptyMessage = if (filteredOptions.isEmpty() && searchQuery.isNotBlank()) {
        "No matching options"
    } else {
        null
    }
    val transparentCardColors = CardDefaults.cardColors(
        containerColor = Color.Transparent,
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = 20.dp)

    MultiSelectSettingSheet(
        title = item.title,
        showSearch = showSearch && item.options.isNotEmpty(),
        searchQuery = searchQuery,
        onSearchQueryChange = { searchQuery = it },
        emptyMessage = emptyMessage,
        onDismiss = onDismiss,
        onApply = { onApply(draft) },
    ) { listState ->
        emitMultiChoiceOptionsGroup(
            listState = listState,
            options = filteredOptions,
            selectedValues = draft,
            cardColors = transparentCardColors,
            cardElevation = cardElevation,
            cardModifier = cardModifier,
            onToggle = { value, isChecked ->
                draft = if (isChecked) draft + value else draft - value
            },
        )
    }
}

private fun LazyListScope.emitMultiChoiceOptionsGroup(
    listState: LazyListState,
    options: List<IndexedValue<ChoiceOption>>,
    selectedValues: Set<String>,
    cardColors: CardColors,
    cardElevation: CardElevation,
    cardModifier: Modifier,
    onToggle: (String, Boolean) -> Unit,
) {
    if (options.isEmpty()) return
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        options.forEach { [originalIndex, option] ->
            card(
                key = "multi-$originalIndex",
                contentType = "multi-option",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                MultiChoiceOptionRow(
                    label = option.label,
                    summary = option.summary,
                    checked = option.value in selectedValues,
                    onCheckedChange = { isChecked -> onToggle(option.value, isChecked) },
                )
            }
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
    val containerColor by animateColorAsState(
        targetValue = if (checked) colorScheme.secondaryContainer else colorScheme.surfaceContainerHigh,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "MultiOptionBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (checked) colorScheme.onSecondaryContainer else colorScheme.onSurface,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "MultiOptionFg",
    )
    val subtitleColor = if (checked) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
    } else {
        colorScheme.onSurfaceVariant
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RectangleShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                summary?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        style = typography.bodySmall,
                        color = subtitleColor,
                    )
                }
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
    val showSearch = candidates.size >= DEFAULT_CHOICE_SEARCH_THRESHOLD
    var searchQuery by remember(extensionId, item.key) { mutableStateOf("") }
    val filteredCandidates = remember(candidates, searchQuery, showSearch) {
        val needle = if (showSearch) searchQuery.trim() else ""
        if (needle.isEmpty()) {
            candidates
        } else {
            candidates.filter { candidate ->
                candidate.name.contains(needle, ignoreCase = true) ||
                    candidate.id.contains(needle, ignoreCase = true) ||
                    candidate.roleLabel().contains(needle, ignoreCase = true)
            }
        }
    }
    val emptyMessage = when {
        candidates.isEmpty() -> "No matching extensions installed"
        filteredCandidates.isEmpty() -> "No matching extensions"
        else -> null
    }
    val transparentCardColors = CardDefaults.cardColors(
        containerColor = Color.Transparent,
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = 20.dp)

    MultiSelectSettingSheet(
        title = item.title,
        showSearch = showSearch,
        searchQuery = searchQuery,
        onSearchQueryChange = { searchQuery = it },
        emptyMessage = emptyMessage,
        onDismiss = onDismiss,
        onApply = { onApply(draft) },
    ) { listState ->
        emitExtensionPickerOptionsGroup(
            listState = listState,
            candidates = filteredCandidates,
            selectedValues = draft,
            cardColors = transparentCardColors,
            cardElevation = cardElevation,
            cardModifier = cardModifier,
            onToggle = { extId, isChecked ->
                draft = if (isChecked) draft + extId else draft - extId
            },
        )
    }
}

private fun LazyListScope.emitExtensionPickerOptionsGroup(
    listState: LazyListState,
    candidates: List<ManagedExtension>,
    selectedValues: Set<String>,
    cardColors: CardColors,
    cardElevation: CardElevation,
    cardModifier: Modifier,
    onToggle: (String, Boolean) -> Unit,
) {
    if (candidates.isEmpty()) return
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        candidates.forEach { candidate ->
            card(
                key = "ext-pick-${candidate.id}",
                contentType = "ext-pick-option",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                ExtensionPickerOptionRow(
                    extension = candidate,
                    checked = candidate.id in selectedValues,
                    onCheckedChange = { isChecked -> onToggle(candidate.id, isChecked) },
                )
            }
        }
    }
}

@Composable
private fun MultiSelectSettingSheet(
    title: String,
    showSearch: Boolean = false,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    emptyMessage: String? = null,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    content: LazyListScope.(LazyListState) -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val listState = rememberLazyListState()
    LaunchedEffect(searchQuery) {
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            listState.scrollToItem(0)
        }
    }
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
        Column(modifier = Modifier.fillMaxWidth()) {
            MultiSelectSettingSheetHeader(
                title = title,
                showSearch = showSearch,
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                onDismiss = dismiss,
                onApply = commitApply,
            )
            if (emptyMessage != null) {
                Text(
                    text = emptyMessage,
                    style = typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 36.dp),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(bottom = 20.dp),
                ) {
                    content(listState)
                }
            }
        }
    }
}

@Composable
private fun MultiSelectSettingSheetHeader(
    title: String,
    showSearch: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    if (showSearch) {
        val searchPlaceholder = remember(title) {
            title.takeIf { it.isNotBlank() }?.let { "Search ${it.lowercase()}" } ?: "Search"
        }
        EchoSearchSheetHeader(
            query = searchQuery,
            onQueryChange = onSearchQueryChange,
            placeholder = searchPlaceholder,
            onDismiss = onDismiss,
        ) {
            Button(
                onClick = onApply,
                shapes = ButtonDefaults.shapes(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("Apply")
            }
        }
    } else {
        EchoSheetHeader(
            title = title,
            onDismiss = onDismiss,
            contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
            trailingContent = {
                Button(onClick = onApply, shapes = ButtonDefaults.shapes()) {
                    Text("Apply")
                }
            },
        )
    }
}

@Composable
private fun ExtensionPickerOptionRow(
    extension: ManagedExtension,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val containerColor by animateColorAsState(
        targetValue = if (checked) colorScheme.secondaryContainer else colorScheme.surfaceContainerHigh,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "ExtPickerBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (checked) colorScheme.onSecondaryContainer else colorScheme.onSurface,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "ExtPickerFg",
    )
    val subtitleColor = if (checked) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
    } else {
        colorScheme.onSurfaceVariant
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RectangleShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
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
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = extension.name,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${extension.roleLabel()} · v${extension.version}",
                    style = typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
    !item.contentOnly || candidate.hasContentCapabilities
}
