package dev.brahmkshatriya.echo.gradle

import org.gradle.api.Action
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import java.io.File
import java.io.Serializable
import javax.inject.Inject

/**
 * Author metadata entry configured via [EchoExtensionRepoConfig.author][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.author].
 *
 * @property name Author display name or handle.
 * @property url Optional website, profile, or sponsor URL.
 */
data class EchoAuthorConfig(
    val name: String,
    val url: String? = null,
) : Serializable

/**
 * Host-enforced sandbox permissions granted to an extension inside
 * [EchoWasmExtensionConfig.permissions].
 *
 * - **Network:** [http] (HTTP/HTTPS hosts), [webSocket] (`ws://`/`wss://` hosts), [tcp] (`host:port`), [udp] (`host:port`)
 * - **Browser, IPC & Host:** [webView], [extensions], [nativeDriver], [files]
 *
 * Unpermitted host callbacks fail with `EchoError.Unauthorized`; unpermitted HTTP requests in
 * `.ewasm` surface as `IllegalStateException("Host HTTP request failed")`. Extension `storage` and
 * `packageStorage` are always available without declaring permissions. Extension-configured proxies
 * (`HttpClient { engine { proxy = ... } }` and `StreamMedia.Http.proxyUrl`) need no separate
 * permission entry; target hosts are still checked against [http] and [webSocket].
 *
 * Host patterns support exact hosts (`"api.example.com"`), wildcard subdomains (`"*.cdn.example.com"`),
 * or `"*"`. Endpoint patterns (`tcp`, `udp`) also accept ports (`"192.168.1.50:6600"`, `"host:8000-8999"`, `"host:*"`, `"*:port"`).
 *
 * ```kotlin
 * permissions {
 *     http("api.example.com", "*.cdn.example.com")
 *     webSocket("realtime.example.com")
 *     webView("example.com", "*.example.com")
 *     extensions("lyrics_ext")
 *     files()
 * }
 * ```
 *
 * @see EchoWasmExtensionConfig.permissions
 */
open class EchoPermissionsConfig @Inject constructor(
    objects: ObjectFactory,
) {
    /** Allowlisted HTTP/HTTPS host patterns for Ktor `HttpClient` (`http`). */
    val http: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Allowlisted WebSocket (`ws://`/`wss://`) host patterns for Ktor `WebSockets` clients. */
    val webSocket: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Allowlisted TCP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"*"`) for Ktor `aSocket(...).tcp()`. */
    val tcp: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Allowlisted UDP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"*"`) for Ktor `aSocket(...).udp()`. */
    val udp: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Allowlisted WebView host patterns for `EchoWebView` and `auth { webLogin(...) }`. */
    val webView: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Grants access to query and call sibling extensions via `EchoExtensions` when `true`. */
    val crossExtensionEnabled: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Optional target extension ID allowlist when [crossExtensionEnabled][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.crossExtensionEnabled] is `true` (empty allows any loaded extension). */
    val crossExtensionIds: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Grants permission to launch and invoke this package's bundled platform native driver (`artifacts.drivers`). */
    val nativeDriver: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Grants permission to access user-selected local files and folders via `EchoFiles`. */
    val files: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Appends allowlisted HTTP host patterns (exact host, `"*.domain"`, or `"*"`). */
    fun http(vararg hosts: String) {
        http.addAll(hosts.toList())
    }

    /** Appends allowlisted WebSocket (`ws://`/`wss://`) host patterns (exact host, `"*.domain"`, or `"*"`). */
    fun webSocket(vararg hosts: String) {
        webSocket.addAll(hosts.toList())
    }

    /** Appends allowlisted raw TCP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"host:min-max"`, or `"*"`). */
    fun tcp(vararg endpoints: String) {
        tcp.addAll(endpoints.toList())
    }

    /** Appends allowlisted raw UDP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"host:min-max"`, or `"*"`). */
    fun udp(vararg endpoints: String) {
        udp.addAll(endpoints.toList())
    }

    /** Appends allowlisted WebView host patterns (`EchoWebView` / `auth { webLogin }`). */
    fun webView(vararg hosts: String) {
        webView.addAll(hosts.toList())
    }

    /**
     * Enables cross-extension invocation via `EchoExtensions`.
     *
     * Pass explicit extension IDs to restrict targets to an allowlist, or pass no IDs to allow
     * calling any loaded extension.
     */
    fun extensions(vararg ids: String) {
        crossExtensionEnabled.set(true)
        if (ids.isNotEmpty()) {
            crossExtensionIds.addAll(ids.toList())
        }
    }

    /** Grants or denies access to this package's bundled platform native driver (`artifacts.drivers`). */
    fun nativeDriver(enabled: Boolean = true) {
        nativeDriver.set(enabled)
    }

    /** Grants or denies access to user-selected local files and folders via `EchoFiles`. */
    fun files(enabled: Boolean = true) {
        files.set(enabled)
    }
}

