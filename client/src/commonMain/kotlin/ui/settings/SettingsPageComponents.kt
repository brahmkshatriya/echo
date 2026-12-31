package dev.brahmkshatriya.echo.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardElevation
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_NAME
import dev.brahmkshatriya.echo.app.platform.ECHO_APP_VERSION
import dev.brahmkshatriya.echo.app.ui.components.AccountAvatar
import dev.brahmkshatriya.echo.app.ui.components.EchoSectionHeader
import dev.brahmkshatriya.echo.app.ui.components.ExtensionIcon
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.extensions.resolveExtensionAccountSummary
import echo.client.generated.resources.Res
import echo.client.generated.resources.art_shivam
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_chevron_right
import echo.client.generated.resources.ic_discord
import echo.client.generated.resources.ic_extension
import echo.client.generated.resources.ic_favorite_filled
import echo.client.generated.resources.ic_github
import echo.client.generated.resources.ic_keyboard_arrow_down
import echo.client.generated.resources.ic_login
import echo.client.generated.resources.ic_more_horiz
import echo.client.generated.resources.ic_palette
import echo.client.generated.resources.ic_person
import echo.client.generated.resources.ic_play_circle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private const val ECHO_REPO_URL = "https://github.com/brahmkshatriya/echo"
private const val ECHO_CONTRIBUTORS_URL = "https://github.com/brahmkshatriya/echo/graphs/contributors"
private const val ECHO_DONATE_URL = "https://ko-fi.com/brahmkshatriya"
private const val ECHO_DISCORD_URL = "https://discord.gg/J3WvbBUU8Z"
private const val ECHO_AUTHOR_URL = "https://github.com/brahmkshatriya"

