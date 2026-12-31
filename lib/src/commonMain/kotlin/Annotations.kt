package dev.brahmkshatriya.echo

/**
 * DSL marker isolating Echo's extension capability builders
 * (such as [dev.brahmkshatriya.echo.dsl.EchoScope] and nested feature scopes) so outer
 * registration blocks cannot be accidentally invoked inside nested blocks while runtime host
 * services remain available via [dev.brahmkshatriya.echo.dsl.EchoServices].
 */
@DslMarker
public annotation class EchoDsl

/**
 * DSL marker isolating Echo's standalone media model builders
 * ([track][dev.brahmkshatriya.echo.models.track], [album][dev.brahmkshatriya.echo.models.album],
 * [artist][dev.brahmkshatriya.echo.models.artist], [playlist][dev.brahmkshatriya.echo.models.playlist],
 * and [radio][dev.brahmkshatriya.echo.models.radio]) from each other without hiding host services
 * from an enclosing extension scope.
 */
@DslMarker
public annotation class EchoModelDsl

/**
 * Marks a top-level `val`, `var`, or zero-argument `fun` returning an
 * [ExtensionDefinition][dev.brahmkshatriya.echo.dsl.ExtensionDefinition] for automatic discovery by
 * Echo's Gradle plugin (`dev.brahmkshatriya.echo.wasm`).
 *
 * ### Source-scanner requirements
 * - Must annotate a **top-level**, non-`private`, non-extension `val`/`var` or zero-parameter `fun`
 *   declared inside a non-empty `package` (parameters, receivers, `private` visibility, root
 *   package, nested declarations, and classes/objects fail the build).
 * - Leave [id] blank to default to the Kotlin declaration name, or pass a constant string literal
 *   or same-file top-level `const val` (no interpolation or cross-file constants).
 * - Every collected ID must match an `extension("<id>") { ... }` entry in `echoExtensionRepo { ... }`.
 *   Multiple `@Extension` declarations can share one `.ewasm` package.
 *
 * See [extension][dev.brahmkshatriya.echo.dsl.extension] for a complete example.
 *
 * @property id Unique extension ID matching Gradle `echoExtensionRepo { extension(...) }`, or blank to use the declaration name.
 * @see dev.brahmkshatriya.echo.dsl.extension
 * @see dev.brahmkshatriya.echo.dsl.EchoScope
 * @see dev.brahmkshatriya.echo.dsl.EchoBundle
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class Extension(public val id: String = "")
