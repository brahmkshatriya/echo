package dev.brahmkshatriya.echo.gradle

import org.gradle.api.Action
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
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
 * Package-level opt-in for shared storage or credentials across multiple Wasm extensions bundled
 * in the same Echo package archive (Wasm extensions only; native extensions do not use sandbox
 * permissions).
 *
 * Configured via `echoExtensionRepo { sharedPermissions { ... } }`:
 *
 * ```kotlin
 * echoExtensionRepo {
 *     sharedPermissions {
 *         storage()
 *         credentials()
 *     }
 * }
 * ```
 */
open class EchoSharedPermissionsConfig @Inject constructor(
    objects: ObjectFactory,
) {
    /** Enables `EchoScope.packageStorage` across Wasm extensions in the package (`false` by default). */
    val storage: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Enables `EchoScope.packageCredentials` across Wasm extensions in the package (`false` by default). */
    val credentials: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Grants shared package-wide storage access across all bundled Wasm extensions. */
    fun storage(enabled: Boolean = true) {
        storage.set(enabled)
    }

    /** Grants shared package-wide credential vault access across all bundled Wasm extensions. */
    fun credentials(enabled: Boolean = true) {
        credentials.set(enabled)
    }
}

/**
 * Sandbox capability permissions granted to an individual Wasm extension inside
 * [EchoWasmExtensionConfig.permissions][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionConfig.permissions]
 * (Wasm extensions only; native extensions do not declare or enforce sandbox permissions).
 *
 * ### Available permissions inside `permissions { ... }`
 * - **Network:** [http][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.http] (HTTP/HTTPS hosts), [webSocket][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.webSocket] (`ws://`/`wss://` hosts), [tcp][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.tcp] (`host:port`), [udp][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.udp] (`host:port`)
 * - **Storage & secrets:** [storage][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.storage] (`EchoStorage`), [credentials][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.credentials] (`EchoCredentials`)
 * - **Browser & IPC:** [webView][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.webView] (`EchoWebView` / `auth { webLogin }`), [extensions][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.extensions] (`EchoExtensions`, optionally restricted by ID)
 *
 * Echo enforces every permission host-side; unpermitted calls fail with `EchoError.Unauthorized`.
 *
 * Host patterns (`http`, `webSocket`, `webView`) support exact hosts (`"api.example.com"`),
 * wildcard subdomains (`"*.cdn.example.com"`), or `"*"`. Endpoint patterns (`tcp`, `udp`) also
 * accept ports (`"192.168.1.50:6600"`, `"host:8000-8999"`, `"host:*"`, `"*:port"`).
 *
 * ```kotlin
 * permissions {
 *     http("api.example.com", "*.cdn.example.com")
 *     webSocket("realtime.example.com")
 *     webView("example.com", "*.example.com")
 *     storage()
 *     credentials()
 *     extensions("lyrics_ext")
 * }
 * ```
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

    /** Grants access to `EchoStorage` (`Persistent`, `Cache`, `Temporary`) when `true`. */
    val storage: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Grants access to `EchoCredentials` encrypted secret storage and header bindings when `true`. */
    val credentials: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Allowlisted WebView host patterns for `EchoWebView` and `auth { webLogin(...) }`. */
    val webView: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

    /** Grants access to query and call sibling extensions via `EchoExtensions` when `true`. */
    val crossExtensionEnabled: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /** Optional target extension ID allowlist when [crossExtensionEnabled][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.crossExtensionEnabled] is `true` (empty allows any loaded extension). */
    val crossExtensionIds: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())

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

    /** Grants or denies sandboxed `EchoStorage` access. */
    fun storage(enabled: Boolean = true) {
        storage.set(enabled)
    }

    /** Grants or denies encrypted `EchoCredentials` access. */
    fun credentials(enabled: Boolean = true) {
        credentials.set(enabled)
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
}

/**
 * Configuration block for one extension entry declared inside
 * `echoExtensionRepo { extension("<id>") { ... } }`.
 *
 * Used directly by native extensions (`dev.brahmkshatriya.echo.native`), which run with direct
 * host access and do not declare sandbox permissions. Wasm extensions receive
 * [EchoWasmExtensionConfig][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionConfig], which adds
 * `permissions { ... }`.
 *
 * ### Available inside `extension("<id>") { ... }` (all optional)
 * - **Metadata:** [name][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.name], [description][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.description], [icon][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.icon], [tags][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.tags], [adultContent][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.adultContent]
 *
 * The ID must match the corresponding `@Extension("<id>")` Kotlin declaration (checked automatically
 * by the `echoCheck` task).
 */
enum class EchoAdultContent(val manifestValue: String) {
    /** Safe for general audiences; does not provide 18+ content (default). */
    No("no"),

    /** Mixed extension that may surface or provide access to 18+ content. */
    Maybe("maybe"),

