package dev.brahmkshatriya.echo.manifest

import dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val RFC3986_SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,63}$")

/**
 * Validates that a package or extension identifier is non-blank and safe for storage namespaces,
 * encrypted account vault scopes, and file paths.
 */
public fun validateSafeExtensionIdentifier(id: String, label: String = "identifier"): String {
    val trimmed = id.trim()
    require(trimmed.isNotEmpty() && trimmed == id) {
        "$label must not be blank or have leading/trailing whitespace: '$id'"
    }
    require('\u0000' !in id) { "$label must not contain NUL bytes" }
    require('/' !in id && '\\' !in id && ':' !in id && ".." !in id && id != ".") {
        "$label contains forbidden path or scope characters: '$id'"
    }
    return id
}

/**
 * Execution tier declared inside a packaged Echo archive (`manifest.json`).
 */
@Serializable
public enum class EchoRuntimeKind {
    /** Cross-platform sandboxed Kotlin/Wasm-WASI package (`.ewasm`). */
    @SerialName("wasm")
    Wasm,
}

/**
 * Adult/18+ content classification declared per extension in `manifest.json` and extension store
 * JSON documents.
 *
 * By default Echo hides [Yes][dev.brahmkshatriya.echo.manifest.EchoAdultContent.Yes] extensions in
 * normal browsing and only surfaces 18+ view/filter options when the user explicitly opts in.
 */
@Serializable
public enum class EchoAdultContent {
    /** Safe for general audiences; does not provide 18+ content (default when omitted). */
    @SerialName("no")
    No,

    /** Mixed extension that may surface or provide access to 18+ content. */
    @SerialName("maybe")
    Maybe,

    /** Dedicated 18+ / NSFW extension; hidden by default unless explicitly toggled on. */
    @SerialName("yes")
    Yes,
}

/**
 * Package archive container format for Echo extensions.
 *
 * Uses a standard ZIP container (`.ewasm`) containing `manifest.json`, `assets/`, and
 * `artifacts/extension.wasm` (plus optional per-platform drivers under `artifacts/drivers/`).
 *
 * Archive filenames follow `<id>-<version>.ewasm` where `<id>` is the single declared extension ID
 * for single-extension packages or `packageId` for multi-extension packages.
 */
@Serializable
public enum class EchoPackageFormat(
    public val fileExtension: String,
    public val runtime: EchoRuntimeKind,
) {
    /** Cross-platform sandboxed Kotlin/Wasm-WASI package archive (`.ewasm`). */
    @SerialName("ewasm")
    Wasm("ewasm", EchoRuntimeKind.Wasm);

    /** Dotted file extension including the leading dot (e.g., `".ewasm"`). */
    public val dotExtension: String
        get() = ".$fileExtension"

    public companion object {
        /** Matches [fileName]'s dotted file extension (e.g., `"myext-1.0.0.ewasm"` or `".ewasm"`) to its [EchoPackageFormat][dev.brahmkshatriya.echo.manifest.EchoPackageFormat], or `null` if unknown. */
        public fun fromFileName(fileName: String): EchoPackageFormat? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return null
            return entries.firstOrNull { it.fileExtension == ext }
        }

        /**
         * Formats the canonical package archive filename `<id>-<version>.<ext>`, using the single
         * extension ID when [extensionIds] has size 1 or falling back to [packageId] for
         * multi-extension packages.
         */
        public fun packageFileName(
            packageId: String,
            extensionIds: List<String>,
            version: String,
            format: EchoPackageFormat = Wasm,
        ): String {
            val base = extensionIds.singleOrNull()?.takeIf(String::isNotBlank)
                ?: packageId.takeIf(String::isNotBlank)
                ?: error("Either a single extensionId or packageId must be non-blank")
            return "$base-$version${format.dotExtension}"
        }
    }
}

/**
 * Package author attribution entry stored in [EchoManifest.authors][dev.brahmkshatriya.echo.manifest.EchoManifest.authors].
 *
 * @property name Author or maintainer display name.
 * @property url Optional website or profile URL.
 */
@Serializable
public data class EchoAuthor(
    public val name: String,
    public val url: String? = null,
)

/**
 * Hash and optional signature record for a binary payload inside an Echo package archive.
 *
 * @property path Archive-relative path (e.g., `"artifacts/extension.wasm"`).
 * @property sha256 Hex-encoded SHA-256 digest of the artifact bytes.
 * @property signature Optional cryptographic signature for verification by the host installer.
 */
