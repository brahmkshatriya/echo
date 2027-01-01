package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.LocalSnackbarHostState
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.SwipeableSnackbarHost
import dev.brahmkshatriya.echo.app.ui.components.rememberExtensionHeaderShapeColors
import dev.brahmkshatriya.echo.app.ui.errors.PlaybackErrorSnackbar
import dev.brahmkshatriya.echo.app.ui.settings.SettingsSubPageScaffold
import dev.brahmkshatriya.echo.app.ui.settings.SettingsSubPageSearchBar
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.filterVisible
import kotlinx.coroutines.launch

internal fun extensionSettingsPageDestinationId(
    extensionId: String,
    pageKeyPath: List<String>,
): String = "ext-settings-page:$extensionId:${pageKeyPath.joinToString("/")}"

internal fun resolveSettingsPage(
    schema: List<SettingSchemaItem>,
    pageKeyPath: List<String>,
): SettingSchemaItem.Page? {
    if (pageKeyPath.isEmpty()) return null
    var currentItems = schema
    var resolved: SettingSchemaItem.Page? = null
    for (segment in pageKeyPath) {
        val match = findDirectPageInLevel(currentItems, segment) ?: return null
        resolved = match
        currentItems = match.items
    }
    return resolved
}

private fun findDirectPageInLevel(
    items: List<SettingSchemaItem>,
    key: String,
): SettingSchemaItem.Page? {
    for (item in items) {
        when (item) {
            is SettingSchemaItem.Page -> if (item.key == key) return item
            is SettingSchemaItem.Category -> findDirectPageInLevel(item.items, key)?.let { return it }
            else -> Unit
        }
    }
    return null
}

@Composable
internal fun ExtensionSettingsSubPage(
    extensionId: String,
    pageKeyPath: List<String>,
    fallbackTitle: String,
    onBack: () -> Unit,
    targetSettingKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val extensionComponent = LocalExtensionComponent.current
    val extension = extensionComponent.get(extensionId)
    val hostState = rememberExtensionSettingsHostState(extensionComponent)
    val showMessage = rememberExtensionPageMessageHandler()
    val resolvedPage = remember(extension?.settingsSchema, pageKeyPath) {
        extension?.let { resolveSettingsPage(it.settingsSchema, pageKeyPath) }
    }
    val title = resolvedPage?.title?.takeIf(String::isNotBlank) ?: fallbackTitle.ifBlank { "Settings" }
    val subtitle = resolvedPage?.summary?.takeIf(String::isNotBlank) ?: extension?.name
    val pathKey = remember(pageKeyPath) { pageKeyPath.joinToString("/") }
    val stateKey = remember(extensionId, pageKeyPath) {
        extensionSettingsPageDestinationId(extensionId, pageKeyPath)
    }
    val shapeSeed = remember(extensionId, pathKey) { "$extensionId:$pathKey".hashCode() }
    val shapeColors = rememberExtensionHeaderShapeColors(extension = extension, fallbackSeed = shapeSeed)
    val cardColors = MaterialGroupDefaults.surfaceCardColors()
    val sections = remember(resolvedPage?.items, extension?.settingsSchema, extension?.settingsValues) {
        if (resolvedPage == null || extension == null) {
            emptyList()
        } else {
            partitionSettingsSchema(
                schema = resolvedPage.items.filterVisible(
                    values = extension.settingsValues,
                    rootSchema = extension.settingsSchema,
                ),
                defaultTitle = "",
            )
        }
    }
    val showSearchBar = resolvedPage?.searchBar == true && extension != null && sections.isNotEmpty()
    var searchQuery by remember(extensionId, pathKey) { mutableStateOf("") }
    val visibleSections = remember(sections, searchQuery, showSearchBar) {
        val needle = if (showSearchBar) searchQuery.trim() else ""
        if (needle.isEmpty()) sections else filterSettingsSections(sections, needle)
    }
    val topSearchBar = if (showSearchBar) {
        SettingsSubPageSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search ${title.lowercase()}",
        )
    } else {
        null
    }

    SettingsSubPageScaffold(
        title = title,
        subtitle = subtitle,
        stateKey = stateKey,
        destinationId = stateKey,
        shapeSeed = shapeSeed,
        shapeColors = shapeColors,
        icon = extension?.let { ext -> { ExtensionTopBarIcon(ext) } },
        targetKey = targetSettingKey,
        searchBar = topSearchBar,
        onNavigateBack = onBack,
        modifier = modifier,
    ) { listState ->
        extensionSettingsSubPageContent(
            listState = listState,
            extension = extension,
            resolvedPage = resolvedPage,
            sections = visibleSections,
            hasUnfilteredSections = sections.isNotEmpty(),
            cardColors = cardColors,
            hostState = hostState,
            pathKey = pathKey,
            pageKeyPath = pageKeyPath,
            onBack = onBack,
            onMessage = showMessage,
        )
    }

    ExtensionSettingsOverlays(
        extension = extension,
        hostState = hostState,
        onMessage = showMessage,
    )
}

