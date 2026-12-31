package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiNode
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.UiAlignment
import dev.brahmkshatriya.echo.models.UiButtonStyle
import dev.brahmkshatriya.echo.models.UiColorRole
import dev.brahmkshatriya.echo.models.UiIcon
import dev.brahmkshatriya.echo.models.UiTextStyle

/**
 * Pure builder scope for constructing a tree of [EchoUiNode] elements inside [echoUi] or
 * declarative `render { ... }` callbacks.
 */
public open class EchoUiContainerScope internal constructor() {
    private val nodes = mutableListOf<EchoUiNode>()

    internal fun buildChildren(): List<EchoUiNode> = nodes.toList()

    /** Appends a pre-built [EchoUiNode] directly. */
    public fun node(node: EchoUiNode) {
        nodes += node
    }

    public fun column(
        spacingDp: Int = 8,
        paddingDp: Int = 0,
        alignment: UiAlignment = UiAlignment.Start,
        horizontalPaddingDp: Int? = null,
        verticalPaddingDp: Int? = null,
        block: EchoUiContainerScope.() -> Unit,
    ) {
        val child = EchoUiContainerScope().apply(block).buildChildren()
        nodes += EchoUiNode.Column(
            children = child,
            spacingDp = spacingDp,
            paddingDp = paddingDp,
            alignment = alignment,
            horizontalPaddingDp = horizontalPaddingDp,
            verticalPaddingDp = verticalPaddingDp,
        )
    }

    public fun row(
        spacingDp: Int = 8,
        paddingDp: Int = 0,
        alignment: UiAlignment = UiAlignment.Start,
        horizontalPaddingDp: Int? = null,
        verticalPaddingDp: Int? = null,
        block: EchoUiContainerScope.() -> Unit,
    ) {
        val child = EchoUiContainerScope().apply(block).buildChildren()
        nodes += EchoUiNode.Row(
            children = child,
            spacingDp = spacingDp,
            paddingDp = paddingDp,
            alignment = alignment,
            horizontalPaddingDp = horizontalPaddingDp,
            verticalPaddingDp = verticalPaddingDp,
        )
    }

    public fun flowRow(
        spacingDp: Int = 8,
        paddingDp: Int = 0,
        horizontalPaddingDp: Int? = null,
        verticalPaddingDp: Int? = null,
        block: EchoUiContainerScope.() -> Unit,
    ) {
        val child = EchoUiContainerScope().apply(block).buildChildren()
        nodes += EchoUiNode.FlowRow(
            children = child,
            spacingDp = spacingDp,
            paddingDp = paddingDp,
            horizontalPaddingDp = horizontalPaddingDp,
            verticalPaddingDp = verticalPaddingDp,
        )
    }

    public fun card(
        title: String? = null,
        subtitle: String? = null,
        highlighted: Boolean = false,
        block: EchoUiContainerScope.() -> Unit,
    ) {
        val child = EchoUiContainerScope().apply(block).buildChildren()
        nodes += EchoUiNode.Card(title, subtitle, child, highlighted)
    }

    public fun text(
        text: String,
        style: UiTextStyle = UiTextStyle.BodyMedium,
        color: UiColorRole = UiColorRole.Default,
        maxLines: Int? = null,
        monospace: Boolean = false,
    ) {
        nodes += EchoUiNode.Text(text, style, color, maxLines, monospace)
    }

    public fun icon(
        icon: UiIcon,
        tint: UiColorRole = UiColorRole.Default,
        sizeDp: Int = 20,
    ) {
        nodes += EchoUiNode.Icon(icon, tint, sizeDp)
    }

    public fun image(
        url: String,
        contentDescription: String? = null,
        heightDp: Int? = null,
        roundedDp: Int = 12,
    ) {
        nodes += EchoUiNode.Image(url, contentDescription, heightDp, roundedDp)
    }

    public fun progressBar(
        progress: Float? = null,
        label: String? = null,
    ) {
        nodes += EchoUiNode.ProgressBar(progress, label)
    }