internal fun LazyListScope.settingsPageListContent(
    listState: LazyListState,
    selectedExtension: ManagedExtension?,
    platformName: String,
    cardColors: CardColors,
    donateColors: CardColors,
    transparentCardColors: CardColors,
    cardElevation: CardElevation,
    socialContainerColor: Color,
    onAccountAction: () -> Unit,
    onManageExtension: () -> Unit,
    onOpenSection: (AppSettingsSection) -> Unit,
    onOpenExtensions: () -> Unit,
    onAddExtension: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onCopyVersion: () -> Unit,
) {
    val cardModifier = Modifier.padding(horizontal = MaterialGroupDefaults.HorizontalPadding)
    val showAccountCard = selectedExtension != null &&
        (selectedExtension.accounts.isNotEmpty() || (selectedExtension.isLoaded && selectedExtension.authMethods.isNotEmpty()))
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        if (showAccountCard) {
            card(
                key = "settings-account-hero",
                contentType = "settings-account-hero",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsAccountRow(
                    extension = selectedExtension,
                    onAccountAction = onAccountAction,
                )
            }
            card(
                key = "settings-active-extension-strip",
                contentType = "settings-active-extension-strip",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsActiveExtensionStrip(
                    extension = selectedExtension,
                    onClick = onManageExtension,
                )
            }
        } else if (selectedExtension != null) {
            card(
                key = "settings-active-extension-hero",
                contentType = "settings-active-extension-hero",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsActiveExtensionHeroCard(
                    extension = selectedExtension,
                    onClick = onManageExtension,
                )
            }
        } else {
            card(
                key = "settings-no-extension-hero",
                contentType = "settings-no-extension-hero",
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SettingsNoExtensionHeroCard(onClick = onManageExtension)
            }
        }
    }
    item(key = "settings-section-spacer", contentType = "spacer") {
        Spacer(Modifier.height(12.dp))
    }
    item(key = "settings-section-header", contentType = "section-header") {
        EchoSectionHeader(
            title = "Settings",
            modifier = Modifier.stickyHeaderEdgeMask(
                state = listState,
                key = "settings-section-header",
                clipAfterContentPadding = true,
            ),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        card(
            key = "settings-player",
            contentType = "settings-nav-row",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_play_circle,
                title = "Player",
                subtitle = null,
                onClick = { onOpenSection(AppSettingsSection.Player) },
            )
        }
        card(
            key = "settings-look",
            contentType = "settings-nav-row",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_palette,
                title = "Look and Feel",
                subtitle = null,
                onClick = { onOpenSection(AppSettingsSection.LookAndFeel) },
            )
        }
        card(
            key = "settings-other",
            contentType = "settings-nav-row",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_more_horiz,
                title = "Other",
                subtitle = null,
                onClick = { onOpenSection(AppSettingsSection.Other) },
            )
        }
    }
    item(key = "settings-extensions-spacer", contentType = "spacer") {
        Spacer(Modifier.height(12.dp))
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
    ) {
        card(
            key = "settings-extensions",
            contentType = "settings-extensions-split",
            colors = transparentCardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsExtensionsSplitRow(
                cardColor = cardColors.containerColor,
                contentTint = cardColors.contentColor,
                onOpenExtensions = onOpenExtensions,
                onAddExtension = onAddExtension,
            )
        }
    }
    item(key = "settings-about-spacer", contentType = "spacer") {
        Spacer(Modifier.height(12.dp))
    }
    item(key = "settings-about-header", contentType = "section-header") {
        EchoSectionHeader(
            title = "About",
            modifier = Modifier.stickyHeaderEdgeMask(
                state = listState,
                key = "settings-about-header",
                clipAfterContentPadding = true,
            ),
        )
    }
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = MaterialGroupDefaults.OuterRadius,
        gap = MaterialGroupDefaults.CardGap,
    ) {
        card(
            key = "settings-contributors",
            contentType = "settings-nav-row",
            colors = cardColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_person,
                title = "Contributors",
                subtitle = null,
                onClick = { onOpenExternalUrl(ECHO_CONTRIBUTORS_URL) },
            )
        }
        card(
            key = "settings-donate",
            contentType = "settings-nav-row",
            colors = donateColors,
            elevation = cardElevation,
            modifier = cardModifier,
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_favorite_filled,
                title = "Donate",
                subtitle = null,
                contentTint = colorScheme.onSecondaryContainer,
                onClick = { onOpenExternalUrl(ECHO_DONATE_URL) },
            )
        }
    }
    item(key = "settings-socials-spacer", contentType = "spacer") {
        Spacer(Modifier.height(18.dp))
    }
    item(key = "settings-socials", contentType = "settings-socials") {
        SettingsSocialButtonsRow(
            containerColor = socialContainerColor,
            onDiscord = { onOpenExternalUrl(ECHO_DISCORD_URL) },
            onGithub = { onOpenExternalUrl(ECHO_REPO_URL) },
            modifier = Modifier.stickyHeaderEdgeMask(
                state = listState,
                key = "settings-socials",
                clipAfterContentPadding = true,
            ),
        )
    }
    item(key = "settings-footer", contentType = "settings-footer") {
        SettingsFooter(
            versionLabel = "$ECHO_APP_NAME $ECHO_APP_VERSION · $platformName",
            onCopyVersion = onCopyVersion,
            onAuthorClick = { onOpenExternalUrl(ECHO_AUTHOR_URL) },
            modifier = Modifier.stickyHeaderEdgeMask(
                state = listState,
                key = "settings-footer",
                clipAfterContentPadding = true,
            ),
        )
    }
}

