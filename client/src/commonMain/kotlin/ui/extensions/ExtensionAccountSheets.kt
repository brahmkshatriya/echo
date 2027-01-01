package dev.brahmkshatriya.echo.app.ui.extensions

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.extensions.ManagedExtension
import dev.brahmkshatriya.echo.app.ui.components.AccountAvatar
import dev.brahmkshatriya.echo.app.ui.components.EchoModalBottomSheet
import dev.brahmkshatriya.echo.app.ui.components.EchoSelectableOptionRow
import dev.brahmkshatriya.echo.app.ui.components.EchoSheetHeader
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.app.ui.components.outlinedGroupItemShape
import dev.brahmkshatriya.echo.models.Account
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_account_circle
import echo.client.generated.resources.ic_add
import echo.client.generated.resources.ic_incognito
import echo.client.generated.resources.ic_login
import echo.client.generated.resources.ic_logout
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun ExtensionAccountCardContent(
    extension: ManagedExtension,
    isAuthenticating: Boolean,
    onSignIn: () -> Unit,
    onSwitchAccount: () -> Unit,
    onIncognito: () -> Unit,
    onSignOut: (Account) -> Unit,
    isBusy: Boolean = false,
) {
    val summary = resolveExtensionAccountSummary(
        extension = extension,
        activeFallbackSubtitle = extension.name,
        signedOutSubtitle = "Sign in to access personal feeds and library",
    )
    val activeAccount = summary.activeAccount
    val canSignIn = extension.isLoaded && extension.authMethods.isNotEmpty() && !isAuthenticating && !isBusy

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AccountAvatar(
                account = activeAccount,
                incognito = summary.isIncognito,
                size = 52.dp,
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
                Text(
                    text = summary.subtitle.orEmpty(),
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        ExtensionAccountActionsRow(
            activeAccount = activeAccount,
            hasSavedAccounts = summary.hasSavedAccounts,
            canSignIn = canSignIn,
            isAuthenticating = isAuthenticating,
            isBusy = isBusy,
            onSignIn = onSignIn,
            onSwitchAccount = onSwitchAccount,
            onIncognito = onIncognito,
            onSignOut = onSignOut,
        )
    }
}

@Composable
private fun ExtensionAccountActionsRow(
    activeAccount: Account?,
    hasSavedAccounts: Boolean,
    canSignIn: Boolean,
    isAuthenticating: Boolean,
    isBusy: Boolean,
    onSignIn: () -> Unit,
    onSwitchAccount: () -> Unit,
    onIncognito: () -> Unit,
    onSignOut: (Account) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (activeAccount == null) {
            AccountSignInButton(
                enabled = canSignIn,
                isAuthenticating = isAuthenticating,
                onClick = onSignIn,
            )
        }

        if (hasSavedAccounts) {
            AccountActionOutlinedButton(
                iconRes = Res.drawable.ic_account_circle,
                label = "Switch account",
                enabled = !isBusy,
                onClick = onSwitchAccount,
            )
        }

        if (activeAccount != null) {
            AccountActionOutlinedButton(
                iconRes = Res.drawable.ic_incognito,
                label = "Incognito",
                enabled = !isBusy,
                onClick = onIncognito,
            )
            AccountActionOutlinedButton(
                iconRes = Res.drawable.ic_logout,
                label = "Sign out",
                enabled = !isBusy,
                onClick = { onSignOut(activeAccount) },
            )
        }
    }
}