    public fun button(
        label: String,
        actionId: String,
        payload: String? = null,
        style: UiButtonStyle = UiButtonStyle.Tonal,
        icon: UiIcon? = null,
        enabled: Boolean = true,
        fillWidth: Boolean = false,
    ) {
        nodes += EchoUiNode.Button(label, actionId, payload, style, icon, enabled, fillWidth)
    }

    public fun iconButton(
        icon: UiIcon,
        actionId: String,
        payload: String? = null,
        contentDescription: String? = null,
        tint: UiColorRole = UiColorRole.Default,
        enabled: Boolean = true,
    ) {
        nodes += EchoUiNode.IconButton(icon, actionId, payload, contentDescription, tint, enabled)
    }

    public fun listItem(
        title: String,
        subtitle: String? = null,
        trailingText: String? = null,
        leadingIcon: UiIcon? = null,
        actionId: String? = null,
        payload: String? = null,
        trailingActionId: String? = null,
        trailingActionIcon: UiIcon? = null,
        trailingActionPayload: String? = null,
    ) {
        nodes += EchoUiNode.ListItem(
            title = title,
            subtitle = subtitle,
            trailingText = trailingText,
            leadingIcon = leadingIcon,
            actionId = actionId,
            payload = payload,
            trailingActionId = trailingActionId,
            trailingActionIcon = trailingActionIcon,
            trailingActionPayload = trailingActionPayload,
        )
    }

    public fun switchRow(
        title: String,
        checked: Boolean,
        actionId: String,
        subtitle: String? = null,
        enabled: Boolean = true,
    ) {
        nodes += EchoUiNode.SwitchRow(title, checked, actionId, subtitle, enabled)
    }

    public fun chip(
        label: String,
        selected: Boolean = false,
        actionId: String? = null,
        payload: String? = null,
        icon: UiIcon? = null,
    ) {
        nodes += EchoUiNode.Chip(label, selected, actionId, payload, icon)
    }

    public fun textField(
        key: String,
        label: String,
        value: String = "",
        hint: String? = null,
        secret: Boolean = false,
        multiline: Boolean = false,
        enabled: Boolean = true,
    ) {
        nodes += EchoUiNode.TextField(
            key = key,
            label = label,
            value = value,
            hint = hint,
            secret = secret,
            multiline = multiline,
            enabled = enabled,
        )
    }

    public fun divider() {
        nodes += EchoUiNode.Divider
    }

    public fun spacer(sizeDp: Int = 8) {
        nodes += EchoUiNode.Spacer(sizeDp)
    }
}

/**
 * Service-aware declarative UI builder receiver passed to `render { ... }` callbacks inside
 * `ui { block/screen }`, `settings.custom(...)`, and `auth { customLogin(...) }`.
 *
 * Exposes all [EchoServices] (`http`, `storage`, `accounts`, `driver`, `events`, `messages`, etc.)
 * along with the optional active [step] (for multi-step auth flows) and [payload] passed when
 * loading or navigating to the surface.
 */
@EchoDsl
public class EchoUiRenderScope internal constructor(
    private val services: EchoServices,
    public val step: String? = null,
    public val payload: String? = null,
) : EchoUiContainerScope(), EchoServices by services

/**
 * Builds an inline [FeedItem.Custom] from a declarative [EchoUiContainerScope] block (no
 * [EchoServices] receiver required).
 *
 * ```kotlin
 * val banner = echoUi("welcome_banner") {
 *     card(title = "Welcome", highlighted = true) {
 *         text("Sign in to sync your library.")
 *     }
 * }
 * ```
 *
 * For interactive feed blocks with co-located `onAction` handlers, use [EchoUiScope.block] and
 * [EchoServices.renderCustomFeedItem].
 *
 * @see EchoUiScope
 * @see EchoServices.renderCustomFeedItem
 */