/** 18+ / adult content classification declared per extension in `echoExtensionRepo`. */
enum class EchoAdultContent(val manifestValue: String) {
    /** Safe for general audiences; does not provide 18+ content (default). */
    No("no"),

    /** Mixed extension that may surface or provide access to 18+ content. */
    Maybe("maybe"),

    /** Dedicated 18+ / NSFW extension; hidden by default in Echo unless explicitly enabled. */
    Yes("yes"),
}

/**
 * Base metadata and link configuration for one extension declared inside
 * `echoExtensionRepo { extension("<id>") { ... } }`.
 *
 * - **Metadata:** [name], [description], [icon], [tags], [adultContent]
 * - **Deep links:** [links] ([EchoLinksConfig])
 *
 * The ID must match `@Extension("<id>")` in Kotlin (verified by `echoCheck`).
 *
 * @see EchoWasmExtensionConfig
 * @see EchoLinksConfig
 */
@Suppress("unused")
open class EchoExtensionConfig @Inject constructor(
    private val extId: String,
    objects: ObjectFactory,
) {
    /** Unique extension identifier matching `@Extension("<id>")`. */
    val id: String
        get() = extId

    /** User-facing display name shown in Echo's extension picker (defaults to [id][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.id]). */
    val name: Property<String> = objects.property(String::class.java).convention(extId)

    /** Short description shown in Echo's extension manager. */
    val description: Property<String> = objects.property(String::class.java).convention("")

    /** Optional icon path inside `assets/` or `src/commonMain/resources/` (e.g., `"icon.png"` or `"assets/icon.png"`; normalized to `"assets/..."` in `manifest.json`). */
    val icon: Property<String> = objects.property(String::class.java)

    /** Search/category tags surfaced in Echo extension catalogs. */
    val tags: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Whether this extension can contain 18+ / adult content (`no`, `maybe`, or `yes`; defaults to `no`). */
    val adultContent: Property<EchoAdultContent> =
        objects.property(EchoAdultContent::class.java).convention(EchoAdultContent.No)

    /** Appends catalog/search tags for this extension. */
    fun tags(vararg values: String) {
        tags.addAll(values.toList())
    }

    /** Sets the 18+ / adult content rating for this extension. */
    fun adultContent(value: EchoAdultContent) {
        adultContent.set(value)
    }

    /** Sets the 18+ / adult content rating (`"no"`, `"maybe"`, or `"yes"`, case-insensitive). */
    fun adultContent(value: String) {
        val parsed = EchoAdultContent.entries.firstOrNull {
            it.manifestValue.equals(value.trim(), ignoreCase = true) ||
                it.name.equals(value.trim(), ignoreCase = true)
        } ?: throw IllegalArgumentException(
            "Invalid adultContent '$value' for extension '$extId'; expected 'no', 'maybe', or 'yes'",
        )
        adultContent.set(parsed)
    }

    /** Deep-link URL / custom-scheme rules declared for this extension ([EchoLinksConfig][dev.brahmkshatriya.echo.gradle.EchoLinksConfig]). */
    val links: EchoLinksConfig = objects.newInstance(EchoLinksConfig::class.java)

    /** Configures supported `http://`, `https://`, and custom-scheme deep links for this extension. */
    fun links(configure: Action<in EchoLinksConfig>) {
        configure.execute(links)
    }
}

/**
 * Single URL / protocol pattern declared inside `links { ... }`.
 */
data class EchoLinkRuleConfig(
    val scheme: String,
    val host: String? = null,
    val pathPrefix: String? = null,
) : Serializable

/**
 * DSL block inside `extension("<id>") { links { ... } }` declaring external HTTP/HTTPS hosts
 * (Android link opener + in-app resolver) and custom URI schemes (Android + Desktop).
 *
 * ```kotlin
 * links {
 *     https("example.com", "m.example.com", pathPrefix = "/track/")
 *     custom("myext")
 * }
 * ```
 */