@Serializable
public data class EchoArtifactEntry(
    public val path: String,
    public val sha256: String,
    public val signature: String? = null,
)

/**
 * Platform native driver execution kind bundled optionally inside a universal `.ewasm` archive.
 */
@Serializable
public enum class EchoDriverKind {
    /** Barebones Android DEX/APK archive loaded via `DexClassLoader` (with optional bundled JNI `.so`s). */
    @SerialName("android-dex")
    AndroidDex,

    /** Standalone desktop helper binary spawned lazily by the host as a child process over loopback IPC. */
    @SerialName("desktop-process")
    DesktopProcess,

    /** Thin Web ES module (`.mjs`) dynamically imported by the browser host. */
    @SerialName("web-js")
    WebJs,
}

/**
 * Platform-specific native driver payload co-located inside a universal `.ewasm` package archive.
 *
 * @property kind Execution mechanism for this driver payload.
 * @property path Archive-relative entry path (executable, `.dex`/`.apk`, or `.mjs`).
 * @property sha256 Hex-encoded SHA-256 digest of [path].
 * @property entryClass Optional Android driver class name implementing `EchoAndroidDriver` (required for [EchoDriverKind.AndroidDex]).
 * @property args Optional extra command-line arguments appended when spawning [EchoDriverKind.DesktopProcess].
 * @property extraFiles Optional additional archive-relative files extracted alongside [path], mapped to their hex SHA-256 digests.
 * @property signature Optional cryptographic signature verified by the host installer.
 */
@Serializable
public data class EchoDriverArtifact(
    public val kind: EchoDriverKind,
    public val path: String,
    public val sha256: String,
    public val entryClass: String? = null,
    public val args: List<String> = emptyList(),
    public val extraFiles: Map<String, String> = emptyMap(),
    public val signature: String? = null,
)

/**
 * Binary artifact locations referenced from [EchoManifest.artifacts][dev.brahmkshatriya.echo.manifest.EchoManifest.artifacts].
 *
 * @property wasm Primary Wasm module artifact.
 * @property drivers Optional per-platform thin native driver payloads co-located inside a universal `.ewasm` package (keyed by `"linux-x64"`, `"windows-x64"`, `"macos-arm64"`, `"android"`, `"web"`, etc.).
 */
@Serializable
public data class EchoArtifacts(
    public val wasm: EchoArtifactEntry? = null,
    public val drivers: Map<String, EchoDriverArtifact> = emptyMap(),
)

/**
 * Cross-extension invocation permission entry inside [EchoExtensionPermissions][dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions].
 *
 * @property enabled Whether the extension is allowed to query/call sibling extensions via `EchoExtensions`.
 * @property ids Optional allowlist of target extension IDs; an empty list permits calling any extension.
 */
@Serializable
public data class EchoCrossExtensionPermission(
    public val enabled: Boolean = false,
    public val ids: List<String> = emptyList(),
)

/**
 * Sandbox capability permissions enforced host-side for a single declared Wasm extension.
 *
 * Normally generated automatically by `dev.brahmkshatriya.echo.wasm` from `permissions { ... }`.
 *
 * @property http Allowed HTTP/HTTPS target host patterns (exact hosts, wildcard subdomains like `"*.cdn.example.com"`, or `"*"`). Also enforced for requests sent through an extension-configured Ktor proxy (the proxy endpoint itself requires no manifest entry).
 * @property webView Allowed WebView host patterns.
 * @property extensions Cross-extension communication policy ([EchoCrossExtensionPermission][dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission]).
 * @property webSocket Allowed WebSocket (`ws://`/`wss://`) target host patterns (exact hosts, `"*.domain"`, or `"*"`). Also enforced when connecting through an extension-configured Ktor proxy.
 * @property tcp Allowed raw TCP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"host:8000-8999"`, `"*:port"`, or `"*"`).
 * @property udp Allowed raw UDP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"host:5000-5999"`, `"*:port"`, or `"*"`).
 * @property nativeDriver Whether this extension may launch and invoke its own bundled platform native driver (`artifacts.drivers`).
 * @property files Whether this extension may access user-selected local files and folders via `EchoFiles`.
 */