public fun echoUi(
    id: String,
    surfaceId: String? = null,
    block: EchoUiContainerScope.() -> Unit,
): FeedItem.Custom {
    val children = EchoUiContainerScope().apply(block).buildChildren()
    val root = if (children.size == 1) children.single() else EchoUiNode.Column(children)
    return FeedItem.Custom(id = id, root = root, surfaceId = surfaceId)
}

/**
 * DSL scope configuring a named reusable/interactive feed UI block inside `ui { block(id) { ... } }`.
 */
@EchoDsl
public interface CustomUiBlockScope : EchoServices {
    /** **Required.** Builds the declarative UI tree for this feed block. */
    public fun render(block: suspend EchoUiRenderScope.() -> Unit)

    /** Handles interactive actions triggered within this block. */
    public fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    )
}

/**
 * DSL scope configuring a named full-page custom declarative screen inside `ui { screen(id) { ... } }`.
 */
@EchoDsl
public interface CustomUiScreenScope : EchoServices {
    /** **Required.** Builds the declarative UI tree for this custom screen. */
    public fun render(block: suspend EchoUiRenderScope.() -> Unit)

    /** Handles interactive actions triggered within this screen. */
    public fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    )
}

/**
 * Declarative Material3 UI registration scope exposed via [EchoScope.ui] for reusable feed blocks
 * ([block]) and standalone custom screens ([screen]).
 *
 * - **Feed blocks:** register with [block] and embed via [EchoServices.renderCustomFeedItem] (or
 *   build static inline blocks with [echoUi])
 * - **Full screens:** register with [screen] and navigate via `EchoUiActionResponse(navigateTo = EchoUiSurfaceId.screen(id))`
 * - **Other declarative UI surfaces:** [SettingsScope.custom] (inline settings UI) and
 *   [AuthFeatureScope.customLogin] (multi-step login UI)
 *
 * ```kotlin
 * ui {
 *     block("status_card") {
 *         render {
 *             card(title = "Sync Status") {
 *                 text("Ready", style = UiTextStyle.BodyMedium)
 *                 button("Open Details", actionId = "open")
 *             }
 *         }
 *         onAction { actionId, _, _ ->
 *             if (actionId == "open") {
 *                 EchoUiActionResponse(navigateTo = EchoUiSurfaceId.screen("details"))
 *             } else {
 *                 EchoUiActionResponse(refresh = true)
 *             }
 *         }
 *     }
 *     screen("details", title = "Sync Details") {
 *         render {
 *             listItem("Status", subtitle = "Up to date", leadingIcon = UiIcon.Check)
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.ui
 * @see EchoUiRenderScope
 * @see echoUi
 * @see EchoServices.renderCustomFeedItem
 * @see EchoUiNode
 * @see EchoUiActionResponse
 * @see SettingsScope.custom
 * @see AuthFeatureScope.customLogin
 */
@EchoDsl
public interface EchoUiScope : EchoServices {
    /**
     * Registers a named declarative UI block under [EchoUiSurfaceId.block] with co-located `render`
     * and optional `onAction` handlers. Render into any feed via [EchoScope.renderCustomFeedItem].
     */
    public fun block(id: String, configure: CustomUiBlockScope.() -> Unit)

    /**
     * Registers a named full-page declarative screen under [EchoUiSurfaceId.screen] with co-located
     * `render` and optional `onAction` handlers.
     *
     * @param searchBar When `true`, the host displays a search bar on the screen to filter its items.
     */
    public fun screen(
        id: String,
        title: String? = null,
        searchBar: Boolean = false,
        configure: CustomUiScreenScope.() -> Unit,
    )
}

private class CustomUiBlockRegistrar(
    private val services: EchoServices,
) : CustomUiBlockScope, EchoServices by services {
    var renderBlock: (suspend EchoUiRenderScope.() -> Unit)? = null
    var actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)? = null

    override fun render(block: suspend EchoUiRenderScope.() -> Unit) {
        renderBlock = block
    }

    override fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    ) {
        actionHandler = handler
    }
}