@Suppress("unused")
open class EchoLinksConfig {
    internal val rules: MutableList<EchoLinkRuleConfig> = mutableListOf()

    /** Registers `https://<host>` link rule(s) (Android link opener & in-app resolver). */
    fun https(vararg hosts: String, pathPrefix: String? = null) {
        hosts.forEach { host -> rules += EchoLinkRuleConfig("https", host, pathPrefix) }
    }

    /** Registers `http://<host>` link rule(s) (Android link opener & in-app resolver). */
    fun http(vararg hosts: String, pathPrefix: String? = null) {
        hosts.forEach { host -> rules += EchoLinkRuleConfig("http", host, pathPrefix) }
    }

    /** Registers a custom protocol scheme rule (e.g., `custom("soundcloud")` or `custom("spotify", host = "track")`). */
    fun custom(scheme: String, host: String? = null, pathPrefix: String? = null) {
        rules += EchoLinkRuleConfig(scheme, host, pathPrefix)
    }
}

/**
 * Configuration block for one Wasm extension entry declared inside
 * `echoExtensionRepo { extension("<id>") { ... } }` (`dev.brahmkshatriya.echo.wasm`).
 *
 * - **Metadata:** [name][EchoExtensionConfig.name], [description][EchoExtensionConfig.description], [icon][EchoExtensionConfig.icon], [tags][EchoExtensionConfig.tags], [adultContent][EchoExtensionConfig.adultContent]
 * - **Deep links:** [links][EchoExtensionConfig.links] ([EchoLinksConfig])
 * - **Sandbox:** [permissions] ([EchoPermissionsConfig])
 *
 * See [EchoWasmExtensionRepo] for a complete Gradle DSL example.
 *
 * @see EchoWasmExtensionRepo
 * @see EchoPermissionsConfig
 * @see EchoLinksConfig
 */
open class EchoWasmExtensionConfig @Inject constructor(
    extId: String,
    objects: ObjectFactory,
) : EchoExtensionConfig(extId, objects) {
    /** Host-enforced sandbox permissions for this Wasm extension ([EchoPermissionsConfig][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig]). */
    val permissions: EchoPermissionsConfig = objects.newInstance(EchoPermissionsConfig::class.java)

    /**
     * Configures host-enforced sandbox permissions ([EchoPermissionsConfig][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig]) for this Wasm extension.
     *
     * - **Available inside:** [http][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.http], [webSocket][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.webSocket],
     *   [tcp][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.tcp], [udp][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.udp],
     *   [webView][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.webView], [extensions][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.extensions],
     *   [nativeDriver][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.nativeDriver],
     *   [files][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.files]
     */
    fun permissions(configure: Action<in EchoPermissionsConfig>) {
        configure.execute(permissions)
    }
}

/**
 * Base configuration for the `echoExtensionRepo { ... }` Gradle DSL extension registered
 * by `dev.brahmkshatriya.echo.wasm` ([EchoWasmExtensionRepo][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionRepo]).
 */
abstract class EchoExtensionRepoConfig<T : EchoExtensionConfig>(
    protected val objects: ObjectFactory,
) {
    /** **Required.** Reverse-DNS package identifier written to `manifest.json` (`packageId`). */
    val packageId: Property<String> = objects.property(String::class.java)

    /** **Required** (or set top-level `project.version`). Human-readable semantic version string. */
    val version: Property<String> = objects.property(String::class.java)

    /** Monotonically increasing positive integer version used for update comparisons (defaults to `1`). */
    val versionCode: Property<Int> = objects.property(Int::class.java).convention(1)

    /** Minimum compatible Echo host version string (defaults to `"0.0.1"`). */
    val minEchoVersion: Property<String> = objects.property(String::class.java).convention("0.0.1")

    /** Optional source repository URL surfaced in Echo's extension details sheet. */
    val repoUrl: Property<String> = objects.property(String::class.java)

    /** Optional catalog/update URL checked by Echo for newer releases. */
    val updateUrl: Property<String> = objects.property(String::class.java)

    /** Optional SPDX license identifier or license URL. */
    val license: Property<String> = objects.property(String::class.java)

    /** Package authors added via [author][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.author]. */
    val authors: ListProperty<EchoAuthorConfig> = objects.listProperty(EchoAuthorConfig::class.java).convention(emptyList())

    internal val declaredExtensions: MutableMap<String, T> = linkedMapOf()

    /** Snapshot map of declared extension entries keyed by extension ID. */
    @Suppress("unused")
    val registeredExtensions: Map<String, T>
        get() = declaredExtensions.toMap()

    /** Adds an author entry to [authors][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.authors]. */
    fun author(name: String, url: String? = null) {
        authors.add(EchoAuthorConfig(name = name, url = url))
    }
}

