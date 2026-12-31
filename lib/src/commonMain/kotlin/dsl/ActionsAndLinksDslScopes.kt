package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.ImageSource

/**
 * Configuration DSL for boolean toggle actions ([ActionsFeatureScope.like],
 * [ActionsFeatureScope.save], [ActionsFeatureScope.hide]).
 *
 * - **Required:** [check], [set]
 *
 * See [ActionsFeatureScope] for an example.
 *
 * @see ActionsFeatureScope
 * @see FollowActionScope
 */
@EchoDsl
public interface ToggleActionScope : EchoServices {
    /** **Required.** Returns `true` if the action state is currently active for the [Actionable] entity. */
    public fun check(checker: suspend (Actionable) -> Boolean)

    /** **Required.** Applies the toggled boolean state mutation for the [Actionable] entity. */
    public fun set(setter: suspend (Actionable, Boolean) -> Unit)
}

/**
 * Configuration DSL inside `actions { follow { ... } }` ([Capability.Follow][dev.brahmkshatriya.echo.models.Capability.Follow]).
 *
 * - **Required:** [check], [set]
 * - **Optional:** [count]
 *
 * ```kotlin
 * // In-memory set for illustration; persist via `storage` or a remote API to survive hibernation.
 * val followedIds = mutableSetOf<String>()
 * follow {
 *     check { item -> item.id in followedIds }
 *     count { item -> if (item.id in followedIds) 1L else 0L }
 *     set { item, following ->
 *         if (following) followedIds += item.id else followedIds -= item.id
 *     }
 * }
 * ```
 *
 * @see ActionsFeatureScope
 */
@EchoDsl
public interface FollowActionScope : ToggleActionScope {
    /** **Optional.** Returns the current follower count for the entity, or `null` if unknown. */
    public fun count(resolver: suspend (Actionable) -> Long?)
}

/**
 * Capability DSL for user library, social, share, and custom menu actions ([EchoScope.actions]).
 *
 * All blocks are optional; also advertise matching [ItemAction][dev.brahmkshatriya.echo.models.ItemAction]
 * flags on your [Actionable] items (`MediaItem`, `FeedItem.Category`, or `FeedRef`). Repeated
 * `actions { ... }` blocks merge (duplicate [custom] IDs overwrite).
 *
 * ```kotlin
 * // In-memory set for illustration; persist via `storage` or a remote API to survive hibernation.
 * val likedIds = mutableSetOf<String>()
 * actions {
 *     like {
 *         check { item -> item.id in likedIds }
 *         set { item, liked ->
 *             if (liked) likedIds += item.id else likedIds -= item.id
 *         }
 *     }
 *     share { item -> "https://example.com/${item.id}" }
 *     custom(
 *         id = "show_isrc",
 *         label = "Show Track Info",
 *         targets = setOf(ActionTarget.Track, ActionTarget.Player),
 *         subtitle = "Inspect catalog metadata",
 *     ) { ctx ->
 *         val track = ctx.item as? Track ?: return@custom
 *         messages.show("ISRC: ${track.isrc ?: "Unknown"}")
 *     }
 * }
 * ```
 *
 * @see EchoScope.actions
 * @see ToggleActionScope
 * @see FollowActionScope
 * @see dev.brahmkshatriya.echo.models.ItemAction
 * @see ActionTarget
 * @see ActionContext
 */
@EchoDsl
public interface ActionsFeatureScope : EchoServices {
    /** Registers like/favorite toggling ([Capability.Like][dev.brahmkshatriya.echo.models.Capability.Like]; `check` and `set` required). See [ActionsFeatureScope]. */
    public fun like(block: ToggleActionScope.() -> Unit)

    /** Registers library save/bookmark toggling ([Capability.Save][dev.brahmkshatriya.echo.models.Capability.Save]; `check` and `set` required). See [ActionsFeatureScope]. */
    public fun save(block: ToggleActionScope.() -> Unit)

    /** Registers follow/subscribe toggling and optional [FollowActionScope.count] ([Capability.Follow][dev.brahmkshatriya.echo.models.Capability.Follow]). See [FollowActionScope]. */
    public fun follow(block: FollowActionScope.() -> Unit)

    /** Registers item hide/dislike toggling ([Capability.Hide][dev.brahmkshatriya.echo.models.Capability.Hide]; `check` and `set` required). See [ActionsFeatureScope]. */
    public fun hide(block: ToggleActionScope.() -> Unit)

    /** Registers canonical share URL resolution ([Capability.Share][dev.brahmkshatriya.echo.models.Capability.Share]). See [ActionsFeatureScope]. */
    public fun share(resolver: suspend (Actionable) -> String)

    /**
     * Registers a custom context-menu action on [targets] ([Capability.CustomActions][dev.brahmkshatriya.echo.models.Capability.CustomActions]).
     * See [ActionsFeatureScope] for an example.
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
 * Capability DSL for resolving external URLs and custom protocol links ([EchoScope.links]).
 *
 * Also declare matching URL patterns in `build.gradle.kts` (`extension("<id>") { links { ... } }`)
 * so Echo registers OS protocol handlers and link openers.
 *
 * ```kotlin
 * links {
 *     resolve { url ->
 *         when {
 *             "/track/" in url -> {
 *                 val id = url.substringAfter("/track/").substringBefore('?')
 *                 DeepLinkTarget.Media(track(id, id))
 *             }
 *             "/search?q=" in url -> DeepLinkTarget.Search(url.substringAfter("q="))
 *             else -> null
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.links
 * @see DeepLinkTarget
 */
@EchoDsl
public interface LinksFeatureScope : EchoServices {
    /**
     * **Required.** Resolves an incoming `url` to a [DeepLinkTarget], or `null` if unhandled.
     * See [LinksFeatureScope] for an example.
     */
    public fun resolve(resolver: suspend (url: String) -> DeepLinkTarget?)
}

/**
 * Capability DSL for lazily resolving [ImageSource.Custom] references on demand ([EchoScope.images]).
 *
 * Return a concrete [ImageSource] ([ImageSource.Url], [ImageSource.Uri], [ImageSource.Bytes],
 * [ImageSource.Asset], or [ImageSource.HexColor]), or `null` to keep the fallback artwork.
 * Returning another [ImageSource.Custom] is treated as `null` to prevent recursion.
 *
 * ```kotlin
 * images {
 *     load { id ->
 *         "https://cdn.example.com/art/$id.jpg".toImageSource()
 *     }
 * }
 * ```
 *
 * @see EchoScope.images
 * @see ImageSource.Custom
 */
@EchoDsl
public interface ImagesFeatureScope : EchoServices {
    /**
     * **Required.** Resolves [ImageSource.Custom.id] into a concrete [ImageSource], or `null` if unavailable.
     * See [ImagesFeatureScope] for an example.
     */
    public fun load(loader: suspend (id: String) -> ImageSource?)
}
