package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.EchoAlertDialog
import dev.brahmkshatriya.echo.app.ui.components.EchoSwitchSettingRow
import dev.brahmkshatriya.echo.app.ui.components.EchoTextFieldLineHeightStyle
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.host.EchoCrossExtensionPolicy
import dev.brahmkshatriya.echo.host.EchoExtensionPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoPatternPermissionPolicy
import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_close_small
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_shield
import org.jetbrains.compose.resources.painterResource

internal enum class PermissionPatternCategory(
    val key: String,
    val title: String,
    val unitSingular: String,
    val unitPlural: String,
    val isEndpoint: Boolean,
    val placeholder: String,
) {
    Http(
        key = "perm-http",
        title = "Network (HTTP)",
        unitSingular = "host",
        unitPlural = "hosts",
        isEndpoint = false,
        placeholder = "api.example.com or *.cdn.example.com",
    ),
    WebView(
        key = "perm-webview",
        title = "WebView",
        unitSingular = "host",
        unitPlural = "hosts",
        isEndpoint = false,
        placeholder = "accounts.example.com",
    ),
    WebSocket(
        key = "perm-websocket",
        title = "WebSocket",
        unitSingular = "host",
        unitPlural = "hosts",
        isEndpoint = false,
        placeholder = "ws.example.com or *.example.com",
    ),
    Tcp(
        key = "perm-tcp",
        title = "TCP sockets",
        unitSingular = "endpoint",
        unitPlural = "endpoints",
        isEndpoint = true,
        placeholder = "127.0.0.1:8080 or *.example.com:443",
    ),
    Udp(
        key = "perm-udp",
        title = "UDP sockets",
        unitSingular = "endpoint",
        unitPlural = "endpoints",
        isEndpoint = true,
        placeholder = "239.255.255.250:1900",
    ),
}

internal fun PermissionPatternCategory.declaredPatterns(declared: EchoExtensionPermissions): List<String> =
    when (this) {
        PermissionPatternCategory.Http -> declared.http
        PermissionPatternCategory.WebView -> declared.webView
        PermissionPatternCategory.WebSocket -> declared.webSocket
        PermissionPatternCategory.Tcp -> declared.tcp
        PermissionPatternCategory.Udp -> declared.udp
    }

internal fun PermissionPatternCategory.policyOf(policy: EchoExtensionPermissionPolicy): EchoPatternPermissionPolicy =
    when (this) {
        PermissionPatternCategory.Http -> policy.http
        PermissionPatternCategory.WebView -> policy.webView
        PermissionPatternCategory.WebSocket -> policy.webSocket
        PermissionPatternCategory.Tcp -> policy.tcp
        PermissionPatternCategory.Udp -> policy.udp
    }

internal fun EchoExtensionPermissionPolicy.withPatternPolicy(
    category: PermissionPatternCategory,
    patternPolicy: EchoPatternPermissionPolicy,
): EchoExtensionPermissionPolicy = when (category) {
    PermissionPatternCategory.Http -> copy(http = patternPolicy)
    PermissionPatternCategory.WebView -> copy(webView = patternPolicy)
    PermissionPatternCategory.WebSocket -> copy(webSocket = patternPolicy)
    PermissionPatternCategory.Tcp -> copy(tcp = patternPolicy)
    PermissionPatternCategory.Udp -> copy(udp = patternPolicy)
}

internal fun PermissionPatternCategory.normalizePattern(raw: String): String =
    if (isEndpoint) {
        EchoPermissionEnforcer.normalizeEndpointPattern(raw)
    } else {
        EchoPermissionEnforcer.normalizeHostPattern(raw)
    }

internal fun PermissionPatternCategory.isWildcard(raw: String): Boolean =
    if (isEndpoint) {
        EchoPermissionEnforcer.isWildcardEndpointPattern(raw)
    } else {
        EchoPermissionEnforcer.isWildcardHostPattern(raw)
    }

internal fun PermissionPatternCategory.isCoveredBy(candidate: String, declared: List<String>): Boolean =
    if (isEndpoint) {
        EchoPermissionEnforcer.isEndpointPatternCoveredBy(candidate, declared)
    } else {
        EchoPermissionEnforcer.isHostPatternCoveredBy(candidate, declared)
    }