private fun LazyListScope.extensionSettingsSubPageContent(
    listState: LazyListState,
    extension: ManagedExtension?,
    resolvedPage: SettingSchemaItem.Page?,
    sections: List<SettingsSectionGroup>,
    hasUnfilteredSections: Boolean,
    cardColors: CardColors,
    hostState: ExtensionSettingsHostState,
    pathKey: String,
    pageKeyPath: List<String>,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
) {
    if (extension == null) {
        item(key = "ext-subpage-missing-ext", contentType = "empty") {
            ExtensionPageUnavailableContent(
                title = "Extension not found",
                message = "This extension may have been uninstalled or removed.",
                onBack = onBack,
            )
        }
        return
    }
    if (resolvedPage == null) {
        item(key = "ext-subpage-missing-page", contentType = "empty") {
            ExtensionPageUnavailableContent(
                title = "Settings page not found",
                message = "This settings page is no longer available.",
                onBack = onBack,
            )
        }
        return
    }
    if (!hasUnfilteredSections) {
        item(key = "ext-subpage-empty", contentType = "empty") {
            ExtensionPageUnavailableContent(
                title = "No settings",
                message = "Nothing to tweak here.",
                onBack = null,
            )
        }
        return
    }
    if (sections.isEmpty()) {
        item(key = "ext-subpage-no-matches", contentType = "empty") {
            ExtensionPageUnavailableContent(
                title = "No matches",
                message = "Try another word.",
                onBack = null,
            )
        }
        return
    }
    extensionSettingsSections(
        listState = listState,
        cardColors = cardColors,
        extension = extension,
        hostState = hostState,
        keyPrefix = "subpage-$pathKey",
        itemKeyPrefix = "ext-setting-",
        defaultSectionTitle = "",
        sections = sections,
        pageKeyPath = pageKeyPath,
        firstSectionTopSpace = false,
        animateItems = true,
        onMessage = onMessage,
    )
}

private fun filterSettingsSections(
    sections: List<SettingsSectionGroup>,
    query: String,
): List<SettingsSectionGroup> = sections.mapNotNull { group ->
    val groupMatches = group.title.contains(query, ignoreCase = true) ||
        group.summary?.contains(query, ignoreCase = true) == true
    if (groupMatches) {
        group
    } else {
        val matchingItems = group.items.filter { item -> settingItemMatchesQuery(item, query) }
        if (matchingItems.isEmpty()) null else group.copy(items = matchingItems)
    }
}

private fun settingItemMatchesQuery(item: SettingSchemaItem, query: String): Boolean =
    item.title.contains(query, ignoreCase = true) ||
        item.summary?.contains(query, ignoreCase = true) == true ||
        when (item) {
            is SettingSchemaItem.Choice -> item.options.any { opt ->
                opt.label.contains(query, ignoreCase = true) ||
                    opt.summary?.contains(query, ignoreCase = true) == true
            }
            is SettingSchemaItem.MultiChoice -> item.options.any { opt ->
                opt.label.contains(query, ignoreCase = true) ||
                    opt.summary?.contains(query, ignoreCase = true) == true
            }
            is SettingSchemaItem.Category -> item.items.any { settingItemMatchesQuery(it, query) }
            is SettingSchemaItem.Page -> item.items.any { settingItemMatchesQuery(it, query) }
            else -> false
        }

