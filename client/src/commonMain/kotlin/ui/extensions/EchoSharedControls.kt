package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ExtensionBackupImportResult
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.extensions.PlatformLinkOpener
import dev.brahmkshatriya.echo.app.extensions.UnifiedBackupImportResult
import dev.brahmkshatriya.echo.app.extensions.rememberZipFilePicker
import dev.brahmkshatriya.echo.app.extensions.rememberZipFileSaver
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSelectableOptionRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import dev.brahmkshatriya.echo.models.Account
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_close
import echo.client.generated.resources.ic_restart_alt
import echo.client.generated.resources.ic_search_outline
import echo.client.generated.resources.ic_visibility
import echo.client.generated.resources.ic_visibility_off
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.painterResource
import kotlin.time.Duration.Companion.seconds

/**
 * Validates that an external URL uses an explicit `http://` or `https://` scheme with a non-blank
 * authority and contains no ISO control characters.
 */
internal fun sanitizeHttpUrl(url: String?): String? {
    val trimmed = url?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (trimmed.any { it.isISOControl() }) return null
    val lower = trimmed.lowercase()
    val afterScheme = when {
        lower.startsWith("https://") -> trimmed.substring("https://".length)
        lower.startsWith("http://") -> trimmed.substring("http://".length)
        else -> return null
    }
    val hostPart = afterScheme
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    if (hostPart.isBlank()) return null
    return trimmed
}

/**
 * Animates hiding [sheetState] and guarantees [onDismiss] executes even if hiding is cancelled.
 */
@Composable
internal fun rememberSafeEchoSheetDismiss(
    sheetState: SheetState,
    onDismiss: () -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    return remember(sheetState, scope) {
        {
            scope.launch {
                try {
                    sheetState.hide()
                } finally {
                    latestOnDismiss()
                }
            }
        }
    }
}

@Immutable
internal data class EchoChoiceOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
    val leadingContent: (@Composable () -> Unit)? = null,
    val enabled: Boolean = true,
)

internal const val DEFAULT_CHOICE_SEARCH_THRESHOLD: Int = 8

@Composable
internal fun EchoInlineSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    containerColor: Color = Color.Unspecified,
    focusRequester: FocusRequester? = null,
) {
    val fieldState = rememberTextFieldState(initialText = query)
    val latestQuery by rememberUpdatedState(query)
    val latestOnQueryChange by rememberUpdatedState(onQueryChange)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(fieldState) {
        snapshotFlow { fieldState.text.toString() }.collect { current ->
            if (current != latestQuery) {
                latestOnQueryChange(current)
            }
        }
    }
    LaunchedEffect(query) {
        if (fieldState.text.toString() != query) {
            fieldState.setTextAndPlaceCursorAtEnd(query)
        }
    }

    val defaultSurfaceColor = LocalSurfaceColor.current.takeIf { it != Color.Unspecified } ?: colorScheme.surface
    val resolvedContainerColor = containerColor.takeIf { it != Color.Unspecified } ?: defaultSurfaceColor
    val outlineColor = colorScheme.outlineVariant.copy(alpha = 0.55f)
    val pillShape = SearchBarDefaults.inputFieldShape
    val inputColors = SearchBarDefaults.inputFieldColors(
        focusedContainerColor = resolvedContainerColor,
        unfocusedContainerColor = resolvedContainerColor,
        disabledContainerColor = resolvedContainerColor,
    ).copy(
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
    )
    val clearAction: (@Composable () -> Unit)? = if (fieldState.text.isNotEmpty()) {
        { EchoInlineSearchClearButton(onClick = { fieldState.clearText() }) }
    } else {
        null
    }

    TextField(
        state = fieldState,
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = pillShape,
        colors = inputColors,
        textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = {
            keyboardController?.hide()
            focusManager.clearFocus()
        },
        placeholder = {
            Text(
                text = placeholder,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Box(
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_search_outline),
                    contentDescription = placeholder,
                )
            }
        },
        trailingIcon = clearAction,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SearchBarDefaults.InputFieldHeight)
            .clip(pillShape)
            .border(width = 1.dp, color = outlineColor, shape = pillShape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Escape || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (fieldState.text.isNotEmpty()) {
                    fieldState.clearText()
                } else {
                    focusManager.clearFocus()
                }
                true
            },
    )
}

@Composable
private fun EchoInlineSearchClearButton(onClick: () -> Unit) {
    Box(modifier = Modifier.padding(end = 4.dp)) {
        IconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = "Clear search",
            )
        }
    }
}

@Composable
internal fun EchoSearchSheetHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EchoInlineSearchField(
            query = query,
            onQueryChange = onQueryChange,
            placeholder = placeholder,
            containerColor = colorScheme.surfaceContainerHigh,
            modifier = Modifier.weight(1f),
        )
        content?.invoke(this)
        IconButton(
            onClick = onDismiss,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = "Close",
            )
        }
    }
}

