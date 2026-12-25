package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.EchoTopBarBackButton
import dev.brahmkshatriya.echo.app.ui.components.ExtensionHeaderBackdropBox
import dev.brahmkshatriya.echo.app.ui.components.KeyTrackedLazyColumn
import dev.brahmkshatriya.echo.app.ui.components.LazyListFastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalCurrentNavKey
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.LocalPaneInfo
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.ScaledTopAppBar
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.app.ui.components.hiddenFraction
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.paneOnly
import dev.brahmkshatriya.echo.app.ui.components.popFrom
import dev.brahmkshatriya.echo.app.ui.components.rememberKeyIndices
import dev.brahmkshatriya.echo.app.ui.components.rememberResponsiveTopAppBarScrollBehavior
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.components.topBarWheelScroll
import dev.brahmkshatriya.echo.app.ui.extensions.EchoChoiceOption
import dev.brahmkshatriya.echo.app.ui.extensions.EchoSingleChoiceSheet
import dev.brahmkshatriya.echo.app.ui.extensions.KeyTrackedLazyColumnJumpEffect
import dev.brahmkshatriya.echo.app.ui.feed.feedScaffoldBodyPadding
import dev.brahmkshatriya.echo.app.ui.feed.rememberHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import echo.client.generated.resources.ic_close
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun SettingsSectionPage(
    section: AppSettingsSection,
    targetKey: String? = null,
    modifier: Modifier = Modifier,
) {
    when (section) {
        AppSettingsSection.Player -> SettingsPlayerPage(targetKey = targetKey, modifier = modifier)
        AppSettingsSection.LookAndFeel -> SettingsLookPage(targetKey = targetKey, modifier = modifier)
        AppSettingsSection.Other -> SettingsOtherPage(targetKey = targetKey, modifier = modifier)
    }
}

@Composable
internal fun SettingsSubPageScaffold(
    section: AppSettingsSection,
    icon: DrawableResource,
    targetKey: String? = null,
    modifier: Modifier = Modifier,
    content: LazyListScope.(LazyListState) -> Unit,
) {
    val backStack = LocalMainBackStack.current
    val currentNavKey = LocalCurrentNavKey.current
    val paneInfo = LocalPaneInfo.current
    val listState = rememberLazyListState()
    val keyIndices = rememberKeyIndices(section)
    val compactWindow = isCompactListWindow()
    val scrollBehavior = rememberResponsiveTopAppBarScrollBehavior(
        listState = listState,
        hideWhenCompact = compactWindow,
    )
    KeyTrackedLazyColumnJumpEffect(
        destinationId = section,
        listState = listState,
        keyIndices = keyIndices,
        targetKey = targetKey,
    )
    val showBack = backStack != null && backStack.size > 1
    val isSecondaryPane = paneInfo.isMultiPane && !paneInfo.isFirst
    val navIconRes = if (isSecondaryPane) Res.drawable.ic_close else Res.drawable.ic_back
    val navDescription = if (isSecondaryPane) "Close" else "Back"
    val navigateBack: () -> Unit = remember(backStack, currentNavKey) {
        { backStack?.popFrom(currentNavKey) }
    }
    val topAndHorizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        top = true,
        start = true,
        end = true,
    )
    val horizontalInsets = WindowInsets.safeDrawing.paneOnly(
        paneInfo = paneInfo,
        start = true,
        end = true,
    )

    SettingsPageSurface(modifier = modifier) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .topBarWheelScroll(scrollBehavior, expandOnly = true),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                SettingsSectionTopBar(
                    section = section,
                    icon = icon,
                    showBack = showBack,
                    navIconRes = navIconRes,
                    navDescription = navDescription,
                    windowInsets = topAndHorizontalInsets,
                    scrollBehavior = scrollBehavior,
                    hideOnScroll = compactWindow,
                    isContentScrolling = { listState.isScrollInProgress },
                    onNavigateBack = navigateBack,
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .feedScaffoldBodyPadding(
                        innerPadding = innerPadding,
                        bottomInsets = WindowInsets.safeDrawing.paneOnly(paneInfo, bottom = true),
                        extraTop = { 8.dp * scrollBehavior.hiddenFraction },
                        extraBottom = MaterialGroupDefaults.HorizontalPadding,
                    )
                    .windowInsetsPadding(horizontalInsets),
            ) {
                KeyTrackedLazyColumn(
                    state = listState,
                    keyIndices = keyIndices,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    content(listState)
                }

                LazyListFastScrollbar(
                    listState = listState,
                    resetKey = section.name,
                    gutterWidth = MaterialGroupDefaults.HorizontalPadding,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsPageSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = colorScheme.surfaceContainer,
        content = content,
    )
}

