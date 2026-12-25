package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_backward
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_search_outline
import org.jetbrains.compose.resources.painterResource
import kotlin.math.min

@Composable
internal fun FeedExpandingSearchPill(
    expanded: Boolean,
    expandProgress: () -> Float,
    expandedContentWidthPx: () -> Int,
    query: String,
    placeholder: String,
    submitOnly: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
) {
    val textFieldState = rememberTextFieldState(initialText = query)
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    var focusRequestNonce by remember { mutableIntStateOf(0) }

    val latestOnQueryChange by rememberUpdatedState(onQueryChange)

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { current ->
            latestOnQueryChange(current)
        }
    }
    LaunchedEffect(query) {
        if (textFieldState.text.toString() != query) {
            textFieldState.edit { replace(0, length, query) }
        }
    }
    LaunchedEffect(focusRequestNonce) {
        if (focusRequestNonce > 0) {
            withFrameNanos { }
            try {
                focusRequester.requestFocus()
            } catch (_: IllegalStateException) {
                // Focus node may detach if search closes on the same frame.
            }
            keyboardController?.show()
        }
    }

    val expandedFillColor = colorScheme.onSurface.copy(alpha = 0.08f)
    val showContent by remember(expanded, expandProgress) {
        derivedStateOf { expanded || expandProgress() > 0.02f }
    }
    val submitAndHideKeyboard: () -> Unit = {
        onSubmitSearch()
        keyboardController?.hide()
    }
    val clearSearchText: () -> Unit = {
        textFieldState.clearText()
        onQueryChange("")
    }
    val onTriggerClick: () -> Unit = {
        when {
            !expanded -> {
                onOpenSearch()
                focusRequestNonce++
            }
            submitOnly && textFieldState.text.isNotBlank() -> submitAndHideKeyboard()
            imeInsets.getBottom(density) > 0 -> submitAndHideKeyboard()
            else -> focusRequestNonce++
        }
    }

    Layout(
        modifier = Modifier
            .fillMaxSize()
            .clip(CircleShape)
            .drawBehind {
                val fraction = expandProgress().coerceIn(0f, 1f)
                drawRect(lerp(Color.Transparent, expandedFillColor, fraction))
            }
            .border(1.dp, colorScheme.outlineVariant, CircleShape),
        contents = listOf(
            {
                if (showContent) {
                    FeedSearchPillExpandedSlot(
                        textFieldState = textFieldState,
                        focusRequester = focusRequester,
                        expanded = expanded,
                        placeholder = placeholder,
                        expandProgress = expandProgress,
                        expandedContentWidthPx = expandedContentWidthPx,
                        onClearText = clearSearchText,
                        onCloseSearch = onCloseSearch,
                        onSubmitSearch = submitAndHideKeyboard,
                    )
                }
            },
            {
                FeedSearchPillTriggerButton(expanded = expanded, onClick = onTriggerClick)
            },
        ),
    ) { measurables, constraints ->
        val pillWidth = constraints.maxWidth
        val pillHeight = constraints.maxHeight
        val buttonSize = min(pillWidth, pillHeight).coerceAtLeast(0)
        val contentWidth = (pillWidth - buttonSize).coerceAtLeast(0)
        val contentPlaceable = measurables[0].firstOrNull()
            ?.measure(Constraints.fixed(contentWidth, pillHeight))
        val buttonPlaceable = measurables[1].firstOrNull()
            ?.measure(Constraints.fixed(buttonSize, pillHeight))
        layout(pillWidth, pillHeight) {
            contentPlaceable?.placeRelative(0, 0)
            buttonPlaceable?.placeRelative(pillWidth - buttonSize, 0)
        }
    }
}

@Composable
private fun FeedSearchPillExpandedSlot(
    textFieldState: TextFieldState,
    focusRequester: FocusRequester,
    expanded: Boolean,
    placeholder: String,
    expandProgress: () -> Float,
    expandedContentWidthPx: () -> Int,
    onClearText: () -> Unit,
    onCloseSearch: () -> Unit,
    onSubmitSearch: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
        FeedSearchPillContent(
            textFieldState = textFieldState,
            focusRequester = focusRequester,
            expanded = expanded,
            placeholder = placeholder,
            contentAlpha = { ((expandProgress().coerceIn(0f, 1f) - 0.12f) / 0.88f).coerceIn(0f, 1f) },
            onClearText = onClearText,
            onCloseSearch = onCloseSearch,
            onSubmitSearch = onSubmitSearch,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .minExpandedWidth(expandedContentWidthPx),
        )
    }
}

private fun Modifier.minExpandedWidth(expandedContentWidthPx: () -> Int): Modifier =
    layout { measurable, constraints ->
        val targetWidth = expandedContentWidthPx().coerceAtLeast(constraints.maxWidth)
        val placeable = measurable.measure(
            constraints.copy(minWidth = targetWidth, maxWidth = targetWidth),
        )
        layout(constraints.maxWidth, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }

@Composable
private fun FeedSearchPillTriggerButton(
    expanded: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.fillMaxSize(),
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_search_outline),
            contentDescription = if (expanded) "Search feed" else "Filter items",
        )
    }
}

private fun handleSearchKeyEvent(
    event: KeyEvent,
    onCloseSearch: () -> Unit,
    onSubmitSearch: () -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    return when (event.key) {
        Key.Escape -> {
            onCloseSearch()
            true
        }
        Key.Enter -> {
            onSubmitSearch()
            true
        }
        else -> false
    }
}

@Composable
private fun FeedSearchPillContent(
    textFieldState: TextFieldState,
    focusRequester: FocusRequester,
    expanded: Boolean,
    placeholder: String,
    contentAlpha: () -> Float,
    onClearText: () -> Unit,
    onCloseSearch: () -> Unit,
    onSubmitSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasText by remember(textFieldState) {
        derivedStateOf { textFieldState.text.isNotEmpty() }
    }
    Row(
        modifier = modifier.graphicsLayer { alpha = contentAlpha() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onCloseSearch,
            enabled = expanded,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.fillMaxHeight().aspectRatio(1f),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_backward),
                contentDescription = "Close search",
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 2.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (!hasText) {
                Text(
                    text = placeholder,
                    style = typography.bodyLarge,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                state = textFieldState,
                enabled = expanded,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        handleSearchKeyEvent(event, onCloseSearch, onSubmitSearch)
                    },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { onSubmitSearch() },
                textStyle = typography.bodyLarge.copy(color = colorScheme.onSurface),
                cursorBrush = SolidColor(colorScheme.onSurface),
            )
        }

        if (hasText) {
            IconButton(
                onClick = onClearText,
                enabled = expanded,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.fillMaxHeight().aspectRatio(1f),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close_small),
                    contentDescription = "Clear search",
                )
            }
        }
    }
}