@Composable
internal fun <T> EchoSingleChoiceSheet(
    title: String,
    options: List<EchoChoiceOption<T>>,
    selected: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    searchable: Boolean? = null,
    emptyMessage: String? = null,
    emptyActionLabel: String? = null,
    onEmptyAction: (() -> Unit)? = null,
    rowMinHeight: Dp = 58.dp,
    rowContentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSafeEchoSheetDismiss(sheetState = sheetState, onDismiss = onDismiss)
    var selectionCommitted by remember(title) { mutableStateOf(false) }
    val showSearch = searchable ?: (options.size >= DEFAULT_CHOICE_SEARCH_THRESHOLD)
    var searchQuery by remember(title) { mutableStateOf("") }
    val filteredOptions = remember(options, searchQuery, showSearch) {
        val needle = if (showSearch) searchQuery.trim() else ""
        val indexed = options.withIndex().toList()
        if (needle.isEmpty()) {
            indexed
        } else {
            indexed.filter { [_, option] ->
                option.title.contains(needle, ignoreCase = true) ||
                    option.subtitle?.contains(needle, ignoreCase = true) == true
            }
        }
    }

    val commitSelection: (T) -> Unit = { value ->
        if (!selectionCommitted) {
            selectionCommitted = true
            onSelect(value)
            dismiss()
        }
    }

    val handleEmptyAction: (() -> Unit)? = onEmptyAction?.let { action ->
        {
            dismiss()
            action()
        }
    }

    val showSearchBar = showSearch && options.isNotEmpty()
    val searchPlaceholder = remember(title) {
        title.takeIf { it.isNotBlank() }?.let { "Search ${it.lowercase()}" } ?: "Search"
    }

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (showSearchBar) {
                EchoSearchSheetHeader(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = searchPlaceholder,
                    onDismiss = dismiss,
                )
            } else {
                EchoSheetHeader(
                    title = title,
                    onDismiss = dismiss,
                    contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                )
            }
            when {
                options.isEmpty() && !emptyMessage.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 20.dp),
                    ) {
                        EchoSingleChoiceEmptyState(
                            message = emptyMessage,
                            actionLabel = emptyActionLabel,
                            onAction = handleEmptyAction,
                        )
                    }
                }
                filteredOptions.isEmpty() -> {
                    Text(
                        text = "No matching options",
                        style = typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 36.dp),
                    )
                }
                else -> {
                    EchoSingleChoiceOptionList(
                        options = filteredOptions,
                        selected = selected,
                        searchQuery = searchQuery,
                        rowMinHeight = rowMinHeight,
                        rowContentPadding = rowContentPadding,
                        onSelect = commitSelection,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
    }
}