@Serializable
public data class EchoExtensionPermissions(
    public val http: List<String> = emptyList(),
    public val webView: List<String> = emptyList(),
    public val extensions: EchoCrossExtensionPermission = EchoCrossExtensionPermission(),
    public val webSocket: List<String> = emptyList(),
    public val tcp: List<String> = emptyList(),
    public val udp: List<String> = emptyList(),
    public val nativeDriver: Boolean = false,
    public val files: Boolean = false,
)

/**
 * URL / URI link pattern declared by an extension so Echo can offer direct link opening across
 * supported platforms.
 *
 * - **`http` / `https`** rules match web links on Android (via the generated Echo Link Opener APK)
 *   and in-app link resolvers (e.g., future Home "+" link input or Android Share Sheet). They are
 *   ignored for OS scheme registration on Desktop.
 * - **Custom schemes** (`"spotify"`, `"soundcloud"`, etc., excluding reserved `"echo"`) register
 *   OS protocol handlers on Android, Desktop (Linux `.desktop`, Windows `HKCU\Software\Classes`,
 *   macOS helper app), and iOS metadata.
 *
 * @property scheme URL scheme (normalized lowercase when matched/canonicalized, e.g., `"https"`, `"soundcloud"`).
 * @property host Optional authority host (exact like `"open.spotify.com"` or subdomain wildcard `"*.soundcloud.com"`).
 * @property pathPrefix Optional URL path prefix starting with `'/'` (e.g., `"/track/"`).
 */
@Serializable
public data class EchoLinkRule(
    public val scheme: String,
    public val host: String? = null,
    public val pathPrefix: String? = null,
) {
    public val isHttpOrHttps: Boolean
        get() = scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)

    public fun normalized(): EchoLinkRule? {
        val cleanScheme = scheme.trim().lowercase()
        if (cleanScheme.isEmpty() || cleanScheme == "echo" || !RFC3986_SCHEME_REGEX.matches(cleanScheme)) {
            return null
        }
        val cleanHost = host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (cleanHost != null && cleanHost.any {
                it.isWhitespace() || it.code < 0x20 || it == '\\' || it == '/' || it == '?' || it == '#' || it == '@'
            }
        ) {
            return null
        }
        if ((cleanScheme == "http" || cleanScheme == "https") && (cleanHost == null || cleanHost == "*")) {
            return null
        }
        val cleanPrefix = pathPrefix?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            if (raw.startsWith('/')) raw else "/$raw"
        }
        return EchoLinkRule(
            scheme = cleanScheme,
            host = cleanHost,
            pathPrefix = cleanPrefix,
        )
    }

    public fun matches(url: String): Boolean {
        val rule = normalized() ?: return false
        if ('\u0000' in url || '\r' in url || '\n' in url) return false
        val colonIdx = url.indexOf(':')
        if (colonIdx <= 0) return false
        val urlScheme = url.substring(0, colonIdx).trim().lowercase()
        if (urlScheme != rule.scheme) return false

        val afterColon = url.substring(colonIdx + 1)
        val rawAuthorityAndRest = if (afterColon.startsWith("//")) {
            afterColon.substring(2)
        } else {
            // Scheme-only URL (e.g., custom:id) or path-only
            if (rule.host != null) return false
            val rawPath = afterColon.substringBefore('?').substringBefore('#')
            val path = if (rawPath.startsWith('/')) rawPath else "/$rawPath"
            return rule.pathPrefix == null || path.startsWith(rule.pathPrefix)
        }

        val slashIdx = rawAuthorityAndRest.indexOfAny(charArrayOf('/', '\\', '?', '#'))
        if (slashIdx >= 0 && rawAuthorityAndRest[slashIdx] == '\\') return false
        val authority = if (slashIdx >= 0) rawAuthorityAndRest.substring(0, slashIdx) else rawAuthorityAndRest
        val urlHost = extractLinkRuleHost(authority) ?: return false

        val expectedHost = rule.host
        if (expectedHost != null && !matchesExpectedHost(urlHost, expectedHost)) {
            return false
        }

        val expectedPrefix = rule.pathPrefix
        if (expectedPrefix != null) {
            val rest = if (slashIdx >= 0) rawAuthorityAndRest.substring(slashIdx) else "/"
            val path = rest.substringBefore('?').substringBefore('#').ifEmpty { "/" }
            if (!path.startsWith(expectedPrefix)) return false
        }
        return true
    }

    private fun extractLinkRuleHost(authority: String): String? {
        if ('\\' in authority) return null
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.startsWith('[')) {
            val closeBracket = hostPort.indexOf(']')
            if (closeBracket <= 1) return null
            val trailing = hostPort.substring(closeBracket + 1)
            if (trailing.isNotEmpty()) {
                if (!trailing.startsWith(':')) return null
                val portPart = trailing.substring(1)
                if (portPart.isNotEmpty() && portPart.toIntOrNull() !in 1..65535) return null
            }
            return hostPort.substring(1, closeBracket).trim().lowercase()
        }
        val colon = hostPort.indexOf(':')
        val rawHost = if (colon >= 0) {
            val portPart = hostPort.substring(colon + 1)
            if (portPart.isNotEmpty() && portPart.toIntOrNull() !in 1..65535) return null
            hostPort.substring(0, colon)
        } else {
            hostPort
        }
        return rawHost.trim().lowercase()
    }

    private fun matchesExpectedHost(urlHost: String, expectedHost: String): Boolean {
        if (urlHost.isEmpty()) return false
        if (expectedHost.startsWith("*.")) {
            val suffix = expectedHost.removePrefix("*")
            return urlHost.endsWith(suffix) && urlHost.length > suffix.length
        }
        return urlHost == expectedHost
    }
}