private const val CROSS_EXTENSION_KEY = "perm-cross-extension"

private fun isUnrestrictedWildcardPattern(normalized: String): Boolean =
    normalized == "*" || normalized == "*:*"

private fun isPatternCategoryBlocked(
    category: PermissionPatternCategory,
    declared: List<String>,
    patternPolicy: EchoPatternPermissionPolicy,
): Boolean {
    if (!patternPolicy.enabled) return true
    val deniedKeys = patternPolicy.denied.mapTo(hashSetOf()) { category.normalizePattern(it) }
    val activeDeclaredCount = declared.count { category.normalizePattern(it) !in deniedKeys }
    val validCustomCount = patternPolicy.custom.count { rule ->
        category.normalizePattern(rule) !in deniedKeys && category.isCoveredBy(rule, declared)
    }
    return activeDeclaredCount + validCustomCount == 0
}

private fun isCrossExtensionNoneAllowed(
    declaredIds: List<String>,
    crossPolicy: EchoCrossExtensionPolicy,
    installedIds: Set<String>,
): Boolean {
    if (!crossPolicy.enabled) return false
    if (declaredIds.isNotEmpty()) {
        return declaredIds.none { it !in crossPolicy.deniedIds }
    }
    if (crossPolicy.allowAny) return false
    return (crossPolicy.allowedIds - crossPolicy.deniedIds).none { it in installedIds }
}

internal fun LazyListScope.extensionPermissionsGroup(
    listState: LazyListState,
    cardColors: CardColors,
    extension: ManagedExtension,
    otherWasmExtensions: List<ManagedExtension>,
    expanded: Boolean,
    expandedCategories: Set<String>,
    onToggleSection: () -> Unit,
    onToggleExpand: (String) -> Unit,
    onUpdatePolicy: ((EchoExtensionPermissionPolicy) -> EchoExtensionPermissionPolicy) -> Unit,
    onReset: () -> Unit,
    onOpenAddPattern: (PermissionPatternCategory) -> Unit,
) {
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        animateItems = true,
    ) {
        card(
            key = "detail-permissions",
            contentType = "perm-section",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            PermissionsCollapsibleCard(
                extension = extension,
                otherWasmExtensions = otherWasmExtensions,
                expanded = expanded,
                expandedCategories = expandedCategories,
                onToggleSection = onToggleSection,
                onToggleExpand = onToggleExpand,
                onUpdatePolicy = onUpdatePolicy,
                onReset = onReset,
                onOpenAddPattern = onOpenAddPattern,
            )
        }
    }
}

