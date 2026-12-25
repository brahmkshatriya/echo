package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ConflictingLinkApp
import dev.brahmkshatriya.echo.app.extensions.ExtensionLinkPolicy
import dev.brahmkshatriya.echo.app.extensions.LinkOpenerStatus
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.echoLazyItemAnimation
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.manifest.EchoLinkRule
import dev.brahmkshatriya.echo.manifest.canonicalizeLinkRules
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_download
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_language
import echo.client.generated.resources.ic_link
import echo.client.generated.resources.ic_open_in_new
import org.jetbrains.compose.resources.painterResource

@Immutable
private data class DisplayLinkGroup(
    val label: String,
    val host: String?,
    val schemesLabel: String,
    val isHttpOrHttps: Boolean,
    val rules: List<EchoLinkRule>,
)

private fun buildDisplayLinkGroups(declared: List<EchoLinkRule>): List<DisplayLinkGroup> {
    val canonical = canonicalizeLinkRules(declared)
    if (canonical.isEmpty()) return emptyList()

    val [httpRules, customRules] = canonical.partition { it.isHttpOrHttps }

    val webGroups = httpRules
        .groupBy { it.host.orEmpty() to it.pathPrefix.orEmpty() }
        .entries
        .sortedWith(compareBy({ it.key.first }, { it.key.second }))
        .map { [hostAndPrefix, rules] ->
            val [host, prefix] = hostAndPrefix
            DisplayLinkGroup(
                label = "$host$prefix",
                host = host.takeIf { it.isNotBlank() }?.lowercase(),
                schemesLabel = rules.map { "${it.scheme}://" }.distinct().joinToString(" · "),
                isHttpOrHttps = true,
                rules = rules,
            )
        }

    val customGroups = customRules
        .sortedWith(compareBy({ it.scheme }, { it.host.orEmpty() }, { it.pathPrefix.orEmpty() }))
        .map { rule ->
            DisplayLinkGroup(
                label = "${rule.scheme}://${rule.host.orEmpty()}${rule.pathPrefix.orEmpty()}",
                host = null,
                schemesLabel = "${rule.scheme}://",
                isHttpOrHttps = false,
                rules = listOf(rule),
            )
        }

    return webGroups + customGroups
}

internal fun LazyListScope.extensionExternalLinksSection(
    listState: LazyListState,
    cardColors: CardColors,
    warningCardColors: CardColors,
    extension: ManagedExtension,
    linkOpenerStatus: LinkOpenerStatus,
    isBuildingLinkOpener: Boolean,
    onUpdatePolicy: ((ExtensionLinkPolicy) -> ExtensionLinkPolicy) -> Unit,
    onResetPolicy: () -> Unit,
    onInstallOrUpdateLinkOpener: () -> Unit,
    onOpenDefaultLinkSettings: (packageName: String?) -> Unit,
) {
    val enabledHttpHosts = extension.enabledLinks
        .filter { it.isHttpOrHttps && !it.host.isNullOrBlank() }
        .map { it.host!!.lowercase() }
        .distinct()
    val unapprovedHttpHosts = enabledHttpHosts.filterNot { it in linkOpenerStatus.approvedHttpHosts }
    val hasAnyEnabledLinks = extension.enabledLinks.isNotEmpty()
    val hasDeclaredHttpLinks = extension.links.any { it.isHttpOrHttps }

    val showWarningCard = when {
        linkOpenerStatus.requiresUserInstall ->
            linkOpenerStatus.needsUpdate || unapprovedHttpHosts.isNotEmpty()
        linkOpenerStatus.supported -> hasDeclaredHttpLinks
        else -> true
    }

    item(key = "detail-links-spacer", contentType = "spacer") {
        Spacer(
            Modifier
                .height(12.dp)
                .echoLazyItemAnimation(this),
        )
    }
    item(key = "detail-links-header", contentType = "section-header") {
        EchoSectionHeader(
            title = "External links",
            modifier = Modifier
                .echoLazyItemAnimation(this)
                .stickyHeaderEdgeMask(
                    state = listState,
                    key = "detail-links-header",
                    clipAfterContentPadding = true,
                ),
        )
    }

    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
        animateItems = true,
    ) {
        card(
            key = "detail-external-links",
            contentType = "external-links",
            colors = cardColors,
            modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
        ) {
            ExternalLinksConfigCard(
                extension = extension,
                linkOpenerStatus = linkOpenerStatus,
                onUpdatePolicy = onUpdatePolicy,
                onResetPolicy = onResetPolicy,
            )
        }

        if (showWarningCard) {
            card(
                key = "detail-external-links-warning",
                contentType = "external-links-warning",
                colors = warningCardColors,
                modifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding),
            ) {
                ExternalLinksWarningContent(
                    linkOpenerStatus = linkOpenerStatus,
                    enabledHttpHosts = enabledHttpHosts,
                    unapprovedHttpHosts = unapprovedHttpHosts,
                    hasAnyEnabledLinks = hasAnyEnabledLinks,
                    isBuildingLinkOpener = isBuildingLinkOpener,
                    onInstallOrUpdateLinkOpener = onInstallOrUpdateLinkOpener,
                    onOpenDefaultLinkSettings = onOpenDefaultLinkSettings,
                )
            }
        }
    }
}