/** Packaged platform driver descriptor emitted into `manifest.json`. */
data class EchoDriverSpec(
    val platform: String,
    val kind: String,
    val archivePath: String,
    val sourcePath: String,
    val entryClass: String? = null,
    val args: List<String> = emptyList(),
    val extraFiles: Map<String, String> = emptyMap(),
) : Serializable

/**
 * Configures optional per-platform native driver payloads co-located inside a universal `.ewasm`
 * archive (`artifacts/drivers/<platform>/...`).
 *
 * Third-party extensions must also declare `permissions { nativeDriver() }` on the extension entry
 * that calls `driver.call(...)`. Supported platforms:
 * - [desktopProcess]: native executable speaking 4-byte length-prefixed CBOR over loopback TCP
 *   (`--port`, `--parent-pid`, and `ECHO_DRIVER_TOKEN` env var; `"linux-x64"`, `"linux-arm64"`,
 *   `"windows-x64"`, `"macos-arm64"`).
 * - [androidDex]: R8-repackaged DEX `.jar` implementing `dev.brahmkshatriya.echo.host.EchoAndroidDriver`
 *   (build with `registerEchoAndroidDriverDexTask` for KMP Android or `com.android.library` modules;
 *   native `.so` libraries in `extraFiles` are added to the loader's native library search path).
 * - [webJs]: browser ES module `.mjs` exporting `call(method, arg)` and optional `close()`
 *   (`extraFiles` are not staged on Web; return plain strings, JSON-serializable objects, or CBOR
 *   `Uint8Array` when preserving whole-number floats).
 *
 * Third-party native drivers are not supported on iOS.
 */
@Suppress("unused")
open class EchoDriversConfig {
    internal val specs: MutableMap<String, EchoDriverSpec> = linkedMapOf()
    internal val universalExcludedPlatforms: MutableSet<String> = linkedSetOf()
    internal val taskDependencies: MutableMap<String, MutableList<Any>> = linkedMapOf()

    fun desktopProcess(
        platform: String,
        executable: File,
        args: List<String> = emptyList(),
        extraFiles: Map<String, File> = emptyMap(),
        builtBy: Any? = null,
        includeInUniversal: Boolean = true,
    ) {
        val cleanPlatform = platform.trim()
        require(cleanPlatform.isNotEmpty()) { "Driver platform key must not be blank" }
        val archivePath = "artifacts/drivers/$cleanPlatform/${executable.name}"
        val extras = extraFiles.entries.associate { entry ->
            "artifacts/drivers/$cleanPlatform/${entry.key.trimStart('/')}" to entry.value.absolutePath
        }
        registerDriverSpec(
            spec = EchoDriverSpec(
                platform = cleanPlatform,
                kind = "desktop-process",
                archivePath = archivePath,
                sourcePath = executable.absolutePath,
                args = args,
                extraFiles = extras,
            ),
            builtBy = builtBy,
            includeInUniversal = includeInUniversal,
        )
    }

    fun androidDex(
        platform: String = "android",
        file: File,
        entryClass: String,
        extraFiles: Map<String, File> = emptyMap(),
        builtBy: Any? = null,
        includeInUniversal: Boolean = true,
    ) {
        val cleanPlatform = platform.trim()
        require(cleanPlatform.isNotEmpty()) { "Driver platform key must not be blank" }
        require(entryClass.isNotBlank()) { "Android driver entryClass must not be blank" }
        val archivePath = "artifacts/drivers/$cleanPlatform/${file.name}"
        val extras = extraFiles.entries.associate { entry ->
            "artifacts/drivers/$cleanPlatform/${entry.key.trimStart('/')}" to entry.value.absolutePath
        }
        registerDriverSpec(
            spec = EchoDriverSpec(
                platform = cleanPlatform,
                kind = "android-dex",
                archivePath = archivePath,
                sourcePath = file.absolutePath,
                entryClass = entryClass.trim(),
                extraFiles = extras,
            ),
            builtBy = builtBy,
            includeInUniversal = includeInUniversal,
        )
    }

