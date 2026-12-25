package dev.brahmkshatriya.echo

/**
 * DSL marker isolating Echo's extension capability builders and model builders
 * (such as [dev.brahmkshatriya.echo.dsl.EchoScope], feature scopes, and [track][dev.brahmkshatriya.echo.models.track] /
 * [album][dev.brahmkshatriya.echo.models.album] builders) so outer receivers are not accidentally invoked inside nested blocks.
 */
@DslMarker
public annotation class EchoDsl

/**
 * Marks a top-level `val`, `var`, or zero-argument `fun` returning an
 * [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] for automatic collection by
 * Echo's Gradle plugins (`dev.brahmkshatriya.echo.wasm` and `dev.brahmkshatriya.echo.native`).
 *
 * ### Source-scanner requirements
 * - Must annotate a **top-level** non-extension `val`/`var` or zero-parameter `fun` (functions
 *   with parameters (even defaulted ones), extension receivers, and `@Extension` placed inside a
 *   `class`/`object`/`function` or directly on a `class`/`object`/`interface`/`typealias` fail the build).
 * - When [id][dev.brahmkshatriya.echo.Extension.id] is blank, the annotated Kotlin declaration name is used as the extension ID. When
 *   specified, [id][dev.brahmkshatriya.echo.Extension.id] must be a constant string literal without interpolation or `const val` references
 *   (parsed at build time by Echo's source scanner).
 * - Every collected extension ID must match an `extension("<id>") { ... }` entry declared in the
 *   Gradle `echoExtensionRepo { ... }` block so manifest metadata, Wasm permissions, and the generated
 *   [EchoBundle][dev.brahmkshatriya.echo.dsl.EchoBundle] stay in sync. Multiple extensions may be
 *   bundled inside a single Echo package archive by annotating multiple top-level definitions.
 *
 * ```kotlin
 * suspend fun loadHome(
 *     tab: Tab?,
 *     cursor: String?,
 * ): FeedPage<StandardFeedItem> {
 *     val item = track("t-1", "Hello Echo") {
 *         artist("a-1", "Nova")
 *         coverUrl("https://cdn.example.com/cover.jpg")
 *     }
 *     val shelf = StandardFeedItem.Section(
 *         id = "featured",
 *         title = "Featured",
 *         items = listOf(item),
 *     )
 *     return listOf(shelf).toFeedPage()
 * }
 *
 * @Extension("my_music")
 * val myMusic = extension {
 *     home {
 *         feed { page(::loadHome) }
 *     }
 *     tracks {
 *         load { partial ->
 *             val s = Streamable("mp3", quality = 320, label = "MP3")
 *             partial.copy(streamables = listOf(s))
 *         }
 *         stream { track, s ->
 *             val url = "https://cdn.example.com/${track.id}/${s.id}.mp3"
 *             url.toStreamMedia()
 *         }
 *     }
 * }
 * ```
 *
 * @property id Unique extension identifier matching the corresponding Gradle `echoExtensionRepo { extension(...) }`
 * block, or blank to default to the Kotlin declaration's simple name.
 * @see dev.brahmkshatriya.echo.dsl.extension
 * @see dev.brahmkshatriya.echo.dsl.EchoScope
 * @see dev.brahmkshatriya.echo.dsl.EchoBundle
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class Extension(public val id: String = "")