@Composable
private fun ExternalLinksConfigCard(
    extension: ManagedExtension,
    linkOpenerStatus: LinkOpenerStatus,
    onUpdatePolicy: ((ExtensionLinkPolicy) -> ExtensionLinkPolicy) -> Unit,
    onResetPolicy: () -> Unit,
) {
    val groups = remember(extension.links) { buildDisplayLinkGroups(extension.links) }
    val policy = extension.linkPolicy
    val enabledGroupCount = remember(groups, policy) {
        if (!policy.enabled) 0 else groups.count { g -> g.rules.any { it !in policy.disabledRules } }
    }

    val summaryText = when {
        !policy.enabled -> "Disabled"
        enabledGroupCount == 0 -> "No links enabled"
        enabledGroupCount < groups.size -> "$enabledGroupCount of ${groups.size} links enabled"
        groups.size == 1 -> "1 link enabled"
        else -> "${groups.size} links enabled"
    }
    val summaryColor = when {
        !policy.enabled || enabledGroupCount == 0 -> colorScheme.error
        !policy.isDefault -> colorScheme.tertiary
        else -> colorScheme.onSurfaceVariant
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = policy.enabled,
                    role = Role.Switch,
                    onValueChange = { enabled -> onUpdatePolicy { current -> current.copy(enabled = enabled) } },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_link),
                contentDescription = null,
                tint = when {
                    !policy.enabled || enabledGroupCount == 0 -> colorScheme.error
                    !policy.isDefault -> colorScheme.tertiary
                    else -> colorScheme.secondary
                },
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Open external links",
                    style = typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = summaryText,
                    style = typography.bodySmall,
                    color = summaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = policy.enabled,
                onCheckedChange = null,
                colors = extensionSecondarySwitchColors(),
            )
        }

        AnimatedVisibility(
            visible = policy.enabled,
            enter = expandVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(animationSpec = motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = motionScheme.defaultEffectsSpec()),
        ) {
            ExternalLinkGroupsBody(
                groups = groups,
                policy = policy,
                linkOpenerStatus = linkOpenerStatus,
                onUpdatePolicy = onUpdatePolicy,
                onResetPolicy = onResetPolicy,
            )
        }
    }
}

@Composable
private fun ExternalLinkGroupsBody(
    groups: List<DisplayLinkGroup>,
    policy: ExtensionLinkPolicy,
    linkOpenerStatus: LinkOpenerStatus,
    onUpdatePolicy: ((ExtensionLinkPolicy) -> ExtensionLinkPolicy) -> Unit,
    onResetPolicy: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        groups.forEachIndexed { index, group ->
            if (index > 0) {
                HorizontalDivider(
                    color = colorScheme.outlineVariant.copy(alpha = 0.25f),
                    modifier = Modifier.padding(start = 46.dp, end = 16.dp),
                )
            }
            ExternalLinkGroupRow(
                group = group,
                policy = policy,
                linkOpenerStatus = linkOpenerStatus,
                onUpdatePolicy = onUpdatePolicy,
            )
        }
        if (!policy.isDefault) {
            ExtensionResetDefaultsFooter(onReset = onResetPolicy)
        }
    }
}

