package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Standard declarative UI surface identifiers requested by the Echo host.
 */
public object EchoUiSurfaceId {
    /** Named declarative feed block surface registered via `ui { block(id) { ... } }`. */
    public fun block(id: String): String = "block:$id"

    /** Custom declarative setting surface registered via `settings.custom(key) { ... }`. */
    public fun setting(key: String): String = "setting:$key"

    /** Named full-page custom declarative screen surface registered via `ui { screen(id) { ... } }`. */
    public fun screen(id: String): String = "screen:$id"

    /** Declarative authentication flow surface declared via `auth { customLogin(methodId, ...) { ... } }`. */
    public fun auth(methodId: String, step: String? = null): String =
        if (step.isNullOrBlank()) "auth:$methodId" else "auth:$methodId/$step"

    internal fun parseAuthSurface(surfaceId: String): Pair<String, String?>? {
        if (!surfaceId.startsWith("auth:")) return null
        val rest = surfaceId.removePrefix("auth:")
        if (rest.isBlank()) return null
        val slashIndex = rest.indexOf('/')
        if (slashIndex < 0) return rest to null
        val methodId = rest.substring(0, slashIndex)
        if (methodId.isBlank()) return null
        val step = rest.substring(slashIndex + 1).takeIf { it.isNotBlank() }
        return methodId to step
    }
}

/** Material3 typography roles supported by [EchoUiNode.Text]. */
@Serializable
public enum class UiTextStyle {
    HeadlineSmall,
    TitleMedium,
    TitleSmall,
    BodyLarge,
    BodyMedium,
    BodySmall,
    LabelLarge,
    LabelMedium,
    LabelSmall,
}

/** Semantic Material3 color roles supported by [EchoUiNode] components. */
@Serializable
public enum class UiColorRole {
    Default,
    Primary,
    Secondary,
    Tertiary,
    Error,
    OnSurface,
    OnSurfaceVariant,
}

/** Visual emphasis styles for [EchoUiNode.Button]. */
@Serializable
public enum class UiButtonStyle {
    Filled,
    Tonal,
    Outlined,
    Text,
    Destructive,
}

/** Cross/main-axis layout alignment for [EchoUiNode.Column] and [EchoUiNode.Row]. */
@Serializable
public enum class UiAlignment {
    Start,
    Center,
    End,
    SpaceBetween,
}

/** Curated Material icon set mapped natively by the Echo Compose renderer. */
@Serializable
public enum class UiIcon {
    Info,
    Warning,
    Error,
    Check,
    Refresh,
    Delete,
    Folder,
    MusicNote,
    Play,
    Pause,
    Stop,
    Settings,
    Storage,
    Speed,
    Volume,
    Tune,
    Cloud,
    Download,
    Add,
    Remove,
    ChevronRight,
    OpenInNew,
}

/**
 * Lightweight, serializable declarative UI tree rendered natively by Echo using Material3 Compose.
 *
 * Build with [EchoUiScope][dev.brahmkshatriya.echo.dsl.EchoUiScope], [echoUi][dev.brahmkshatriya.echo.dsl.echoUi],
 * [SettingsScope.custom][dev.brahmkshatriya.echo.dsl.SettingsScope.custom], or
 * [AuthFeatureScope.customLogin][dev.brahmkshatriya.echo.dsl.AuthFeatureScope.customLogin].
 *
 * @see dev.brahmkshatriya.echo.dsl.EchoUiScope
 * @see dev.brahmkshatriya.echo.dsl.EchoUiRenderScope
 * @see dev.brahmkshatriya.echo.dsl.echoUi
 */
@Serializable
public sealed interface EchoUiNode {
    @Serializable
    public data class Column(
        public val children: List<EchoUiNode> = emptyList(),
        public val spacingDp: Int = 8,
        public val paddingDp: Int = 0,
        public val alignment: UiAlignment = UiAlignment.Start,
        public val horizontalPaddingDp: Int? = null,
        public val verticalPaddingDp: Int? = null,
    ) : EchoUiNode

    @Serializable
    public data class Row(
        public val children: List<EchoUiNode> = emptyList(),
        public val spacingDp: Int = 8,
        public val paddingDp: Int = 0,
        public val alignment: UiAlignment = UiAlignment.Start,
        public val horizontalPaddingDp: Int? = null,
        public val verticalPaddingDp: Int? = null,
    ) : EchoUiNode

    @Serializable
    public data class FlowRow(
        public val children: List<EchoUiNode> = emptyList(),
        public val spacingDp: Int = 8,
        public val paddingDp: Int = 0,
        public val horizontalPaddingDp: Int? = null,
        public val verticalPaddingDp: Int? = null,
    ) : EchoUiNode