@Composable
private fun PermissionsCollapsibleCard(
    extension: ManagedExtension,
    otherWasmExtensions: List<ManagedExtension>,
    expanded: Boolean,
    expandedCategories: Set<String>,
    onToggleSection: () -> Unit,
    onToggleExpand: (String) -> Unit,
    onUpdatePolicy: ((EchoExtensionPermissionPolicy) -> EchoExtensionPermissionPolicy) -> Unit,
    onReset: () -> Unit,
    onOpenAddPattern: (PermissionPatternCategory) -> Unit,
) {
    val declared = extension.entry.permissions
    val declaredShared = extension.manifest.sharedPermissions
    val policy = extension.permissionPolicy
    val installedWasmIds = remember(otherWasmExtensions) {
        otherWasmExtensions.mapTo(hashSetOf()) { it.id }
    }
    val patternCategories = PermissionPatternCategory.entries.filter {
        it.declaredPatterns(declared).isNotEmpty()
    }
    val totalCount = patternCategories.size +
        (if (declared.storage) 1 else 0) +
        (if (declared.credentials) 1 else 0) +
        (if (declared.extensions.enabled) 1 else 0) +
        (if (declaredShared.storage) 1 else 0) +
        (if (declaredShared.credentials) 1 else 0)
    val crossBlocked = declared.extensions.enabled && (
        !policy.extensions.enabled ||
            isCrossExtensionNoneAllowed(declared.extensions.ids, policy.extensions, installedWasmIds)
        )
    val blockedCount = patternCategories.count { category ->
        isPatternCategoryBlocked(category, category.declaredPatterns(declared), category.policyOf(policy))
    } +
        (if (declared.storage && !policy.storage) 1 else 0) +
        (if (declared.credentials && !policy.credentials) 1 else 0) +
        (if (crossBlocked) 1 else 0) +
        (if (declaredShared.storage && !policy.sharedStorage) 1 else 0) +
        (if (declaredShared.credentials && !policy.sharedCredentials) 1 else 0)
    val isCustomized = !policy.isDefault
    val summaryText = when {
        totalCount == 0 -> "No permissions requested"
        blockedCount > 0 -> {
            if (blockedCount == totalCount) "All blocked" else "$blockedCount of $totalCount blocked"
        }
        isCustomized -> "Customized"
        totalCount == 1 -> "1 permission"
        else -> "$totalCount permissions"
    }
    val summaryColor = when {
        totalCount == 0 -> colorScheme.onSurfaceVariant
        blockedCount > 0 -> colorScheme.error
        isCustomized -> colorScheme.tertiary
        else -> colorScheme.onSurfaceVariant
    }
    val iconTint = when {
        totalCount == 0 -> colorScheme.onSurfaceVariant
        isCustomized -> colorScheme.tertiary
        else -> colorScheme.secondary
    }

    CollapsibleDetailCard(
        icon = Res.drawable.ic_shield,
        title = "Permissions",
        subtitle = summaryText,
        subtitleColor = summaryColor,
        iconTint = iconTint,
        count = totalCount.takeIf { it > 0 },
        countContainerColor = if (isCustomized) colorScheme.tertiaryContainer else colorScheme.secondaryContainer,
        countContentColor = if (isCustomized) colorScheme.onTertiaryContainer else colorScheme.onSecondaryContainer,
        expanded = expanded,
        expandable = totalCount > 0,
        showTopDivider = false,
        contentPadding = PaddingValues(0.dp),
        onToggle = onToggleSection,
    ) {
        PermissionsExpandedContent(
            extension = extension,
            patternCategories = patternCategories,
            otherWasmExtensions = otherWasmExtensions,
            installedWasmIds = installedWasmIds,
            expandedCategories = expandedCategories,
            isCustomized = isCustomized,
            onToggleExpand = onToggleExpand,
            onUpdatePolicy = onUpdatePolicy,
            onReset = onReset,
            onOpenAddPattern = onOpenAddPattern,
        )
    }
}