@Composable
private fun EchoSingleChoiceEmptyState(
    message: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = message,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Button(
                onClick = onAction,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun <T> EchoSingleChoiceOptionList(
    options: List<IndexedValue<EchoChoiceOption<T>>>,
    selected: T?,
    searchQuery: String,
    rowMinHeight: Dp,
    rowContentPadding: PaddingValues,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(searchQuery) {
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            listState.scrollToItem(0)
        }
    }
    val transparentCardColors = CardDefaults.cardColors(
        containerColor = Color.Transparent,
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontal = 20.dp)
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp)
            .selectableGroup(),
    ) {
        materialGroup(
            lazyListState = listState,
            roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
            gap = MaterialGroupDefaults.CardGap,
        ) {
            options.forEach { [originalIndex, option] ->
                card(
                    key = "choice-$originalIndex",
                    contentType = "choice-option",
                    colors = transparentCardColors,
                    elevation = cardElevation,
                    modifier = cardModifier,
                ) {
                    EchoSelectableOptionRow(
                        title = option.title,
                        subtitle = option.subtitle,
                        selected = option.value == selected,
                        shape = RectangleShape,
                        minHeight = rowMinHeight,
                        contentPadding = rowContentPadding,
                        leadingContent = option.leadingContent,
                        enabled = option.enabled,
                        onClick = { if (option.enabled) onSelect(option.value) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun EchoSecretTextField(
    state: TextFieldState,
    revealed: Boolean,
    onToggleReveal: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
    placeholder: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
) {
    OutlinedSecureTextField(
        state = state,
        enabled = enabled,
        label = label?.let { text -> { Text(text) } },
        placeholder = placeholder?.let { hint -> { Text(hint) } },
        textStyle = typography.bodyLarge.copy(lineHeightStyle = EchoTextFieldLineHeightStyle),
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = keyboardOptions,
        trailingIcon = {
            IconButton(
                onClick = onToggleReveal,
                enabled = enabled,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(
                        if (revealed) Res.drawable.ic_visibility_off else Res.drawable.ic_visibility,
                    ),
                    contentDescription = if (revealed) "Hide" else "Show",
                )
            }
        },
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
internal fun EchoTwoActionButtonGroup(
    onSecondaryClick: () -> Unit,
    onPrimaryClick: () -> Unit,
    secondaryContent: @Composable RowScope.() -> Unit,
    primaryContent: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 52.dp,
    secondaryEnabled: Boolean = true,
    primaryEnabled: Boolean = true,
    primaryColors: ButtonColors = ButtonDefaults.buttonColors(),
) {
    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        customItem(
            buttonGroupContent = {
                val interactionSource = remember { MutableInteractionSource() }
                OutlinedButton(
                    onClick = onSecondaryClick,
                    enabled = secondaryEnabled,
                    shapes = ButtonDefaults.shapes(),
                    interactionSource = interactionSource,
                    modifier = Modifier
                        .weight(1f)
                        .height(height)
                        .animateWidth(interactionSource),
                    content = secondaryContent,
                )
            },
            menuContent = {},
        )
        customItem(
            buttonGroupContent = {
                val interactionSource = remember { MutableInteractionSource() }
                Button(
                    onClick = onPrimaryClick,
                    enabled = primaryEnabled,
                    shapes = ButtonDefaults.shapes(),
                    colors = primaryColors,
                    interactionSource = interactionSource,
                    modifier = Modifier
                        .weight(1f)
                        .height(height)
                        .animateWidth(interactionSource),
                    content = primaryContent,
                )
            },
            menuContent = {},
        )
    }
}

@Composable
internal fun extensionSecondarySwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = colorScheme.onSecondary,
    checkedTrackColor = colorScheme.secondary,
    checkedIconColor = colorScheme.onSecondaryContainer,
)

@Composable
internal fun extensionSecondaryCheckboxColors(): CheckboxColors = CheckboxDefaults.colors(
    checkedColor = colorScheme.secondary,
    checkmarkColor = colorScheme.onSecondary,
)

@Composable
internal fun ExtensionPolicyCheckboxRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    subtitleColorTarget: Color,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    titleMonospace: Boolean = false,
    subtitleMonospace: Boolean = false,
    minHeight: Dp = 46.dp,
    verticalPadding: Dp = 9.dp,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    val titleColor by animateColorAsState(
        targetValue = if (checked) {
            colorScheme.onSurface
        } else {
            colorScheme.onSurface.copy(alpha = 0.55f)
        },
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "Policy checkbox title color",
    )
    val subtitleColor by animateColorAsState(
        targetValue = subtitleColorTarget,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "Policy checkbox status color",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leadingContent?.invoke()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = if (titleMonospace) {
                    typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                } else {
                    typography.bodyMedium
                },
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = if (subtitleMonospace) {
                    typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                } else {
                    typography.labelSmall
                },
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = extensionSecondaryCheckboxColors(),
            )
        }
    }
}

@Composable
internal fun ExtensionResetDefaultsFooter(
    onReset: () -> Unit,
) {
    HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(
            onClick = onReset,
            colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.tertiary),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_restart_alt),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("Reset to defaults")
        }
    }
}

internal data class SettingJumpSignal(
    val destinationId: Any,
    val targetKey: String,
    val seq: Long,
)

/**
 * Signals deep-link setting jumps so already-open multi-pane destinations can re-scroll to the
 * same `targetKey` when selected again from search.
 */
internal object EchoSettingJumpBus {
    private var counter = 0L
    var latest by mutableStateOf<SettingJumpSignal?>(null)
        private set

    fun requestJump(destinationId: Any, targetKey: String?) {
        val key = targetKey?.takeIf(String::isNotBlank) ?: return
        latest = SettingJumpSignal(destinationId, key, ++counter)
    }
}

@Composable
internal fun KeyTrackedLazyColumnJumpEffect(
    destinationId: Any,
    listState: LazyListState,
    keyIndices: Map<Any, Int>,
    targetKey: String?,
) {
    val signal = EchoSettingJumpBus.latest?.takeIf {
        it.destinationId == destinationId && it.targetKey == targetKey
    }
    val jumpSeq = signal?.seq ?: 0L
    LaunchedEffect(destinationId, targetKey, jumpSeq) {
        val key = targetKey?.takeIf(String::isNotBlank) ?: return@LaunchedEffect
        val index = keyIndices[key] ?: withTimeoutOrNull(2.seconds) {
            snapshotFlow {
                // Observe LazyColumn layout updates so we wake as soon as keyIndices is populated.
                listState.layoutInfo.totalItemsCount
                keyIndices[key]
            }.first { it != null }
        } ?: return@LaunchedEffect
        listState.animateScrollToItem((index - 1).coerceAtLeast(0))
    }
}