    @Serializable
    public data class Card(
        public val title: String? = null,
        public val subtitle: String? = null,
        public val children: List<EchoUiNode> = emptyList(),
        public val highlighted: Boolean = false,
    ) : EchoUiNode

    @Serializable
    public data class Text(
        public val text: String,
        public val style: UiTextStyle = UiTextStyle.BodyMedium,
        public val color: UiColorRole = UiColorRole.Default,
        public val maxLines: Int? = null,
        public val monospace: Boolean = false,
    ) : EchoUiNode

    @Serializable
    public data class Icon(
        public val icon: UiIcon,
        public val tint: UiColorRole = UiColorRole.Default,
        public val sizeDp: Int = 20,
    ) : EchoUiNode

    @Serializable
    public data class Image(
        public val url: String,
        public val contentDescription: String? = null,
        public val heightDp: Int? = null,
        public val roundedDp: Int = 12,
    ) : EchoUiNode

    @Serializable
    public data class ProgressBar(
        public val progress: Float? = null,
        public val label: String? = null,
    ) : EchoUiNode

    @Serializable
    public data class Button(
        public val label: String,
        public val actionId: String,
        public val payload: String? = null,
        public val style: UiButtonStyle = UiButtonStyle.Tonal,
        public val icon: UiIcon? = null,
        public val enabled: Boolean = true,
        public val fillWidth: Boolean = false,
    ) : EchoUiNode

    @Serializable
    public data class IconButton(
        public val icon: UiIcon,
        public val actionId: String,
        public val payload: String? = null,
        public val contentDescription: String? = null,
        public val tint: UiColorRole = UiColorRole.Default,
        public val enabled: Boolean = true,
    ) : EchoUiNode

    @Serializable
    public data class ListItem(
        public val title: String,
        public val subtitle: String? = null,
        public val trailingText: String? = null,
        public val leadingIcon: UiIcon? = null,
        public val actionId: String? = null,
        public val payload: String? = null,
        public val trailingActionId: String? = null,
        public val trailingActionIcon: UiIcon? = null,
        public val trailingActionPayload: String? = null,
    ) : EchoUiNode

    @Serializable
    public data class SwitchRow(
        public val title: String,
        public val checked: Boolean,
        public val actionId: String,
        public val subtitle: String? = null,
        public val enabled: Boolean = true,
    ) : EchoUiNode

    @Serializable
    public data class Chip(
        public val label: String,
        public val selected: Boolean = false,
        public val actionId: String? = null,
        public val payload: String? = null,
        public val icon: UiIcon? = null,
    ) : EchoUiNode

    @Serializable
    public data class TextField(
        public val key: String,
        public val label: String,
        public val value: String = "",
        public val hint: String? = null,
        public val secret: Boolean = false,
        public val multiline: Boolean = false,
        public val enabled: Boolean = true,
    ) : EchoUiNode

    @Serializable
    public data object Divider : EchoUiNode

    @Serializable
    public data class Spacer(
        public val sizeDp: Int = 8,
    ) : EchoUiNode
}

/**
 * Snapshot of a declarative UI surface returned by an extension.
 *
 * @property surfaceId Surface identifier (e.g., [EchoUiSurfaceId.setting], [EchoUiSurfaceId.block], [EchoUiSurfaceId.screen], or [EchoUiSurfaceId.auth]).
 * @property title Optional display title (used when rendering standalone screens or login steps).
 * @property root Root [EchoUiNode] tree.
 * @property searchBar Whether the host displays a search bar on this surface to filter its items.
 * @see dev.brahmkshatriya.echo.dsl.EchoUiScope
 */
@Serializable
public data class EchoUiSurface(
    public val surfaceId: String,
    public val title: String? = null,
    public val root: EchoUiNode,
    public val searchBar: Boolean = false,
)

/**
 * Result returned after an extension handles an interactive [EchoUiNode] action.
 *
 * @property message Optional toast/snackbar message shown to the user.
 * @property refresh When `true` (default), the host immediately reloads the active surface.
 * @property refreshFeed When `true`, signals the enclosing feed screen to refresh its items.
 * @property navigateTo Optional target declarative UI surface ID to navigate to (e.g., [EchoUiSurfaceId.screen] or [EchoUiSurfaceId.auth]).
 * @property navigatePayload Optional payload string passed to [navigateTo] when loading that surface.
 * @property popBack When `true`, pops one step back in the current declarative navigation stack.
 * @property close When `true`, closes the current modal/screen if applicable.
 */
@Serializable
public data class EchoUiActionResponse(
    public val message: String? = null,
    public val refresh: Boolean = true,
    public val refreshFeed: Boolean = false,
    public val navigateTo: String? = null,
    public val navigatePayload: String? = null,
    public val popBack: Boolean = false,
    public val close: Boolean = false,
)