@Composable
private fun PermissionsExpandedContent(
    extension: ManagedExtension,
    patternCategories: List<PermissionPatternCategory>,
    otherWasmExtensions: List<ManagedExtension>,
    installedWasmIds: Set<String>,
    expandedCategories: Set<String>,
    isCustomized: Boolean,
    onToggleExpand: (String) -> Unit,
    onUpdatePolicy: ((EchoExtensionPermissionPolicy) -> EchoExtensionPermissionPolicy) -> Unit,
    onReset: () -> Unit,
    onOpenAddPattern: (PermissionPatternCategory) -> Unit,
) {
    val declared = extension.entry.permissions
    val declaredShared = extension.manifest.sharedPermissions
    val policy = extension.permissionPolicy

    patternCategories.forEach { category ->
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        PatternPermissionCard(
            category = category,
            declared = category.declaredPatterns(declared),
            patternPolicy = category.policyOf(policy),
            expanded = category.key in expandedCategories,
            onToggleExpand = { onToggleExpand(category.key) },
            onToggleEnabled = { enabled ->
                onUpdatePolicy { current ->
                    current.withPatternPolicy(category, category.policyOf(current).copy(enabled = enabled))
                }
            },
            onTogglePattern = { rawPattern ->
                onUpdatePolicy { current -> toggleCategoryPattern(current, category, rawPattern) }
            },
            onRemoveCustom = { customPattern ->
                onUpdatePolicy { current -> removeCategoryCustomPattern(current, category, customPattern) }
            },
            onAddCustom = { onOpenAddPattern(category) },
        )
    }

    if (declared.storage) {
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        PermissionSwitchRow(
            title = "Local storage",
            summary = if (policy.storage) "Read and write private extension files" else "Blocked",
            revoked = !policy.storage,
            checked = policy.storage,
            onCheckedChange = { checked -> onUpdatePolicy { it.copy(storage = checked) } },
        )
    }

    if (declared.credentials) {
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        PermissionSwitchRow(
            title = "Credential vault",
            summary = if (policy.credentials) "Store and bind encrypted tokens" else "Blocked",
            revoked = !policy.credentials,
            checked = policy.credentials,
            onCheckedChange = { checked -> onUpdatePolicy { it.copy(credentials = checked) } },
        )
    }

    if (declared.extensions.enabled) {
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        CrossExtensionPermissionCard(
            declaredIds = declared.extensions.ids,
            crossPolicy = policy.extensions,
            otherWasmExtensions = otherWasmExtensions,
            installedWasmIds = installedWasmIds,
            expanded = CROSS_EXTENSION_KEY in expandedCategories,
            onToggleExpand = { onToggleExpand(CROSS_EXTENSION_KEY) },
            onUpdateCrossPolicy = { transform ->
                onUpdatePolicy { current -> current.copy(extensions = transform(current.extensions)) }
            },
        )
    }

    if (declaredShared.storage) {
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        PermissionSwitchRow(
            title = "Shared package storage",
            summary = if (policy.sharedStorage) {
                "Shared across extensions in package · reloads"
            } else {
                "Blocked · reloads"
            },
            revoked = !policy.sharedStorage,
            checked = policy.sharedStorage,
            onCheckedChange = { checked -> onUpdatePolicy { it.copy(sharedStorage = checked) } },
        )
    }

    if (declaredShared.credentials) {
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        PermissionSwitchRow(
            title = "Shared package credentials",
            summary = if (policy.sharedCredentials) {
                "Shared across extensions in package · reloads"
            } else {
                "Blocked · reloads"
            },
            revoked = !policy.sharedCredentials,
            checked = policy.sharedCredentials,
            onCheckedChange = { checked -> onUpdatePolicy { it.copy(sharedCredentials = checked) } },
        )
    }

    if (isCustomized) {
        ExtensionResetDefaultsFooter(onReset = onReset)
    }
}

private fun toggleCategoryPattern(
    policy: EchoExtensionPermissionPolicy,
    category: PermissionPatternCategory,
    rawPattern: String,
): EchoExtensionPermissionPolicy {
    val catPolicy = category.policyOf(policy)
    val normalizedKey = category.normalizePattern(rawPattern)
    val deniedKeys = catPolicy.denied.mapTo(hashSetOf()) { category.normalizePattern(it) }
    val nextDenied = if (normalizedKey in deniedKeys) {
        catPolicy.denied.filterNot { category.normalizePattern(it) == normalizedKey }.toSet()
    } else {
        catPolicy.denied + normalizedKey
    }
    return policy.withPatternPolicy(category, catPolicy.copy(denied = nextDenied))
}

private fun removeCategoryCustomPattern(
    policy: EchoExtensionPermissionPolicy,
    category: PermissionPatternCategory,
    customPattern: String,
): EchoExtensionPermissionPolicy {
    val catPolicy = category.policyOf(policy)
    val normalizedKey = category.normalizePattern(customPattern)
    val nextCustom = catPolicy.custom.filterNot { category.normalizePattern(it) == normalizedKey }
    val nextDenied = catPolicy.denied.filterNot { category.normalizePattern(it) == normalizedKey }.toSet()
    return policy.withPatternPolicy(category, catPolicy.copy(custom = nextCustom, denied = nextDenied))
}

@Composable
private fun PermissionSwitchRow(
    title: String,
    summary: String,
    revoked: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    EchoSwitchSettingRow(
        title = title,
        summary = summary,
        summaryColor = if (revoked) colorScheme.error else colorScheme.onSurfaceVariant,
        checked = checked,
        onCheckedChange = onCheckedChange,
        switchColors = extensionSecondarySwitchColors(),
    )
}

@Composable
private fun TwoTargetPermissionHeaderRow(
    title: String,
    statusText: String,
    statusColor: Color,
    expanded: Boolean,
    checked: Boolean,
    onToggleExpand: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "$title permission chevron",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(onClick = onToggleExpand)
                .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    style = typography.bodySmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = chevronRotation },
            )
        }
        Box(
            modifier = Modifier
                .size(width = 1.dp, height = 28.dp)
                .background(colorScheme.outlineVariant.copy(alpha = 0.5f)),
        )
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Switch(
                checked = checked,
                onCheckedChange = onToggleEnabled,
                colors = extensionSecondarySwitchColors(),
            )
        }
    }
}