@Composable
internal fun ExtensionCustomScreenPage(
    extensionId: String,
    screenId: String,
    payload: String?,
    fallbackTitle: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extensionComponent = LocalExtensionComponent.current
    val extension = extensionComponent.get(extensionId)
    val showMessage = rememberExtensionPageMessageHandler()
    val normalizedScreenId = remember(screenId) { normalizeCustomScreenId(screenId) }
    val activeExtension = extension?.takeIf { it.enabled && it.isLoaded }
    val hostState = rememberExtensionDeclarativeUiHostState(
        extension = activeExtension,
        surfaceId = EchoUiSurfaceId.screen(normalizedScreenId),
        payload = payload,
        extensionComponent = extensionComponent,
        onMessage = showMessage,
        onPopBack = onBack,
        onClose = onBack,
    )
    var searchQuery by remember(extensionId, normalizedScreenId, payload) {
        mutableStateOf("")
    }
    val surfaceTitle = hostState?.surface?.title?.takeIf(String::isNotBlank)
    val resolvedTitle = surfaceTitle
        ?: fallbackTitle?.takeIf(String::isNotBlank)
        ?: extension?.name
        ?: "Extension"
    val subtitle = extension?.name?.takeIf { it != resolvedTitle }
    val stateKey = remember(extensionId, normalizedScreenId, payload) {
        "ext-custom-screen:$extensionId:$normalizedScreenId:${payload.orEmpty()}"
    }
    val shapeSeed = remember(extensionId, normalizedScreenId) {
        "$extensionId:$normalizedScreenId".hashCode()
    }
    val shapeColors = rememberExtensionHeaderShapeColors(extension = extension, fallbackSeed = shapeSeed)
    val showSearchBar = hostState?.surface?.searchBar == true
    val topSearchBar = if (showSearchBar) {
        SettingsSubPageSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search ${resolvedTitle.lowercase()}",
        )
    } else {
        null
    }
    val standardCardColors = MaterialGroupDefaults.surfaceCardColors()
    val highlightedCardColors = CardDefaults.cardColors(
        containerColor = colorScheme.secondaryContainer.copy(alpha = 0.45f),
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    SettingsSubPageScaffold(
        title = resolvedTitle,
        subtitle = subtitle,
        stateKey = stateKey,
        destinationId = stateKey,
        shapeSeed = shapeSeed,
        shapeColors = shapeColors,
        icon = extension?.let { ext -> { ExtensionTopBarIcon(ext) } },
        searchBar = topSearchBar,
        onNavigateBack = onBack,
        modifier = modifier,
    ) { listState ->
        extensionCustomScreenContent(
            listState = listState,
            extension = extension,
            hostState = hostState,
            searchQuery = if (showSearchBar) searchQuery else "",
            standardCardColors = standardCardColors,
            highlightedCardColors = highlightedCardColors,
            cardElevation = cardElevation,
            onBack = onBack,
        )
    }
}

private fun LazyListScope.extensionCustomScreenContent(
    listState: LazyListState,
    extension: ManagedExtension?,
    hostState: ExtensionDeclarativeUiHostState?,
    searchQuery: String,
    standardCardColors: CardColors,
    highlightedCardColors: CardColors,
    cardElevation: CardElevation,
    onBack: () -> Unit,
) {
    if (extension == null) {
        item(key = "ext-screen-missing", contentType = "empty") {
            ExtensionPageUnavailableContent(
                title = "Extension not found",
                message = "This extension may have been uninstalled or removed.",
                onBack = onBack,
            )
        }
        return
    }
    if (!extension.enabled || !extension.isLoaded || hostState == null) {
        item(key = "ext-screen-not-loaded", contentType = "empty") {
            ExtensionPageUnavailableContent(
                title = "Extension not loaded",
                message = "Enable and load ${extension.name} to view this screen.",
                onBack = onBack,
            )
        }
        return
    }
    declarativeUiScreenItems(
        listState = listState,
        hostState = hostState,
        searchQuery = searchQuery,
        standardCardColors = standardCardColors,
        highlightedCardColors = highlightedCardColors,
        cardElevation = cardElevation,
        showLoadingPlaceholder = true,
        showErrorState = true,
    )
}

private fun resolveAuthNavigationStep(target: String): String? {
    val trimmed = target.trim()
    if (trimmed.startsWith("auth:")) {
        val rest = trimmed.removePrefix("auth:")
        val slashIndex = rest.indexOf('/')
        if (slashIndex < 0) return null
        return rest.substring(slashIndex + 1).takeIf(String::isNotBlank)
    }
    return trimmed.takeIf(String::isNotBlank)
}

