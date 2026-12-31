package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * [LazyListScope] wrapper that records each keyed item's positional index into [keyIndices]
 * for jump-to-setting deep links inside settings and extension detail screens.
 */
class KeyTrackingLazyListScope(
    private val delegate: LazyListScope,
    private val keyIndices: MutableMap<Any, Int>,
) : LazyListScope by delegate {
    private var nextIndex = 0

    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        if (key != null) keyIndices[key] = nextIndex
        nextIndex += 1
        delegate.item(key = key, contentType = contentType, content = content)
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        if (key != null) {
            for (index in 0 until count) {
                keyIndices[key(index)] = nextIndex + index
            }
        }
        nextIndex += count
        delegate.items(count = count, key = key, contentType = contentType, itemContent = itemContent)
    }

    override fun stickyHeader(
        key: Any?,
        contentType: Any?,
        isSlidable: Boolean,
        content: @Composable LazyItemScope.(Int) -> Unit,
    ) {
        if (key != null) keyIndices[key] = nextIndex
        nextIndex += 1
        delegate.stickyHeader(
            key = key,
            contentType = contentType,
            isSlidable = isSlidable,
            content = content,
        )
    }
}

@Composable
fun rememberKeyIndices(vararg keys: Any?): SnapshotStateMap<Any, Int> =
    remember(*keys) { mutableStateMapOf() }

@Composable
fun KeyTrackedLazyColumn(
    state: LazyListState,
    keyIndices: MutableMap<Any, Int>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    keyIndicesVersion: MutableIntState? = null,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        state = state,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        val collected = LinkedHashMap<Any, Int>()
        KeyTrackingLazyListScope(this, collected).content()
        Snapshot.withoutReadObservation {
            if (keyIndices != collected) {
                keyIndices.clear()
                keyIndices.putAll(collected)
                if (keyIndicesVersion != null) {
                    keyIndicesVersion.intValue += 1
                }
            }
        }
    }
}

@Composable
fun EchoSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
    content: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = typography.titleSmall,
            color = colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        content?.invoke()
    }
}

@Composable
fun EchoTopBarBackButton(
    visible: Boolean,
    iconRes: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
    allowPopToRoot: Boolean = true,
) {
    if (!visible) return
    val backStack = LocalMainBackStack.current
    val burstTracker = LocalBackButtonBurstTracker.current
    val canPopToRoot = allowPopToRoot && backStack != null && backStack.size > 1
    if (!canPopToRoot) {
        IconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
            )
        }
        return
    }
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, radius = 20.dp),
                role = Role.Button,
                onClickLabel = contentDescription,
                onLongClickLabel = "Return to root tab",
                onClick = {
                    if (burstTracker?.shouldPopToRootOnTap(backStack.size) == true) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        backStack.popToRoot()
                    } else {
                        onClick()
                    }
                },
                onLongClick = {
                    burstTracker?.reset()
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    backStack.popToRoot()
                },
            ),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
        )
    }
}

val EchoTextFieldLineHeightStyle: LineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.LastLineBottom,
)