@Stable
internal class LinkOpenerInstallController(
    private val scope: CoroutineScope,
    private val defaultErrorMessage: String,
    private val onError: () -> ((String) -> Unit),
) {
    var isBuilding by mutableStateOf(false)
        private set

    fun installOrUpdate() {
        if (isBuilding) return
        scope.launch {
            isBuilding = true
            try {
                PlatformLinkOpener.installOrUpdate()
                    .onFailure { err -> onError()(err.message ?: defaultErrorMessage) }
            } finally {
                isBuilding = false
            }
        }
    }
}

@Composable
internal fun rememberLinkOpenerInstaller(
    onError: (String) -> Unit,
    defaultErrorMessage: String = "Could not build Echo Link Opener",
): LinkOpenerInstallController {
    val scope = rememberCoroutineScope()
    val latestOnError by rememberUpdatedState(onError)
    return remember(scope, defaultErrorMessage) {
        LinkOpenerInstallController(
            scope = scope,
            defaultErrorMessage = defaultErrorMessage,
            onError = { latestOnError },
        )
    }
}

@Stable
internal class ZipBackupHandlers(
    val exportZip: (fileName: String, bytes: ByteArray) -> Unit,
    val launchImport: () -> Unit,
)

@Composable
internal fun rememberZipBackupHandlers(
    onMessage: (String) -> Unit,
    onImportZipBytes: (ByteArray) -> Unit,
    saveErrorFallback: String = "Failed to save backup file",
    openErrorFallback: String = "Failed to open backup file",
): ZipBackupHandlers {
    val latestOnMessage by rememberUpdatedState(onMessage)
    val latestOnImport by rememberUpdatedState(onImportZipBytes)
    val launchZipSaver = rememberZipFileSaver { result ->
        result?.onSuccess { fileName ->
            latestOnMessage("Exported backup to $fileName")
        }?.onFailure { err ->
            latestOnMessage(err.message ?: saveErrorFallback)
        }
    }
    val launchZipPicker = rememberZipFilePicker { result ->
        result?.onSuccess { picked ->
            latestOnImport(picked.bytes)
        }?.onFailure { err ->
            latestOnMessage(err.message ?: openErrorFallback)
        }
    }
    return remember(launchZipSaver, launchZipPicker) {
        ZipBackupHandlers(
            exportZip = launchZipSaver,
            launchImport = launchZipPicker,
        )
    }
}

internal fun formatExtensionBackupImportSummary(result: ExtensionBackupImportResult): String {
    val parts = buildList {
        if (result.settingsCount > 0) {
            add("${result.settingsCount} setting${if (result.settingsCount == 1) "" else "s"}")
        }
        if (result.storageFileCount > 0) {
            add("${result.storageFileCount} file${if (result.storageFileCount == 1) "" else "s"}")
        }
        if (result.databaseFileCount > 0) {
            add("${result.databaseFileCount} database file${if (result.databaseFileCount == 1) "" else "s"}")
        }
    }
    return if (parts.isEmpty()) "Backup restored" else "Restored ${parts.joinToString(", ")}"
}

internal fun formatUnifiedBackupImportSummary(result: UnifiedBackupImportResult): String {
    val parts = buildList {
        if (result.appSettingsJson != null) add("app settings")
        if (result.restoredExtensionCount > 0) {
            val n = result.restoredExtensionCount
            add("$n extension${if (n == 1) "" else "s"}")
        }
    }
    return if (parts.isEmpty()) "Backup restored" else "Restored ${parts.joinToString(" and ")}"
}

@Immutable
internal data class ExtensionAccountSummary(
    val activeAccount: Account?,
    val hasSavedAccounts: Boolean,
    val isIncognito: Boolean,
    val title: String,
    val subtitle: String?,
)

internal fun resolveExtensionAccountSummary(
    extension: ManagedExtension,
    activeFallbackSubtitle: String? = null,
    signedOutSubtitle: String? = null,
): ExtensionAccountSummary {
    val activeAccount = extension.activeAccount
    val hasSavedAccounts = extension.accounts.isNotEmpty()
    val isIncognito = activeAccount == null && hasSavedAccounts
    val savedSummary = "${extension.accounts.size} saved account${if (extension.accounts.size == 1) "" else "s"}"
    val title = when {
        activeAccount != null -> activeAccount.name
        isIncognito -> "Incognito"
        else -> "Not signed in"
    }
    val subtitle = when {
        activeAccount != null -> activeAccount.subtitle?.takeIf(String::isNotBlank) ?: activeFallbackSubtitle
        isIncognito -> savedSummary
        else -> signedOutSubtitle
    }
    return ExtensionAccountSummary(
        activeAccount = activeAccount,
        hasSavedAccounts = hasSavedAccounts,
        isIncognito = isIncognito,
        title = title,
        subtitle = subtitle,
    )
}