private class CustomUiScreenRegistrar(
    private val services: EchoServices,
) : CustomUiScreenScope, EchoServices by services {
    var renderBlock: (suspend EchoUiRenderScope.() -> Unit)? = null
    var actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)? = null

    override fun render(block: suspend EchoUiRenderScope.() -> Unit) {
        renderBlock = block
    }

    override fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    ) {
        actionHandler = handler
    }
}

internal class DeclarativeUiRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : EchoUiScope, EchoServices by services {
    internal data class RegisteredSurface(
        val title: String?,
        val searchBar: Boolean = false,
        val render: suspend EchoUiRenderScope.() -> Unit,
        val onAction: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)?,
    )

    private val surfaces = linkedMapOf<String, RegisteredSurface>()

    internal val hasAnySurface: Boolean
        get() = surfaces.isNotEmpty()

    internal fun registerSurface(
        surfaceId: String,
        title: String?,
        render: suspend EchoUiRenderScope.() -> Unit,
        onAction: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)?,
        searchBar: Boolean = false,
    ) {
        surfaces[surfaceId] = RegisteredSurface(
            title = title,
            searchBar = searchBar,
            render = render,
            onAction = onAction,
        )
    }

    override fun block(id: String, configure: CustomUiBlockScope.() -> Unit) {
        val clean = id.trim()
        if (clean.isEmpty()) {
            dslErrors += "ui { block(...) } id must not be blank"
            return
        }
        val reg = CustomUiBlockRegistrar(services).apply(configure)
        val renderBlock = requireDeclared(
            value = reg.renderBlock,
            dslErrors = dslErrors,
            errorMessage = "ui { block(\"$clean\") { ... } } requires `render { ... }`",
        ) ?: return
        registerSurface(
            surfaceId = EchoUiSurfaceId.block(clean),
            title = null,
            render = renderBlock,
            onAction = reg.actionHandler,
        )
    }

    override fun screen(
        id: String,
        title: String?,
        searchBar: Boolean,
        configure: CustomUiScreenScope.() -> Unit,
    ) {
        val clean = id.trim()
        if (clean.isEmpty()) {
            dslErrors += "ui { screen(...) } id must not be blank"
            return
        }
        val reg = CustomUiScreenRegistrar(services).apply(configure)
        val renderBlock = requireDeclared(
            value = reg.renderBlock,
            dslErrors = dslErrors,
            errorMessage = "ui { screen(\"$clean\") { ... } } requires `render { ... }`",
        ) ?: return
        registerSurface(
            surfaceId = EchoUiSurfaceId.screen(clean),
            title = title,
            render = renderBlock,
            onAction = reg.actionHandler,
            searchBar = searchBar,
        )
    }

    private fun resolveSurface(surfaceId: String): Pair<String, RegisteredSurface>? {
        surfaces[surfaceId]?.let { return surfaceId to it }
        if (!surfaceId.startsWith("block:")) {
            val blockSurfaceId = EchoUiSurfaceId.block(surfaceId)
            surfaces[blockSurfaceId]?.let { return blockSurfaceId to it }
        }
        return null
    }

    internal suspend fun renderSurface(surfaceId: String, payload: String? = null): EchoUiSurface? {
        val [resolvedId, entry] = resolveSurface(surfaceId) ?: return null
        val scope = EchoUiRenderScope(services = services, step = null, payload = payload)
        scope.apply { entry.render(this) }
        val children = scope.buildChildren()
        if (children.isEmpty()) return null
        val root = if (children.size == 1) children.single() else EchoUiNode.Column(children)
        return EchoUiSurface(
            surfaceId = resolvedId,
            title = entry.title,
            root = root,
            searchBar = entry.searchBar,
        )
    }

    internal suspend fun invokeAction(
        surfaceId: String,
        actionId: String,
        payload: String?,
        values: Map<String, String>,
    ): EchoUiActionResponse {
        val [_, entry] = resolveSurface(surfaceId) ?: return EchoUiActionResponse(refresh = false)
        return entry.onAction?.invoke(actionId, payload, values)
            ?: EchoUiActionResponse(refresh = false)
    }
}