@Composable
private fun SettingsAccountRow(
    extension: ManagedExtension,
    onAccountAction: () -> Unit,
) {
    val summary = resolveExtensionAccountSummary(extension = extension)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onAccountAction)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AccountAvatar(
            account = summary.activeAccount,
            incognito = summary.isIncognito,
            size = 48.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = summary.title,
                style = typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary.subtitle != null) {
                Text(
                    text = summary.subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (summary.hasSavedAccounts) {
            FilledTonalIconButton(
                onClick = onAccountAction,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(width = 36.dp, height = 44.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                    contentDescription = "Switch account",
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            FilledTonalButton(
                onClick = onAccountAction,
                shapes = ButtonDefaults.shapes(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_login),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Sign in")
            }
        }
    }
}

@Composable
private fun SettingsActiveExtensionStrip(
    extension: ManagedExtension,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ExtensionIcon(
            extension = extension,
            modifier = Modifier
                .size(26.dp)
                .clip(Circle.toShape()),
            fallbackIconSize = 15.dp,
        )
        Text(
            text = extension.name,
            style = typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        extension.version.takeIf(String::isNotBlank)?.let { version ->
            Text(
                text = "v$version",
                style = typography.labelMedium,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Icon(
            painter = painterResource(Res.drawable.ic_chevron_right),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsActiveExtensionHeroCard(
    extension: ManagedExtension,
    onClick: () -> Unit,
) {
    SettingsHeroCardRow(
        title = extension.name,
        subtitle = extension.version.takeIf(String::isNotBlank)?.let { "v$it" },
        onClick = onClick,
    ) {
        ExtensionIcon(
            extension = extension,
            modifier = Modifier
                .size(44.dp)
                .clip(Circle.toShape()),
            fallbackIconSize = 22.dp,
        )
    }
}

@Composable
private fun SettingsNoExtensionHeroCard(onClick: () -> Unit) {
    SettingsHeroCardRow(
        title = "No active extension",
        subtitle = "Tap to pick or install one",
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(Circle.toShape())
                .background(colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_extension),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun SettingsHeroCardRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        leading()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            painter = painterResource(Res.drawable.ic_chevron_right),
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsExtensionsSplitRow(
    cardColor: Color,
    contentTint: Color,
    onOpenExtensions: () -> Unit,
    onAddExtension: () -> Unit,
) {
    val innerCorner = MaterialGroupDefaults.CardGap * 2
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp),
        horizontalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = cardColor,
            contentColor = contentTint,
            shape = RoundedCornerShape(
                topStart = MaterialGroupDefaults.OuterRadius,
                bottomStart = MaterialGroupDefaults.OuterRadius,
                topEnd = innerCorner,
                bottomEnd = innerCorner,
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            SettingsNavigationRow(
                icon = Res.drawable.ic_extension,
                title = "Extensions",
                subtitle = null,
                onClick = onOpenExtensions,
            )
        }
        Surface(
            onClick = onAddExtension,
            color = colorScheme.primaryContainer,
            contentColor = colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(
                topStart = innerCorner,
                bottomStart = innerCorner,
                topEnd = MaterialGroupDefaults.OuterRadius,
                bottomEnd = MaterialGroupDefaults.OuterRadius,
            ),
            modifier = Modifier.fillMaxHeight(),
        ) {
            Box(
                modifier = Modifier.padding(start = 16.dp, end = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_add),
                    contentDescription = "Add extension",
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
internal fun SettingsNavigationRow(
    icon: DrawableResource,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    contentTint: Color = colorScheme.onSurface,
    showChevron: Boolean = true,
    enabled: Boolean = true,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val subTint = if (contentTint == colorScheme.onSurface) {
        colorScheme.onSurfaceVariant
    } else {
        contentTint.copy(alpha = 0.8f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = contentTint,
            modifier = Modifier.size(22.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = contentTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySmall,
                    color = subTint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingContent != null) {
            trailingContent()
        } else if (showChevron) {
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_right),
                contentDescription = null,
                tint = subTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SettingsSocialButtonsRow(
    containerColor: Color,
    onDiscord: () -> Unit,
    onGithub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsSocialButton(
            icon = Res.drawable.ic_discord,
            contentDescription = "Discord",
            containerColor = containerColor,
            onClick = onDiscord,
        )
        SettingsSocialButton(
            icon = Res.drawable.ic_github,
            contentDescription = "GitHub",
            containerColor = containerColor,
            onClick = onGithub,
        )
    }
}

@Composable
private fun SettingsSocialButton(
    icon: DrawableResource,
    contentDescription: String,
    containerColor: Color,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = containerColor,
            contentColor = colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize().padding(8.dp),
        )
    }
}

@Composable
private fun SettingsFooter(
    versionLabel: String,
    onCopyVersion: () -> Unit,
    onAuthorClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = versionLabel,
            style = typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(100))
                .clickable(onClick = onCopyVersion)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onAuthorClick)
                .semantics {
                    role = Role.Button
                    contentDescription = "brahmkshatriya"
                }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.art_shivam),
                contentDescription = null,
                tint = colorScheme.onSurface.copy(alpha = 0.33f),
                modifier = Modifier.size(44.dp),
            )
        }
    }
}
