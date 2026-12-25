package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.motionScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.EchoPullToRefreshDefaults
import dev.brahmkshatriya.echo.app.ui.components.MaterialGroupDefaults
import dev.brahmkshatriya.echo.models.Account
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_error
import echo.client.generated.resources.ic_info
import echo.client.generated.resources.ic_login
import echo.client.generated.resources.ic_refresh
import echo.client.generated.resources.ic_shield
import echo.client.generated.resources.ic_timer
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.time.Duration.Companion.milliseconds

private const val FEED_LOADING_GRACE_MS = 80L

@Composable
internal fun FeedLoadingBlock(modifier: Modifier = Modifier) {
    FeedCenteredLoadingIndicator(
        verticalPadding = 48.dp,
        graceDelayMs = FEED_LOADING_GRACE_MS,
        modifier = modifier,
    )
}

@Composable
internal fun FeedAppendLoadingBlock(modifier: Modifier = Modifier) {
    FeedCenteredLoadingIndicator(
        verticalPadding = 16.dp,
        graceDelayMs = 0L,
        modifier = modifier,
    )
}

@Composable
private fun FeedCenteredLoadingIndicator(
    verticalPadding: Dp,
    graceDelayMs: Long,
    modifier: Modifier = Modifier,
) {
    val alpha = remember { Animatable(0f) }
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(Unit) {
        if (graceDelayMs > 0L) delay(graceDelayMs.milliseconds)
        alpha.animateTo(1f, effectsSpec)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = verticalPadding)
            .graphicsLayer { this.alpha = alpha.value },
        contentAlignment = Alignment.Center,
    ) {
        LoadingIndicator(modifier = Modifier.size(EchoPullToRefreshDefaults.IndicatorSize))
    }
}

private data class FeedErrorCopy(
    val heading: String,
    val supportingText: String?,
    val loginButtonLabel: String,
)

private fun resolveFeedErrorIcon(
    error: FeedErrorState,
    includeInfoStates: Boolean,
): DrawableResource = when {
    error.isLoginRequired -> Res.drawable.ic_login
    error.isPermissionDenied -> Res.drawable.ic_shield
    error.isRateLimited -> Res.drawable.ic_timer
    includeInfoStates && (error.isNotSupported || error.isRegionLocked) -> Res.drawable.ic_info
    else -> Res.drawable.ic_error
}

private fun resolveFeedErrorCopy(
    error: FeedErrorState,
    extensionName: String?,
    activeAccount: Account?,
): FeedErrorCopy {
    if (!error.isLoginRequired) {
        return FeedErrorCopy(
            heading = error.title,
            supportingText = null,
            loginButtonLabel = "Sign in",
        )
    }
    val extLabel = extensionName?.takeIf { it.isNotBlank() }
    if (activeAccount != null) {
        val accountName = activeAccount.name.takeIf { it.isNotBlank() }
        val subtitle = if (accountName != null) {
            "Your session for $accountName has expired. Sign out and sign in to continue."
        } else {
            "Your account session has expired. Sign out and sign in to continue."
        }
        return FeedErrorCopy(
            heading = if (extLabel != null) "$extLabel session expired" else "Session expired",
            supportingText = subtitle,
            loginButtonLabel = "Sign out and sign in",
        )
    }
    val heading = if (extLabel != null) "$extLabel sign-in required" else error.title
    val subtitle = error.title.takeIf {
        it.isNotBlank() && !it.equals("Sign in required", ignoreCase = true) && it != heading
    }
    return FeedErrorCopy(
        heading = heading,
        supportingText = subtitle,
        loginButtonLabel = "Sign in",
    )
}

@Composable
internal fun FeedStaleCacheBanner(
    error: FeedErrorState,
    onRetry: () -> Unit,
    onViewDetails: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLogin: (() -> Unit)? = null,
    onOpenPermissions: (() -> Unit)? = null,
) {
    val actionLabel = when {
        error.isLoginRequired && onOpenLogin != null -> "Sign in"
        error.isPermissionDenied && onOpenPermissions != null -> "Permissions"
        else -> "Retry"
    }
    val actionClick = when {
        error.isLoginRequired && onOpenLogin != null -> onOpenLogin
        error.isPermissionDenied && onOpenPermissions != null -> onOpenPermissions
        else -> onRetry
    }
    val iconRes = resolveFeedErrorIcon(error, includeInfoStates = false)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
        onClick = onViewDetails,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Showing cached feed",
                    style = typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = error.title,
                    style = typography.bodySmall,
                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = actionClick) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
internal fun FeedErrorCard(
    error: FeedErrorState,
    extensionName: String?,
    onRetry: () -> Unit,
    onOpenLogin: (() -> Unit)?,
    onViewDetails: () -> Unit,
    modifier: Modifier = Modifier,
    activeAccount: Account? = null,
    onOpenPermissions: (() -> Unit)? = null,
) {
    val calmTone = error.isLoginRequired ||
        error.isNotSupported ||
        error.isRegionLocked ||
        error.isRateLimited
    val container = if (calmTone) {
        colorScheme.secondaryContainer
    } else {
        colorScheme.errorContainer
    }
    val content = if (calmTone) {
        colorScheme.onSecondaryContainer
    } else {
        colorScheme.onErrorContainer
    }
    val iconRes = resolveFeedErrorIcon(error, includeInfoStates = true)
    val copy = resolveFeedErrorCopy(error, extensionName, activeAccount)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        shape = RoundedCornerShape(MaterialGroupDefaults.OuterRadius),
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = copy.heading,
                style = typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (copy.supportingText != null) {
                Text(
                    text = copy.supportingText,
                    style = typography.bodyMedium,
                    color = content.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FeedErrorCardActions(
                error = error,
                loginButtonLabel = copy.loginButtonLabel,
                onOpenLogin = onOpenLogin,
                onOpenPermissions = onOpenPermissions,
                onViewDetails = onViewDetails,
                onRetry = onRetry,
            )
        }
    }
}

@Composable
private fun FeedErrorCardActions(
    error: FeedErrorState,
    loginButtonLabel: String,
    onOpenLogin: (() -> Unit)?,
    onOpenPermissions: (() -> Unit)?,
    onViewDetails: () -> Unit,
    onRetry: () -> Unit,
) {
    if (error.isNotSupported || error.isRegionLocked) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (error.isLoginRequired && onOpenLogin != null) {
            Button(
                onClick = onOpenLogin,
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_login),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(loginButtonLabel)
            }
        } else if (error.isPermissionDenied && onOpenPermissions != null) {
            Button(
                onClick = onOpenPermissions,
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_shield),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Permissions")
            }
        } else if (!error.isRateLimited) {
            FilledTonalButton(
                onClick = onViewDetails,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text("Details")
            }
        }
        FilledTonalButton(
            onClick = onRetry,
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_refresh),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("Retry")
        }
    }
}

@Composable
internal fun FeedEmptyState(
    modifier: Modifier = Modifier,
    title: String = "Nothing here yet",
    subtitle: String? = null,
    actionLabel: String? = "Refresh",
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            style = typography.titleMedium,
            color = colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(
                onClick = onAction,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(actionLabel)
            }
        }
    }
}