/**
 * Canonicalizes, deduplicates, and deterministically sorts [EchoLinkRule] entries.
 */
public fun canonicalizeLinkRules(rules: Iterable<EchoLinkRule>): List<EchoLinkRule> =
    rules.mapNotNull { it.normalized() }
        .distinct()
        .sortedWith(compareBy({ it.scheme }, { it.host.orEmpty() }, { it.pathPrefix.orEmpty() }))

/**
 * Metadata (and Wasm sandbox permissions) for one extension bundled inside an Echo package archive.
 *
 * @property id Unique extension ID matching `@Extension("<id>")` and `echoExtensionRepo { extension("<id>") }`.
 * @property name User-visible extension name.
 * @property description Short description shown in Echo's extension manager.
 * @property icon Optional archive-relative icon path (e.g., `"assets/icon.png"`).
 * @property tags Search/category tags shown in extension catalogs.
 * @property permissions Host-enforced sandbox permissions for this extension ([EchoExtensionPermissions][dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions]).
 * @property adultContent Whether this extension can contain 18+ / adult content (`"no"`, `"maybe"`, or `"yes"`; defaults to [EchoAdultContent.No][dev.brahmkshatriya.echo.manifest.EchoAdultContent.No]).
 * @property links Declared URL/protocol rules ([EchoLinkRule][dev.brahmkshatriya.echo.manifest.EchoLinkRule]) supported by this extension.
 */
@Serializable
public data class EchoExtensionEntry(
    public val id: String,
    public val name: String,
    public val description: String = "",
    public val icon: String? = null,
    public val tags: List<String> = emptyList(),
    public val permissions: EchoExtensionPermissions = EchoExtensionPermissions(),
    public val adultContent: EchoAdultContent = EchoAdultContent.No,
    public val links: List<EchoLinkRule> = emptyList(),
)

/**
 * Root `manifest.json` model stored inside every Echo package archive (`.ewasm`).
 *
 * Typically, generated automatically by Echo's `generateEchoManifest` Gradle task from the project's
 * `echoExtensionRepo { ... }` DSL configuration.
 *
 * @property schemaVersion Manifest schema version (`1`).
 * @property packageId Unique reverse-DNS package identifier.
 * @property version Human-readable package version string (e.g., `"1.0.0"`).
 * @property versionCode Monotonically increasing integer version code for update comparison.
 * @property runtime Execution runtime kind ([EchoRuntimeKind.Wasm][dev.brahmkshatriya.echo.manifest.EchoRuntimeKind.Wasm]).
 * @property protocolVersion Bridge protocol version ([dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION], currently `2`).
 * @property minEchoVersion Minimum compatible Echo host version (defaults to `"0.0.1"`).
 * @property sdkVersion Echo SDK version this package was built against (if recorded).
 * @property runtimeId Optional deterministic SHA-256 fingerprint of the shared Wasm runtime pack (`runtime.tsv` + runtime `.wasm` modules) this `.ewasm` binary links against. Used by Echo to load the matching cached or cloud-hosted runtime pack across SDK updates.
 * @property authors Package authors listed in Echo's info sheet.
 * @property repoUrl Optional source repository URL.
 * @property updateUrl Optional remote update/catalog URL.
 * @property license Optional SPDX license identifier or URL.
 * @property artifacts Package binary artifacts and SHA-256 digests ([EchoArtifacts][dev.brahmkshatriya.echo.manifest.EchoArtifacts]).
 * @property extensions All extensions bundled inside this archive ([EchoExtensionEntry][dev.brahmkshatriya.echo.manifest.EchoExtensionEntry]).
 */