@Composable
private fun AccountSignInButton(
    enabled: Boolean,
    isAuthenticating: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.filledTonalButtonColors(
            disabledContainerColor = if (isAuthenticating) {
                colorScheme.secondaryContainer.copy(alpha = 0.6f)
            } else {
                colorScheme.onSurface.copy(alpha = 0.12f)
            },
            disabledContentColor = if (isAuthenticating) {
                colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
            } else {
                colorScheme.onSurface.copy(alpha = 0.38f)
            },
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        if (isAuthenticating) {
            LoadingIndicator(
                modifier = Modifier.size(20.dp),
                color = LocalContentColor.current,
            )
        } else {
            Icon(
                painter = painterResource(Res.drawable.ic_login),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text("Sign in")
    }
}

@Composable
private fun AccountActionOutlinedButton(
    iconRes: DrawableResource,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
internal fun ExtensionAccountSwitcherSheet(
    extension: ManagedExtension,
    onDismiss: () -> Unit,
    onSelectAccount: (String?) -> Unit,
    onSignOut: (Account) -> Unit,
    onAddAccount: () -> Unit,
    isBusy: Boolean = false,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSafeEchoSheetDismiss(sheetState, onDismiss)

    EchoModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        ExtensionAccountSwitcherContent(
            extension = extension,
            isBusy = isBusy,
            onDismiss = dismiss,
            onSelectAccount = onSelectAccount,
            onSignOut = onSignOut,
            onAddAccount = onAddAccount,
        )
    }
}

@Composable
private fun ExtensionAccountSwitcherContent(
    extension: ManagedExtension,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSelectAccount: (String?) -> Unit,
    onSignOut: (Account) -> Unit,
    onAddAccount: () -> Unit,
) {
    val activeAccount = extension.activeAccount
    val accountItemsCount = extension.accounts.size + 1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
    ) {
        EchoSheetHeader(
            title = "${extension.name} accounts",
            onDismiss = onDismiss,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(MaterialGroupDefaults.CardGap),
        ) {
            extension.accounts.forEachIndexed { index, account ->
                AccountSwitcherOptionRow(
                    selected = account.id == activeAccount?.id,
                    shape = outlinedGroupItemShape(index, accountItemsCount),
                    account = account,
                    incognito = false,
                    title = account.name,
                    subtitle = account.subtitle?.takeIf { it.isNotBlank() },
                    enabled = !isBusy,
                    onClick = { onSelectAccount(account.id) },
                    onSignOut = { onSignOut(account) },
                )
            }

            AccountSwitcherOptionRow(
                selected = activeAccount == null,
                shape = outlinedGroupItemShape(extension.accounts.size, accountItemsCount),
                account = null,
                incognito = true,
                title = "Incognito",
                subtitle = "Browse without an account",
                enabled = !isBusy,
                onClick = { onSelectAccount(null) },
                onSignOut = null,
            )
        }

        Spacer(Modifier.height(16.dp))

        AccountSwitcherFooterActions(
            canAddAccount = extension.isLoaded && extension.authMethods.isNotEmpty() && !isBusy,
            onAddAccount = onAddAccount,
        )
    }
}

@Composable
private fun AccountSwitcherFooterActions(
    canAddAccount: Boolean,
    onAddAccount: () -> Unit,
) {
    Button(
        onClick = onAddAccount,
        enabled = canAddAccount,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .heightIn(min = 52.dp),
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text("Add account")
    }
}

@Composable
private fun AccountSwitcherOptionRow(
    selected: Boolean,
    shape: RoundedCornerShape,
    account: Account?,
    incognito: Boolean,
    title: String,
    subtitle: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    onSignOut: (() -> Unit)?,
) {
    EchoSelectableOptionRow(
        title = title,
        subtitle = subtitle,
        subtitleMaxLines = 1,
        selected = selected,
        shape = shape,
        minHeight = 64.dp,
        contentPadding = PaddingValues(
            start = 16.dp,
            end = if (onSignOut != null) 8.dp else 16.dp,
            top = 8.dp,
            bottom = 8.dp,
        ),
        leadingContent = {
            AccountAvatar(account = account, incognito = incognito, size = 40.dp)
        },
        trailingContent = onSignOut?.let { signOut ->
            {
                AccountSignOutIconButton(
                    accountName = title,
                    selected = selected,
                    enabled = enabled,
                    onClick = signOut,
                )
            }
        },
        enabled = enabled,
        onClick = { if (enabled) onClick() },
    )
}

@Composable
private fun AccountSignOutIconButton(
    accountName: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_logout),
            contentDescription = "Sign out of $accountName",
            tint = if (selected) {
                colorScheme.onSecondaryContainer
            } else {
                colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )
    }
}
