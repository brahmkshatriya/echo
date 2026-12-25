package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.DeepLinkTarget

/**
 * Configuration DSL for boolean toggle item actions (`like`, `save`, `hide`) inside `actions { ... }`.
 *
 * ### Available inside `like` / `save` / `hide`
 * - **Required:** [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check] (current state), [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set] (apply toggled state)
 *
 * ```kotlin
 * like {
 *     check { item -> item.id in likedIds }
 *     set { item, liked -> setRemoteLike(item.id, liked) }
 * }
 * ```
 *
 * @see ActionsFeatureScope
 */
@EchoDsl
public interface ToggleActionScope {
    /**
     * **Required.** Returns `true` if the action state is currently active for the [Actionable][dev.brahmkshatriya.echo.models.Actionable] entity.
     *
     * @param checker Suspending callback inspecting current state.
     */
    public fun check(checker: suspend (Actionable) -> Boolean)

    /**
     * **Required.** Applies the toggled action state mutation.
     *
     * @param setter Suspending callback applying the new boolean state.
     */
    public fun set(setter: suspend (Actionable, Boolean) -> Unit)
}

/**
 * Configuration DSL for follow/subscribe actions inside `actions { follow { ... } }`.
 *
 * ### Available inside `follow { ... }`
 * - **Required:** [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check], [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set]
 * - **Optional:** [count][dev.brahmkshatriya.echo.dsl.FollowActionScope.count]: current follower count
 *
 * ```kotlin
 * follow {
 *     check { item -> item.id in followedIds }
 *     count { item -> fetchFollowerCount(item.id) }
 *     set { item, following -> setFollow(item.id, following) }
 * }
 * ```
 *
 * @see ActionsFeatureScope.follow
 */
@EchoDsl
public interface FollowActionScope : ToggleActionScope {
    /**
     * Optional resolver returning the current follower count for the entity, or `null` if unknown.
     *
     * @param resolver Suspending callback returning follower count.
     */
    public fun count(resolver: suspend (Actionable) -> Long?)
}

/**
 * Capability configuration DSL for user library, social, share, and custom menu actions (`actions { ... }`).
 *
 * ### Available inside `actions { ... }` (all optional; register what your provider supports)
 * - [like][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.like]: favorite toggle ([Capability.Like][dev.brahmkshatriya.echo.models.Capability.Like]; [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check] & [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set] required)
 * - [save][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.save]: library save/bookmark toggle ([Capability.Save][dev.brahmkshatriya.echo.models.Capability.Save]; [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check] & [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set] required)
 * - [follow][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.follow]: follow/subscribe ([Capability.Follow][dev.brahmkshatriya.echo.models.Capability.Follow]; [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check] & [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set] required, [count][dev.brahmkshatriya.echo.dsl.FollowActionScope.count] optional)
 * - [hide][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.hide]: hide/dislike toggle ([Capability.Hide][dev.brahmkshatriya.echo.models.Capability.Hide]; [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check] & [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set] required)
 * - [share][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.share]: shareable URL resolver ([Capability.Share][dev.brahmkshatriya.echo.models.Capability.Share])
 * - [custom][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.custom]: custom context-menu entries on [ActionTarget][dev.brahmkshatriya.echo.models.ActionTarget] surfaces ([Capability.CustomActions][dev.brahmkshatriya.echo.models.Capability.CustomActions])
 *
 * Also add the matching [ItemAction][dev.brahmkshatriya.echo.models.ItemAction] flags on your [MediaItem][dev.brahmkshatriya.echo.models.MediaItem]s.
 * Repeated `actions { ... }` blocks merge (duplicate [custom][dev.brahmkshatriya.echo.dsl.ActionsFeatureScope.custom] IDs overwrite earlier ones); an empty
 * `actions { }` block is valid and advertises no capabilities.
 *
 * ```kotlin
 * actions {
 *     like {
 *         check { item -> item.id in likedIds }
 *         set { item, liked -> setRemoteLike(item.id, liked) }
 *     }
 *     follow {
 *         check { item -> item.id in followedIds }
 *         count { item -> fetchFollowerCount(item.id) }
 *         set { item, following -> setFollow(item.id, following) }
 *     }
 *     share { item -> "https://example.com/${item.id}" }
 *     custom("refresh", "Refresh", setOf(ActionTarget.Track)) { ctx ->
 *         ctx.item?.let { messages.show("Refreshed ${it.title}") }
 *     }
 * }
 * ```
 *
 * @see EchoScope.actions
 */