    fun webJs(
        platform: String = "web",
        file: File,
        extraFiles: Map<String, File> = emptyMap(),
        builtBy: Any? = null,
        includeInUniversal: Boolean = true,
    ) {
        val cleanPlatform = platform.trim()
        require(cleanPlatform.isNotEmpty()) { "Driver platform key must not be blank" }
        val archivePath = "artifacts/drivers/$cleanPlatform/${file.name}"
        val extras = extraFiles.entries.associate { entry ->
            "artifacts/drivers/$cleanPlatform/${entry.key.trimStart('/')}" to entry.value.absolutePath
        }
        registerDriverSpec(
            spec = EchoDriverSpec(
                platform = cleanPlatform,
                kind = "web-js",
                archivePath = archivePath,
                sourcePath = file.absolutePath,
                extraFiles = extras,
            ),
            builtBy = builtBy,
            includeInUniversal = includeInUniversal,
        )
    }

    private fun registerDriverSpec(
        spec: EchoDriverSpec,
        builtBy: Any?,
        includeInUniversal: Boolean,
    ) {
        specs[spec.platform] = spec
        if (includeInUniversal) {
            universalExcludedPlatforms.remove(spec.platform)
        } else {
            universalExcludedPlatforms += spec.platform
        }
        if (builtBy != null) {
            taskDependencies.getOrPut(spec.platform) { mutableListOf() }.add(builtBy)
        }
    }
}

/**
 * Root `echoExtensionRepo { ... }` Gradle DSL extension registered by `dev.brahmkshatriya.echo.wasm`.
 *
 * - **Required:** [packageId][EchoExtensionRepoConfig.packageId], [version][EchoExtensionRepoConfig.version] (or `project.version`), at least one [extension]
 * - **Optional:** [versionCode][EchoExtensionRepoConfig.versionCode], [minEchoVersion][EchoExtensionRepoConfig.minEchoVersion], [author][EchoExtensionRepoConfig.author], [repoUrl][EchoExtensionRepoConfig.repoUrl], [updateUrl][EchoExtensionRepoConfig.updateUrl], [license][EchoExtensionRepoConfig.license], [drivers]
 *
 * ```kotlin
 * plugins {
 *     id("dev.brahmkshatriya.echo.wasm")
 * }
 *
 * echoExtensionRepo {
 *     packageId = "com.example.provider"
 *     version = "1.0.0"
 *     versionCode = 1
 *     minEchoVersion = "0.0.1"
 *     author("Your Name", "https://example.com")
 *     extension("my_ext") {
 *         name = "My Extension"
 *         description = "Streams tracks from Example"
 *         icon = "assets/icon.png"
 *         tags("music", "streaming")
 *         permissions {
 *             http("api.example.com", "*.cdn.example.com")
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoWasmExtensionConfig
 * @see EchoPermissionsConfig
 * @see EchoLinksConfig
 * @see EchoDriversConfig
 */
open class EchoWasmExtensionRepo @Inject constructor(
    objects: ObjectFactory,
) : EchoExtensionRepoConfig<EchoWasmExtensionConfig>(objects) {
    /** Optional per-platform thin native driver payloads bundled inside the universal `.ewasm` package. */
    val drivers: EchoDriversConfig = objects.newInstance(EchoDriversConfig::class.java)

    /** Configures optional per-platform native drivers bundled inside this `.ewasm` archive. */
    fun drivers(configure: Action<in EchoDriversConfig>) {
        configure.execute(drivers)
    }

    /**
     * **Required (at least one).** Declares or updates a Wasm extension entry matching
     * `@Extension("<id>")`. See [EchoWasmExtensionRepo] for an example.
     */
    fun extension(id: String, configure: Action<in EchoWasmExtensionConfig>) {
        val config = declaredExtensions.getOrPut(id) {
            objects.newInstance(EchoWasmExtensionConfig::class.java, id)
        }
        configure.execute(config)
    }
}

internal data class EchoExtensionSnapshot(
    val id: String,
    val displayName: String,
    val description: String,
    val icon: String?,
    val tags: List<String>,
    val adultContent: String = "no",
    val http: List<String> = emptyList(),
    val webSocket: List<String> = emptyList(),
    val tcp: List<String> = emptyList(),
    val udp: List<String> = emptyList(),
    val webView: List<String> = emptyList(),
    val crossExtensionEnabled: Boolean = false,
    val crossExtensionIds: List<String> = emptyList(),
    val nativeDriver: Boolean = false,
    val files: Boolean = false,
    val links: List<EchoLinkRuleConfig> = emptyList(),
) : Serializable