@Composable
private fun ExternalLinkGroupRow(
    group: DisplayLinkGroup,
    policy: ExtensionLinkPolicy,
    linkOpenerStatus: LinkOpenerStatus,
    onUpdatePolicy: ((ExtensionLinkPolicy) -> ExtensionLinkPolicy) -> Unit,
) {
    val isGroupEnabled = group.rules.any { it !in policy.disabledRules }
    val needsSystemApproval = isGroupEnabled &&
        group.isHttpOrHttps &&
        group.host != null &&
        linkOpenerStatus.requiresUserInstall &&
        linkOpenerStatus.installed &&
        !linkOpenerStatus.needsUpdate &&
        group.host !in linkOpenerStatus.approvedHttpHosts
    val claimedBy = if (needsSystemApproval) {
        linkOpenerStatus.claimedHttpHosts[group.host]
    } else {
        null
    }

    val iconTint by animateColorAsState(
        targetValue = when {
            !isGroupEnabled -> colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            claimedBy != null -> colorScheme.error
            needsSystemApproval -> colorScheme.tertiary
            else -> colorScheme.secondary
        },
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "Link row icon tint",
    )
    val statusColorTarget = when {
        !isGroupEnabled -> colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        claimedBy != null -> colorScheme.error
        needsSystemApproval -> colorScheme.tertiary
        else -> colorScheme.onSurfaceVariant
    }
    val statusText = when {
        !isGroupEnabled -> "Disabled"
        claimedBy != null -> "Opened by ${claimedBy.label}"
        needsSystemApproval -> "Needs approval in Default links"
        group.isHttpOrHttps -> group.schemesLabel
        else -> "Custom protocol"
    }

    ExtensionPolicyCheckboxRow(
        title = group.label,
        subtitle = statusText,
        checked = isGroupEnabled,
        titleMonospace = true,
        subtitleColorTarget = statusColorTarget,
        minHeight = 48.dp,
        verticalPadding = 10.dp,
        leadingContent = {
            Icon(
                painter = painterResource(
                    if (group.isHttpOrHttps) Res.drawable.ic_language else Res.drawable.ic_link,
                ),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        },
        onCheckedChange = { checked ->
            val ruleSet = group.rules.toSet()
            onUpdatePolicy { current ->
                val nextDisabled = if (checked) {
                    current.disabledRules - ruleSet
                } else {
                    current.disabledRules + group.rules
                }
                current.copy(disabledRules = nextDisabled)
            }
        },
    )
}

private fun resolveExternalLinksWarningCopy(
    linkOpenerStatus: LinkOpenerStatus,
    enabledHttpHosts: List<String>,
    unapprovedHttpHosts: List<String>,
    claimedApps: List<ConflictingLinkApp>,
    claimedHosts: List<String>,
    otherUnapprovedHosts: List<String>,
    hasAnyEnabledLinks: Boolean,
): Pair<String, String> = when {
    linkOpenerStatus.requiresUserInstall -> when {
        !linkOpenerStatus.installed && hasAnyEnabledLinks ->
            "Echo Link Opener required" to
                "Install Echo Link Opener to open these links from other apps. On Android 12+, also enable supported web addresses in Default links."

        linkOpenerStatus.needsUpdate ->
            "Echo Link Opener needs an update" to if (unapprovedHttpHosts.isNotEmpty()) {
                "Your link settings changed. Update Echo Link Opener to apply them, and make sure web addresses are enabled in Default links."
            } else {
                "Your link settings changed. Update Echo Link Opener to apply them."
            }

        claimedApps.isNotEmpty() && otherUnapprovedHosts.isEmpty() -> {
            val singleApp = claimedApps.singleOrNull()
            if (singleApp != null) {
                val scopePhrase = if (claimedHosts.size >= enabledHttpHosts.size) {
                    "these web links"
                } else {
                    "${claimedHosts.size} of ${enabledHttpHosts.size} web links (${claimedHosts.joinToString(", ")})"
                }
                "Links currently opened by ${singleApp.label}" to
                    "${singleApp.label} is set to open $scopePhrase. Turn off \"Open supported links\" in ${singleApp.label}'s Default links, then enable them in Echo Link Opener."
            } else {
                val appNames = claimedApps.joinToString(", ") { it.label }
                "Links currently opened by other apps" to
                    "$appNames currently open ${claimedHosts.joinToString(", ")}. Turn off \"Open supported links\" in their Default links, then enable them in Echo Link Opener."
            }
        }

        claimedApps.isNotEmpty() -> {
            val appNames = claimedApps.joinToString(", ") { it.label }
            val verb = if (claimedApps.size == 1) "opens" else "open"
            "System approval required for web links" to
                "$appNames currently $verb ${claimedHosts.joinToString(", ")}. Turn off \"Open supported links\" there first, then enable ${unapprovedHttpHosts.joinToString(", ")} in Echo Link Opener's Default links."
        }

        else ->
            "System approval required for web links" to if (unapprovedHttpHosts.size >= enabledHttpHosts.size) {
                "Android doesn't automatically approve locally built link handlers. Open Default links for Echo Link Opener and enable the web addresses you want Echo to open."
            } else {
                "${unapprovedHttpHosts.size} of ${enabledHttpHosts.size} web links still need approval in Default links (${unapprovedHttpHosts.joinToString(", ")})."
            }
    }

    linkOpenerStatus.supported ->
        "Web links aren't registered with the OS" to
            "On desktop, only custom protocol links register automatically with the system. Web links (http/https) only open inside Echo."

    else ->
        "Automatic link opening unavailable" to
            "This platform doesn't support automatic OS link interception for extensions."
}

@Composable
private fun ExternalLinksWarningContent(
    linkOpenerStatus: LinkOpenerStatus,
    enabledHttpHosts: List<String>,
    unapprovedHttpHosts: List<String>,
    hasAnyEnabledLinks: Boolean,
    isBuildingLinkOpener: Boolean,
    onInstallOrUpdateLinkOpener: () -> Unit,
    onOpenDefaultLinkSettings: (packageName: String?) -> Unit,
) {
    val claimedEntries = unapprovedHttpHosts.mapNotNull { host ->
        linkOpenerStatus.claimedHttpHosts[host]?.let { host to it }
    }
    val claimedApps = claimedEntries.map { it.second }.distinctBy { it.packageName }
    val claimedHosts = claimedEntries.map { it.first }
    val otherUnapprovedHosts = unapprovedHttpHosts.filterNot { it in linkOpenerStatus.claimedHttpHosts }

    val [title, body] = resolveExternalLinksWarningCopy(
        linkOpenerStatus = linkOpenerStatus,
        enabledHttpHosts = enabledHttpHosts,
        unapprovedHttpHosts = unapprovedHttpHosts,
        claimedApps = claimedApps,
        claimedHosts = claimedHosts,
        otherUnapprovedHosts = otherUnapprovedHosts,
        hasAnyEnabledLinks = hasAnyEnabledLinks,
    )

    val showInstallButton = linkOpenerStatus.requiresUserInstall && linkOpenerStatus.needsUpdate
    val showDefaultLinksButton = linkOpenerStatus.requiresUserInstall &&
        linkOpenerStatus.installed &&
        unapprovedHttpHosts.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_info),
                contentDescription = null,
                tint = colorScheme.tertiary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                )
                Text(
                    text = body,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }

        if (showInstallButton || showDefaultLinksButton) {
            ExternalLinksWarningActions(
                installed = linkOpenerStatus.installed,
                showInstallButton = showInstallButton,
                showDefaultLinksButton = showDefaultLinksButton,
                claimedApps = claimedApps,
                isBuildingLinkOpener = isBuildingLinkOpener,
                onInstallOrUpdateLinkOpener = onInstallOrUpdateLinkOpener,
                onOpenDefaultLinkSettings = onOpenDefaultLinkSettings,
            )
        }
    }
}