@Serializable
public data class EchoManifest(
    public val schemaVersion: Int = 1,
    public val packageId: String,
    public val version: String,
    public val versionCode: Int,
    public val runtime: EchoRuntimeKind = EchoRuntimeKind.Wasm,
    public val protocolVersion: Int = ECHO_BRIDGE_PROTOCOL_VERSION,
    public val minEchoVersion: String = "0.0.1",
    public val sdkVersion: String? = null,
    public val runtimeId: String? = null,
    public val authors: List<EchoAuthor> = emptyList(),
    public val repoUrl: String? = null,
    public val updateUrl: String? = null,
    public val license: String? = null,
    public val artifacts: EchoArtifacts = EchoArtifacts(),
    public val extensions: List<EchoExtensionEntry> = emptyList(),
)

/**
 * Lightweight extension entry inside a simple [EchoExtensionStore] JSON document.
 *
 * Used for store listings and update checks; the package's bundled [EchoManifest] remains the
 * source of truth once installed.
 *
 * @property id Unique extension identifier.
 * @property packageId Optional package identifier; falls back to [id] when omitted.
 * @property name Display name shown in Echo.
 * @property version Version string advertised by the store and used for store update checks.
 * @property versionCode Optional monotonically increasing integer version code.
 * @property description Short description of the extension.
 * @property runtime Optional target runtime kind (`wasm`).
 * @property icon Optional icon URL.
 * @property author Optional author or maintainer display name.
 * @property category Optional category (`"content"`, `"tracker"`, `"lyrics"`, or `"others"`).
 * @property tags Optional search/category tags.
 * @property adultContent Whether this extension can contain 18+ / adult content (`"no"`, `"maybe"`, or `"yes"`; defaults to [EchoAdultContent.No][dev.brahmkshatriya.echo.manifest.EchoAdultContent.No]).
 * @property downloadUrl Direct `.ewasm` package archive URL.
 * @property sha256 Optional hex SHA-256 digest of [downloadUrl].
 * @property repoUrl Optional source repository URL.
 * @property updateUrl Optional release/update URL fallback when [downloadUrl] is omitted.
 */
@Serializable
public data class EchoStoreExtension(
    public val id: String,
    public val packageId: String? = null,
    public val name: String,
    public val version: String,
    public val versionCode: Int? = null,
    public val description: String? = null,
    public val runtime: EchoRuntimeKind = EchoRuntimeKind.Wasm,
    public val icon: String? = null,
    public val author: String? = null,
    public val category: String? = null,
    public val tags: List<String> = emptyList(),
    public val downloadUrl: String? = null,
    public val sha256: String? = null,
    public val repoUrl: String? = null,
    public val updateUrl: String? = null,
    public val adultContent: EchoAdultContent = EchoAdultContent.No,
) {
    /** Effective package ID ([packageId] if non-blank, otherwise [id]). */
    public val resolvedPackageId: String
        get() = packageId?.trim()?.takeIf(String::isNotEmpty) ?: id
}

/**
 * Simple human-writable extension store JSON format listing installable and updatable extensions.
 *
 * @property schemaVersion Store format version (defaults to `1`).
 * @property name Human-readable display name of the store.
 * @property description Optional store description.
 * @property icon Optional store icon URL.
 * @property url Optional canonical or homepage URL of the store.
 * @property extensions Extensions published by this store.
 */
@Serializable
public data class EchoExtensionStore(
    public val schemaVersion: Int = 1,
    public val name: String = "",
    public val description: String? = null,
    public val icon: String? = null,
    public val url: String? = null,
    public val extensions: List<EchoStoreExtension> = emptyList(),
)