@EchoDsl
public interface ActionsFeatureScope {
    /**
     * Registers like/favorite state checking and toggling ([Capability.Like][dev.brahmkshatriya.echo.models.Capability.Like]).
     *
     * - **Required inside:** [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check], [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set]
     *
     * @param block Configuration block executed on [ToggleActionScope][dev.brahmkshatriya.echo.dsl.ToggleActionScope] (`check` and `set` required).
     */
    public fun like(block: ToggleActionScope.() -> Unit)

    /**
     * Registers library save/bookmark state checking and toggling ([Capability.Save][dev.brahmkshatriya.echo.models.Capability.Save]).
     *
     * - **Required inside:** [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check], [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set]
     *
     * @param block Configuration block executed on [ToggleActionScope][dev.brahmkshatriya.echo.dsl.ToggleActionScope] (`check` and `set` required).
     */
    public fun save(block: ToggleActionScope.() -> Unit)

    /**
     * Registers follow/subscribe support and optional follower counts ([Capability.Follow][dev.brahmkshatriya.echo.models.Capability.Follow]).
     *
     * - **Required inside:** [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check], [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set]
     * - **Optional inside:** [count][dev.brahmkshatriya.echo.dsl.FollowActionScope.count]
     *
     * @param block Configuration block executed on [FollowActionScope][dev.brahmkshatriya.echo.dsl.FollowActionScope] (`check` and `set` required, `count` optional).
     */
    public fun follow(block: FollowActionScope.() -> Unit)

    /**
     * Registers item hiding/disliking support ([Capability.Hide][dev.brahmkshatriya.echo.models.Capability.Hide]).
     *
     * - **Required inside:** [check][dev.brahmkshatriya.echo.dsl.ToggleActionScope.check], [set][dev.brahmkshatriya.echo.dsl.ToggleActionScope.set]
     *
     * @param block Configuration block executed on [ToggleActionScope][dev.brahmkshatriya.echo.dsl.ToggleActionScope] (`check` and `set` required).
     */
    public fun hide(block: ToggleActionScope.() -> Unit)

    /**
     * Registers share URL resolution ([Capability.Share][dev.brahmkshatriya.echo.models.Capability.Share]).
     *
     * ```kotlin
     * share { item -> "https://example.com/${item.id}" }
     * ```
     *
     * @param resolver Suspending callback returning a canonical shareable web URL for the entity.
     */
    public fun share(resolver: suspend (Actionable) -> String)

    /**
     * Registers a custom context-menu action shown on [targets] ([Capability.CustomActions][dev.brahmkshatriya.echo.models.Capability.CustomActions]).
     *
     * ```kotlin
     * custom(
     *     id = "show_isrc",
     *     label = "Show Track Info",
     *     targets = setOf(ActionTarget.Track, ActionTarget.Player),
     *     subtitle = "Inspect catalog metadata",
     * ) { ctx ->
     *     val track = ctx.item as? Track ?: return@custom
     *     messages.show("ISRC: ${track.isrc ?: "Unknown"}")
     * }
     * ```
     *
     * @param id Unique custom action ID within the extension.
     * @param label User-visible menu action label.
     * @param targets Non-empty set of [ActionTarget][dev.brahmkshatriya.echo.models.ActionTarget] surfaces where this action appears.
     * @param subtitle Optional secondary description shown beneath [label] in Echo's action sheet.
     * @param handler Suspending callback executed with the invocation [ActionContext][dev.brahmkshatriya.echo.models.ActionContext].
     */
    public fun custom(
        id: String,
        label: String,
        targets: Set<ActionTarget>,
        subtitle: String? = null,
        handler: suspend (ActionContext) -> Unit,
    )
}

/**
 * Capability configuration DSL for resolving external URLs / custom protocol links (`links { ... }`).
 *
 * Also declare the supported URL patterns inside `extension("<id>") { links { ... } }` in
 * `build.gradle.kts` so Echo can register custom schemes and generate the Android Echo Link Opener APK.
 */
@EchoDsl
public interface LinksFeatureScope {
    /**
     * **Required.** Resolves an incoming `url` (HTTP/HTTPS or custom scheme) to a
     * [DeepLinkTarget][dev.brahmkshatriya.echo.models.DeepLinkTarget], or `null` if this extension
     * does not own that URL.
     */
    public fun resolve(resolver: suspend (url: String) -> DeepLinkTarget?)
}

/**
 * Class-based handler alternative to `links { resolve { ... } }`, passed to
 * [EchoScope.links][dev.brahmkshatriya.echo.dsl.EchoScope.links].
 */
public interface LinkHandler {
    /** Resolves an incoming [url] to a [DeepLinkTarget][dev.brahmkshatriya.echo.models.DeepLinkTarget], or `null`. */
    public suspend fun resolve(url: String): DeepLinkTarget?
}