@Composable
private fun PatternPermissionCard(
    category: PermissionPatternCategory,
    declared: List<String>,
    patternPolicy: EchoPatternPermissionPolicy,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePattern: (String) -> Unit,
    onRemoveCustom: (String) -> Unit,
    onAddCustom: () -> Unit,
) {
    val deniedKeys = remember(patternPolicy.denied, category) {
        patternPolicy.denied.mapTo(hashSetOf()) { category.normalizePattern(it) }
    }
    val validCustom = remember(declared, patternPolicy.custom, deniedKeys, category) {
        patternPolicy.custom.filter { rule ->
            category.normalizePattern(rule) !in deniedKeys && category.isCoveredBy(rule, declared)
        }.distinctBy { category.normalizePattern(it) }
    }
    val activeDeclared = remember(declared, deniedKeys, category) {
        declared.filter { category.normalizePattern(it) !in deniedKeys }
    }
    val hasWildcardDeclared = remember(declared, category) {
        declared.any { category.isWildcard(it) }
    }
    val activeAllWildcard = patternPolicy.enabled &&
        activeDeclared.any { isUnrestrictedWildcardPattern(category.normalizePattern(it)) }
    val totalActive = activeDeclared.size + validCustom.size

    val statusText = when {
        !patternPolicy.enabled -> "Blocked"
        totalActive == 0 -> "None allowed"
        activeAllWildcard && validCustom.isEmpty() -> "All ${category.unitPlural}"
        validCustom.isNotEmpty() -> "$totalActive allowed (${validCustom.size} custom)"
        activeDeclared.size < declared.size -> "${activeDeclared.size} of ${declared.size} allowed"
        declared.size == 1 -> "1 ${category.unitSingular}"
        else -> "${declared.size} ${category.unitPlural}"
    }
    val statusColor = when {
        !patternPolicy.enabled || totalActive == 0 -> colorScheme.error
        !patternPolicy.isDefault -> colorScheme.tertiary
        else -> colorScheme.onSurfaceVariant
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        TwoTargetPermissionHeaderRow(
            title = category.title,
            statusText = statusText,
            statusColor = statusColor,
            expanded = expanded,
            checked = patternPolicy.enabled,
            onToggleExpand = onToggleExpand,
            onToggleEnabled = onToggleEnabled,
        )

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = motionScheme.defaultEffectsSpec()),
        ) {
            PatternPermissionDetails(
                category = category,
                declared = declared,
                deniedKeys = deniedKeys,
                validCustom = validCustom,
                hasWildcardDeclared = hasWildcardDeclared,
                categoryEnabled = patternPolicy.enabled,
                onTogglePattern = onTogglePattern,
                onRemoveCustom = onRemoveCustom,
                onAddCustom = onAddCustom,
            )
        }
    }
}