    /** Dedicated 18+ / NSFW extension; hidden by default in Echo unless explicitly enabled. */
    Yes("yes"),
}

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

    /** Alias for [custom]. */
    fun scheme(scheme: String, host: String? = null, pathPrefix: String? = null) {
        rules += EchoLinkRuleConfig(scheme, host, pathPrefix)
    }

    /** Adds an explicit rule for [scheme], optional [host], and optional [pathPrefix]. */
    fun rule(scheme: String, host: String? = null, pathPrefix: String? = null) {
        rules += EchoLinkRuleConfig(scheme, host, pathPrefix)
    }
}

/**
 * Configuration block for one Wasm extension entry declared inside
 * `echoExtensionRepo { extension("<id>") { ... } }` when applying `dev.brahmkshatriya.echo.wasm`.
 *
 * ### Available inside `extension("<id>") { ... }` (all optional)
 * - **Metadata:** [name][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.name], [description][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.description], [icon][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.icon], [tags][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.tags], [adultContent][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.adultContent]
 * - **Sandbox:** [permissions][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionConfig.permissions] ([EchoPermissionsConfig][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig]: `http`, `webSocket`, `tcp`, `udp`, `storage`, `credentials`, `webView`, `extensions`)
 *
 * The ID must match the corresponding `@Extension("<id>")` Kotlin declaration (checked automatically
 * by the `echoCheck` task).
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
     *   [storage][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.storage], [credentials][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.credentials],
     *   [webView][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.webView], [extensions][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig.extensions]
     */
    fun permissions(configure: Action<in EchoPermissionsConfig>) {
        configure.execute(permissions)
    }
}

/**
 * Shared base configuration for the `echoExtensionRepo { ... }` Gradle DSL extension registered
 * by `dev.brahmkshatriya.echo.wasm` ([EchoWasmExtensionRepo][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionRepo])
 * and `dev.brahmkshatriya.echo.native` ([EchoNativeExtensionRepo][dev.brahmkshatriya.echo.gradle.EchoNativeExtensionRepo]).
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

/**
 * Root `echoExtensionRepo { ... }` Gradle DSL extension registered by
 * `dev.brahmkshatriya.echo.wasm`.
 *
 * ### Available inside `echoExtensionRepo { ... }`
 * - **Required:** [packageId][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.packageId], [version][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.version] (or top-level `project.version`), at least one [extension][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionRepo.extension]
 * - **Optional:** [versionCode][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.versionCode], [minEchoVersion][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.minEchoVersion], [author][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.author], [repoUrl][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.repoUrl], [updateUrl][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.updateUrl], [license][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.license],
 *   [sharedPermissions][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionRepo.sharedPermissions]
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
 *             storage()
 *             credentials()
 *         }
 *     }
 * }
 * ```
 */
open class EchoWasmExtensionRepo @Inject constructor(
    objects: ObjectFactory,
) : EchoExtensionRepoConfig<EchoWasmExtensionConfig>(objects) {
    /** Shared package-level permissions ([EchoSharedPermissionsConfig][dev.brahmkshatriya.echo.gradle.EchoSharedPermissionsConfig]) across bundled Wasm extensions. */
    val sharedPermissions: EchoSharedPermissionsConfig =
        objects.newInstance(EchoSharedPermissionsConfig::class.java)

    /**
     * Configures shared storage/credentials across Wasm extensions inside the same Echo package.
     *
     * - **Available inside:** [storage][dev.brahmkshatriya.echo.gradle.EchoSharedPermissionsConfig.storage],
     *   [credentials][dev.brahmkshatriya.echo.gradle.EchoSharedPermissionsConfig.credentials]
     */
    fun sharedPermissions(configure: Action<in EchoSharedPermissionsConfig>) {
        configure.execute(sharedPermissions)
    }

    /**
     * **Required (at least one).** Declares or updates a Wasm extension entry matching a
     * `@Extension("<id>")` Kotlin declaration.
     *
     * ### Available inside `extension("<id>") { ... }` (all optional)
     * - **Metadata:** [name][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.name], [description][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.description],
     *   [icon][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.icon], [tags][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.tags]
     * - **Sandbox:** [permissions][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionConfig.permissions] ([EchoPermissionsConfig][dev.brahmkshatriya.echo.gradle.EchoPermissionsConfig])
     *
     * ```kotlin
     * extension("my_ext") {
     *     name = "My Extension"
     *     description = "Streams tracks from Example"
     *     icon = "icon.png"
     *     tags("music", "streaming")
     *     permissions {
     *         http("api.example.com")
     *         storage()
     *     }
     * }
     * ```
     *
     * @param id Unique non-blank extension identifier.
     * @param configure Configuration lambda executed on [EchoWasmExtensionConfig][dev.brahmkshatriya.echo.gradle.EchoWasmExtensionConfig].
     */
    fun extension(id: String, configure: Action<in EchoWasmExtensionConfig>) {
        val config = declaredExtensions.getOrPut(id) {
            objects.newInstance(EchoWasmExtensionConfig::class.java, id)
        }
        configure.execute(config)
    }
}