@Composable
private fun SettingsSectionTopBar(
    section: AppSettingsSection,
    icon: DrawableResource,
    showBack: Boolean,
    navIconRes: DrawableResource,
    navDescription: String,
    windowInsets: WindowInsets,
    scrollBehavior: TopAppBarScrollBehavior,
    hideOnScroll: Boolean,
    isContentScrolling: () -> Boolean,
    onNavigateBack: () -> Unit,
) {
    val shapeSeed = remember(section) { "echo-settings-${section.name}".hashCode() }
    val shapeColors = rememberHeaderShapeColors(mediaSeed = shapeSeed)
    ExtensionHeaderBackdropBox(
        seed = shapeSeed,
        colors = shapeColors,
        scrollBehavior = scrollBehavior,
    ) { textBounds ->
        ScaledTopAppBar(
            title = section.title,
            subtitle = section.subtitle.takeIf { it.isNotBlank() },
            icon = {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colorScheme.primary,
                    modifier = Modifier.size(48.dp),
                )
            },
            collapsedIconSize = 24.dp,
            navigationIcon = {
                EchoTopBarBackButton(
                    visible = showBack,
                    iconRes = navIconRes,
                    contentDescription = navDescription,
                    onClick = onNavigateBack,
                )
            },
            hideOnScroll = hideOnScroll,
            windowInsets = windowInsets,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            scrollBehavior = scrollBehavior,
            isContentScrolling = isContentScrolling,
            onExpandedTextBoundsMeasured = textBounds::update,
        )
    }
}

internal fun LazyListScope.settingsSectionHeading(
    listState: LazyListState,
    key: String,
    title: String,
    topSpace: Boolean,
    animateItems: Boolean = false,
) {
    if (topSpace) {
        item(key = "$key-spacer", contentType = "spacer") {
            val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
            Spacer(animModifier.height(12.dp))
        }
    }
    item(key = key, contentType = "section-header") {
        val animModifier = if (animateItems) Modifier.echoLazyItemAnimation(this) else Modifier
        EchoSectionHeader(
            title = title,
            contentPadding = if (topSpace) {
                PaddingValues(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp)
            } else {
                PaddingValues(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 6.dp)
            },
            modifier = animModifier.stickyHeaderEdgeMask(
                state = listState,
                key = key,
                clipAfterContentPadding = true,
            ),
        )
    }
}

@Immutable
internal data class SettingsChoiceOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
    val leadingContent: (@Composable () -> Unit)? = null,
)

@Composable
internal fun <T> SettingsChoiceSheet(
    title: String,
    options: List<SettingsChoiceOption<T>>,
    selected: T?,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    emptyMessage: String? = null,
    rowMinHeight: Dp = 58.dp,
) {
    val mapped = remember(options) {
        options.map { option ->
            EchoChoiceOption(
                value = option.value,
                title = option.title,
                subtitle = option.subtitle,
                leadingContent = option.leadingContent,
            )
        }
    }
    EchoSingleChoiceSheet(
        title = title,
        options = mapped,
        selected = selected,
        onDismiss = onDismiss,
        onSelect = onSelect,
        emptyMessage = emptyMessage,
        rowMinHeight = rowMinHeight,
    )
}

internal fun SongItemTheme.displayLabel(): String = when (this) {
    SongItemTheme.Colorful -> "Colorful"
    SongItemTheme.Surface -> "Surface"
    SongItemTheme.Shader -> "Shader"
}