@Composable
private fun ExternalLinksWarningActions(
    installed: Boolean,
    showInstallButton: Boolean,
    showDefaultLinksButton: Boolean,
    claimedApps: List<ConflictingLinkApp>,
    isBuildingLinkOpener: Boolean,
    onInstallOrUpdateLinkOpener: () -> Unit,
    onOpenDefaultLinkSettings: (packageName: String?) -> Unit,
) {
    val showConflictingAppButtons = showDefaultLinksButton && !showInstallButton && claimedApps.isNotEmpty()
    val defaultLinksIsSecondary = showInstallButton || showConflictingAppButtons

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showInstallButton) {
            FilledTonalButton(
                onClick = onInstallOrUpdateLinkOpener,
                enabled = !isBuildingLinkOpener,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colorScheme.tertiaryContainer,
                    contentColor = colorScheme.onTertiaryContainer,
                    disabledContainerColor = colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                    disabledContentColor = colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                if (isBuildingLinkOpener) {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = LocalContentColor.current,
                    )
                } else {
                    Icon(
                        painter = painterResource(Res.drawable.ic_download),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(if (installed) "Update" else "Install")
            }
        }
        if (showConflictingAppButtons) {
            claimedApps.forEach { app ->
                LinkSettingsButton(
                    label = "${app.label} links",
                    secondary = false,
                    onClick = { onOpenDefaultLinkSettings(app.packageName) },
                )
            }
        }
        if (showDefaultLinksButton) {
            LinkSettingsButton(
                label = "Default links",
                secondary = defaultLinksIsSecondary,
                onClick = { onOpenDefaultLinkSettings(null) },
            )
        }
    }
}

@Composable
private fun LinkSettingsButton(
    label: String,
    secondary: Boolean,
    onClick: () -> Unit,
) {
    if (secondary) {
        OutlinedButton(
            onClick = onClick,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = colorScheme.tertiary,
            ),
            border = BorderStroke(1.dp, colorScheme.tertiary.copy(alpha = 0.45f)),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_open_in_new),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(label)
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colorScheme.tertiaryContainer,
                contentColor = colorScheme.onTertiaryContainer,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_open_in_new),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(label)
        }
    }
}