/**
 * Root `echoExtensionRepo { ... }` Gradle DSL extension registered by
 * `dev.brahmkshatriya.echo.native`.
 *
 * Native extensions run directly inside the host binary and do not declare sandbox permissions.
 *
 * ### Available inside `echoExtensionRepo { ... }`
 * - **Required:** [packageId][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.packageId], [version][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.version] (or top-level `project.version`), at least one [extension][dev.brahmkshatriya.echo.gradle.EchoNativeExtensionRepo.extension]
 * - **Optional:** [versionCode][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.versionCode], [minEchoVersion][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.minEchoVersion], [author][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.author], [repoUrl][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.repoUrl], [updateUrl][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.updateUrl], [license][dev.brahmkshatriya.echo.gradle.EchoExtensionRepoConfig.license],
 *   [nativeTarget][dev.brahmkshatriya.echo.gradle.EchoNativeExtensionRepo.nativeTarget], [androidResources][dev.brahmkshatriya.echo.gradle.EchoNativeExtensionRepo.androidResources]
 *
 * ```kotlin
 * plugins {
 *     id("dev.brahmkshatriya.echo.native")
 * }
 *
 * echoExtensionRepo {
 *     packageId = "com.example.nativeext"
 *     version = "1.0.0"
 *     versionCode = 1
 *     minEchoVersion = "0.0.1"
 *     author("Your Name", "https://example.com")
 *     extension("my_ext") {
 *         name = "My Native Extension"
 *         description = "Native Echo extension"
 *         icon = "assets/icon.png"
 *         tags("music")
 *     }
 * }
 * ```
 */
open class EchoNativeExtensionRepo @Inject constructor(
    objects: ObjectFactory,
) : EchoExtensionRepoConfig<EchoExtensionConfig>(objects) {
    /**
     * Target platform override used by `dev.brahmkshatriya.echo.native` to select the archive
     * extension (`.edll`, `.eso`, `.edylib`, `.edex`, `.eapk`, `.emjs`), such as `"windows"`,
     * `"linux"`, `"macos"`, `"android"`, `"android-dex"`, `"android-apk"`, or `"web"`.
     * Can also be passed via `-PechoNativeTarget=...`.
     */
    val nativeTarget: Property<String> = objects.property(String::class.java)

    /**
     * Set to `true` when an Android native extension bundles Android resources so `echoPackage`
     * emits `.eapk` instead of `.edex` (defaults to `false`).
     */
    val androidResources: Property<Boolean> = objects.property(Boolean::class.java).convention(false)

    /**
     * Optional path to an Echo Desktop Runtime Loader Host SDK directory (containing
     * `<target>/host-sdk.properties` or `host-sdk.properties`). Defaults to
     * `~/.echo/native-host-sdk` (or `-PechoNativeHostSdk=...`).
     */
    val hostSdkDir: Property<String> = objects.property(String::class.java)

    /** Android `minSdkVersion` used when building the inner signed APK for `.eapk` (defaults to 24). */
    val androidMinSdk: Property<Int> = objects.property(Int::class.java).convention(24)

    /** Android `targetSdkVersion` used when building the inner signed APK for `.eapk` (defaults to 37). */
    val androidTargetSdk: Property<Int> = objects.property(Int::class.java).convention(37)

    /** Optional keystore path used to sign the inner APK inside `.eapk` (defaults to `~/.android/debug.keystore`). */
    val androidKeystoreFile: Property<String> = objects.property(String::class.java)

    /** Keystore password for signing the inner APK inside `.eapk` (defaults to `"android"`). */
    val androidKeystorePassword: Property<String> = objects.property(String::class.java).convention("android")

    /** Key alias for signing the inner APK inside `.eapk` (defaults to `"androiddebugkey"`). */
    val androidKeyAlias: Property<String> = objects.property(String::class.java).convention("androiddebugkey")

    /** Key password for signing the inner APK inside `.eapk` (defaults to `"android"`). */
    val androidKeyPassword: Property<String> = objects.property(String::class.java).convention("android")

    /**
     * **Required (at least one).** Declares or updates a native extension entry matching a
     * `@Extension("<id>")` Kotlin declaration.
     *
     * ### Available inside `extension("<id>") { ... }` (all optional)
     * - **Metadata:** [name][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.name], [description][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.description],
     *   [icon][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.icon], [tags][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig.tags]
     *
     * @param id Unique non-blank extension identifier.
     * @param configure Configuration lambda executed on [EchoExtensionConfig][dev.brahmkshatriya.echo.gradle.EchoExtensionConfig].
     */
    fun extension(id: String, configure: Action<in EchoExtensionConfig>) {
        val config = declaredExtensions.getOrPut(id) {
            objects.newInstance(EchoExtensionConfig::class.java, id)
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
    val storage: Boolean = false,
    val credentials: Boolean = false,
    val webView: List<String> = emptyList(),
    val crossExtensionEnabled: Boolean = false,
    val crossExtensionIds: List<String> = emptyList(),
    val links: List<EchoLinkRuleConfig> = emptyList(),
) : Serializable