@Composable
internal fun ExtensionCustomAuthPage(
    extensionId: String,
    methodId: String,
    methodLabel: String,
    step: String?,
    payload: String?,
    navId: Long,
    isBusy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onNavigateStep: (step: String?, payload: String?) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onCloseMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extensionComponent = LocalExtensionComponent.current
    val extension = extensionComponent.get(extensionId)
    val activeExtension = extension?.takeIf { it.enabled && it.isLoaded }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val latestOnBusyChange by rememberUpdatedState(onBusyChange)
    val showInlineMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { message ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    DisposableEffect(extensionId, navId) {
        onDispose { latestOnBusyChange(false) }
    }
    val hostState = rememberExtensionDeclarativeUiHostState(
        extension = activeExtension,
        surfaceId = EchoUiSurfaceId.auth(methodId, step),
        payload = payload,
        extensionComponent = extensionComponent,
        onMessage = showInlineMessage,
        onCloseMessage = onCloseMessage,
        onNavigateTo = { nextTarget, nextPayload ->
            onNavigateStep(resolveAuthNavigationStep(nextTarget), nextPayload)
        },
        onPopBack = onBack,
        onClose = onClose,
        onBusyChange = onBusyChange,
    )
    var searchQuery by remember(extensionId, methodId, step, payload, navId) {
        mutableStateOf("")
    }
    val surfaceTitle = hostState?.surface?.title?.takeIf(String::isNotBlank)
    val resolvedTitle = surfaceTitle
        ?: methodLabel.takeIf(String::isNotBlank)
        ?: extension?.name
        ?: "Sign in"
    val subtitle = extension?.name?.takeIf { it != resolvedTitle }
    val stateKey = remember(extensionId, methodId, step, navId) {
        "ext-custom-auth:$extensionId:$methodId:${step.orEmpty()}:$navId"
    }
    val shapeSeed = remember(extensionId, methodId) {
        "$extensionId:auth:$methodId".hashCode()
    }
    val shapeColors = rememberExtensionHeaderShapeColors(extension = extension, fallbackSeed = shapeSeed)
    val showSearchBar = hostState?.surface?.searchBar == true
    val topSearchBar = if (showSearchBar) {
        SettingsSubPageSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search ${resolvedTitle.lowercase()}",
        )
    } else {
        null
    }
    val standardCardColors = MaterialGroupDefaults.surfaceCardColors()
    val highlightedCardColors = CardDefaults.cardColors(
        containerColor = colorScheme.secondaryContainer.copy(alpha = 0.45f),
        contentColor = colorScheme.onSurface,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    Box(modifier = modifier.fillMaxSize()) {
        SettingsSubPageScaffold(
            title = resolvedTitle,
            subtitle = subtitle,
            stateKey = stateKey,
            destinationId = stateKey,
            shapeSeed = shapeSeed,
            shapeColors = shapeColors,
            icon = extension?.let { ext -> { ExtensionTopBarIcon(ext) } },
            searchBar = topSearchBar,
            onNavigateBack = { if (!isBusy) onBack() },
            modifier = Modifier.fillMaxSize(),
        ) { listState ->
            extensionCustomScreenContent(
                listState = listState,
                extension = extension,
                hostState = hostState,
                searchQuery = if (showSearchBar) searchQuery else "",
                standardCardColors = standardCardColors,
                highlightedCardColors = highlightedCardColors,
                cardElevation = cardElevation,
                onBack = { if (!isBusy) onBack() },
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(8.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            SwipeableSnackbarHost(snackbarHostState) { data ->
                PlaybackErrorSnackbar(data)
            }
        }
    }
}

@Composable
private fun rememberExtensionPageMessageHandler(): (String) -> Unit {
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    return remember(scope, snackbarHostState) {
        { message ->
            scope.launch {
                snackbarHostState?.currentSnackbarData?.dismiss()
                snackbarHostState?.showSnackbar(message)
            }
        }
    }
}

@Composable
private fun ExtensionTopBarIcon(extension: ManagedExtension) {
    ExtensionIcon(
        extension = extension,
        modifier = Modifier
            .size(48.dp)
            .clip(Circle.toShape()),
        fallbackIconSize = 24.dp,
    )
}

@Composable
private fun ExtensionPageUnavailableContent(
    title: String,
    message: String,
    onBack: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = typography.titleMedium,
            color = colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
        )
        if (onBack != null) {
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(
                onClick = onBack,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Go back")
            }
        }
    }
}