@Composable
private fun PatternPermissionDetails(
    category: PermissionPatternCategory,
    declared: List<String>,
    deniedKeys: Set<String>,
    validCustom: List<String>,
    hasWildcardDeclared: Boolean,
    categoryEnabled: Boolean,
    onTogglePattern: (String) -> Unit,
    onRemoveCustom: (String) -> Unit,
    onAddCustom: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            color = colorScheme.outlineVariant.copy(alpha = 0.5f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        declared.forEachIndexed { index, rawPattern ->
            if (index > 0) {
                HorizontalDivider(
                    color = colorScheme.outlineVariant.copy(alpha = 0.25f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            val normalizedKey = category.normalizePattern(rawPattern)
            val isUnrestricted = isUnrestrictedWildcardPattern(normalizedKey)
            val allowed = categoryEnabled && normalizedKey !in deniedKeys
            val statusColorTarget = when {
                !categoryEnabled -> colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                allowed -> colorScheme.onSurfaceVariant
                else -> colorScheme.error.copy(alpha = 0.85f)
            }
            ExtensionPolicyCheckboxRow(
                title = if (isUnrestricted) "All ${category.unitPlural} (*)" else rawPattern,
                subtitle = when {
                    !categoryEnabled -> "Category blocked"
                    allowed -> "Allowed"
                    else -> "Revoked"
                },
                checked = allowed,
                enabled = categoryEnabled,
                titleMonospace = !isUnrestricted,
                subtitleColorTarget = statusColorTarget,
                onCheckedChange = { onTogglePattern(rawPattern) },
            )
        }

        validCustom.forEachIndexed { index, customRule ->
            if (declared.isNotEmpty() || index > 0) {
                HorizontalDivider(
                    color = colorScheme.outlineVariant.copy(alpha = 0.25f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            PatternCustomRuleRow(
                customRule = customRule,
                enabled = categoryEnabled,
                onRemove = { onRemoveCustom(customRule) },
            )
        }

        if (hasWildcardDeclared) {
            PatternAddCustomFooter(
                showDivider = declared.isNotEmpty() || validCustom.isNotEmpty(),
                unitSingular = category.unitSingular,
                enabled = categoryEnabled,
                onAddCustom = onAddCustom,
            )
        }
    }
}

@Composable
private fun PatternCustomRuleRow(
    customRule: String,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .alpha(if (enabled) 1f else 0.55f)
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = customRule,
                style = typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = colorScheme.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Custom rule",
                style = typography.labelSmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        IconButton(
            onClick = onRemove,
            enabled = enabled,
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_close_small),
                contentDescription = "Remove $customRule",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PatternAddCustomFooter(
    showDivider: Boolean,
    unitSingular: String,
    enabled: Boolean,
    onAddCustom: () -> Unit,
) {
    if (showDivider) {
        HorizontalDivider(
            color = colorScheme.outlineVariant.copy(alpha = 0.25f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(
            onClick = onAddCustom,
            enabled = enabled,
            colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.tertiary),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_add),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("Add $unitSingular")
        }
    }
}

@Composable
private fun CrossExtensionPermissionCard(
    declaredIds: List<String>,
    crossPolicy: EchoCrossExtensionPolicy,
    otherWasmExtensions: List<ManagedExtension>,
    installedWasmIds: Set<String>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdateCrossPolicy: ((EchoCrossExtensionPolicy) -> EchoCrossExtensionPolicy) -> Unit,
) {
    val nameById = remember(otherWasmExtensions) {
        otherWasmExtensions.associate { it.id to it.name }
    }
    val statusText = resolveCrossExtensionStatusText(
        declaredIds = declaredIds,
        crossPolicy = crossPolicy,
        installedWasmIds = installedWasmIds,
        nameById = nameById,
    )
    val isNoneAllowed = isCrossExtensionNoneAllowed(declaredIds, crossPolicy, installedWasmIds)
    val statusColor = when {
        !crossPolicy.enabled || isNoneAllowed -> colorScheme.error
        !crossPolicy.isDefault -> colorScheme.tertiary
        else -> colorScheme.onSurfaceVariant
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        TwoTargetPermissionHeaderRow(
            title = "Cross-extension access",
            statusText = statusText,
            statusColor = statusColor,
            expanded = expanded,
            checked = crossPolicy.enabled,
            onToggleExpand = onToggleExpand,
            onToggleEnabled = { enabled -> onUpdateCrossPolicy { it.copy(enabled = enabled) } },
        )

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = motionScheme.defaultEffectsSpec()),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    color = colorScheme.outlineVariant.copy(alpha = 0.5f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                if (declaredIds.isEmpty()) {
                    CrossExtensionWildcardDetails(
                        crossPolicy = crossPolicy,
                        otherWasmExtensions = otherWasmExtensions,
                        onUpdateCrossPolicy = onUpdateCrossPolicy,
                    )
                } else {
                    CrossExtensionDeclaredDetails(
                        declaredIds = declaredIds,
                        crossPolicy = crossPolicy,
                        nameById = nameById,
                        onUpdateCrossPolicy = onUpdateCrossPolicy,
                    )
                }
            }
        }
    }
}

private fun resolveCrossExtensionStatusText(
    declaredIds: List<String>,
    crossPolicy: EchoCrossExtensionPolicy,
    installedWasmIds: Set<String>,
    nameById: Map<String, String>,
): String {
    if (!crossPolicy.enabled) return "Blocked"
    if (declaredIds.isNotEmpty()) {
        val activeCount = declaredIds.count { it !in crossPolicy.deniedIds }
        return when {
            activeCount == 0 -> "None allowed"
            activeCount < declaredIds.size -> "$activeCount of ${declaredIds.size} allowed"
            declaredIds.size == 1 -> nameById[declaredIds.first()] ?: declaredIds.first()
            else -> "${declaredIds.size} extensions"
        }
    }
    if (crossPolicy.allowAny) {
        val blockedInstalled = crossPolicy.deniedIds.count { it in installedWasmIds }
        return if (blockedInstalled == 0) "Any extension" else "Any · $blockedInstalled blocked"
    }
    val allowedInstalled = (crossPolicy.allowedIds - crossPolicy.deniedIds).count { it in installedWasmIds }
    return if (allowedInstalled == 0) "None allowed" else "$allowedInstalled allowed"
}

@Composable
private fun CrossExtensionWildcardDetails(
    crossPolicy: EchoCrossExtensionPolicy,
    otherWasmExtensions: List<ManagedExtension>,
    onUpdateCrossPolicy: ((EchoCrossExtensionPolicy) -> EchoCrossExtensionPolicy) -> Unit,
) {
    val handleAllowAnyToggle: (Boolean) -> Unit = { nextAllowAny ->
        onUpdateCrossPolicy { current ->
            if (!nextAllowAny && current.allowedIds.isEmpty()) {
                val seeded = otherWasmExtensions.mapTo(linkedSetOf()) { it.id } - current.deniedIds
                current.copy(allowAny = false, allowedIds = seeded)
            } else {
                current.copy(allowAny = nextAllowAny)
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (crossPolicy.enabled) 1f else 0.55f)
            .toggleable(
                value = crossPolicy.allowAny,
                enabled = crossPolicy.enabled,
                role = Role.Switch,
                onValueChange = handleAllowAnyToggle,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Allow any extension",
                style = typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = if (crossPolicy.allowAny) {
                    "Uncheck extensions below to block them"
                } else {
                    "Only selected extensions below are allowed"
                },
                style = typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = crossPolicy.allowAny,
            onCheckedChange = null,
            enabled = crossPolicy.enabled,
            colors = extensionSecondarySwitchColors(),
        )
    }

    if (otherWasmExtensions.isEmpty()) {
        Text(
            text = "No other Wasm extensions installed.",
            style = typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
        return
    }

    otherWasmExtensions.forEach { target ->
        val allowed = crossPolicy.enabled && if (crossPolicy.allowAny) {
            target.id !in crossPolicy.deniedIds
        } else {
            target.id in crossPolicy.allowedIds && target.id !in crossPolicy.deniedIds
        }
        val statusColorTarget = when {
            !crossPolicy.enabled -> colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            allowed -> colorScheme.onSurfaceVariant
            else -> colorScheme.error.copy(alpha = 0.85f)
        }
        HorizontalDivider(
            color = colorScheme.outlineVariant.copy(alpha = 0.25f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        ExtensionPolicyCheckboxRow(
            title = target.name,
            subtitle = when {
                !crossPolicy.enabled -> "Category blocked"
                allowed -> target.id
                else -> "${target.id} · Blocked"
            },
            checked = allowed,
            enabled = crossPolicy.enabled,
            subtitleMonospace = true,
            subtitleColorTarget = statusColorTarget,
            onCheckedChange = {
                onUpdateCrossPolicy { current -> toggleWildcardCrossTarget(current, target.id) }
            },
        )
    }
}

private fun toggleWildcardCrossTarget(
    current: EchoCrossExtensionPolicy,
    targetId: String,
): EchoCrossExtensionPolicy {
    if (current.allowAny) {
        val nextDenied = if (targetId in current.deniedIds) {
            current.deniedIds - targetId
        } else {
            current.deniedIds + targetId
        }
        return current.copy(deniedIds = nextDenied)
    }
    val currentlyAllowed = targetId in current.allowedIds && targetId !in current.deniedIds
    return if (currentlyAllowed) {
        current.copy(allowedIds = current.allowedIds - targetId)
    } else {
        current.copy(
            allowedIds = current.allowedIds + targetId,
            deniedIds = current.deniedIds - targetId,
        )
    }
}

@Composable
private fun CrossExtensionDeclaredDetails(
    declaredIds: List<String>,
    crossPolicy: EchoCrossExtensionPolicy,
    nameById: Map<String, String>,
    onUpdateCrossPolicy: ((EchoCrossExtensionPolicy) -> EchoCrossExtensionPolicy) -> Unit,
) {
    declaredIds.forEachIndexed { index, targetId ->
        val allowed = crossPolicy.enabled && targetId !in crossPolicy.deniedIds
        val label = nameById[targetId] ?: targetId
        val statusColorTarget = when {
            !crossPolicy.enabled -> colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            allowed -> colorScheme.onSurfaceVariant
            else -> colorScheme.error.copy(alpha = 0.85f)
        }
        if (index > 0) {
            HorizontalDivider(
                color = colorScheme.outlineVariant.copy(alpha = 0.25f),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        ExtensionPolicyCheckboxRow(
            title = label,
            subtitle = when {
                !crossPolicy.enabled -> "Category blocked"
                allowed -> if (label != targetId) targetId else "Allowed"
                else -> "Blocked"
            },
            checked = allowed,
            enabled = crossPolicy.enabled,
            subtitleMonospace = label != targetId && allowed && crossPolicy.enabled,
            subtitleColorTarget = statusColorTarget,
            onCheckedChange = {
                onUpdateCrossPolicy { current ->
                    val nextDenied = if (targetId in current.deniedIds) {
                        current.deniedIds - targetId
                    } else {
                        current.deniedIds + targetId
                    }
                    current.copy(deniedIds = nextDenied)
                }
            },
        )
    }
}

@Composable
internal fun AddPermissionPatternDialog(
    category: PermissionPatternCategory,
    declared: List<String>,
    patternPolicy: EchoPatternPermissionPolicy,
    errorMessage: String?,
    onErrorChange: (String?) -> Unit,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
) {
    val inputState = remember(category) { TextFieldState() }

    fun submit() {
        val raw = inputState.text.toString().trim()
        val normalized = category.normalizePattern(raw)
        val valid = if (category.isEndpoint) {
            EchoPermissionEnforcer.isValidEndpointPattern(raw)
        } else {
            EchoPermissionEnforcer.isValidHostPattern(raw)
        }
        val declaredKeys = declared.mapTo(hashSetOf()) { category.normalizePattern(it) }
        val deniedKeys = patternPolicy.denied.mapTo(hashSetOf()) { category.normalizePattern(it) }
        val customKeys = patternPolicy.custom.mapTo(hashSetOf()) { category.normalizePattern(it) }
        when {
            raw.isEmpty() || !valid -> {
                onErrorChange("Enter a valid ${category.unitSingular} pattern")
            }
            !category.isCoveredBy(raw, declared) -> {
                onErrorChange("Must fit within declared ${category.unitPlural}")
            }
            normalized in declaredKeys || (normalized in customKeys && normalized !in deniedKeys) -> {
                onErrorChange("Already listed")
            }
            else -> onAdd(normalized)
        }
    }

    EchoAlertDialog(
        title = "Allow ${category.unitSingular}",
        onDismiss = onDismiss,
    ) {
        Text(
            text = "Must fit a declared wildcard. Disable the wildcard chip to allow only added rules.",
            style = typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            state = inputState,
            placeholder = { Text(category.placeholder) },
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = typography.bodyLarge.copy(
                fontFamily = FontFamily.Monospace,
                lineHeightStyle = EchoTextFieldLineHeightStyle,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = { submit() },
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colorScheme.tertiary,
                cursorColor = colorScheme.tertiary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        errorMessage?.let { err ->
            Text(
                text = err,
                style = typography.bodySmall,
                color = colorScheme.error,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.secondary),
            ) { Text("Cancel") }
            Button(
                onClick = ::submit,
                enabled = inputState.text.isNotBlank(),
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.tertiary,
                    contentColor = colorScheme.onTertiary,
                ),
            ) {
                Text("Add")
            }
        }
    }
}
