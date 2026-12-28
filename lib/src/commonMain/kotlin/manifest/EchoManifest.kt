package dev.brahmkshatriya.echo.manifest

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val RFC3986_SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,63}$")

/**
 * Validates that a package or extension identifier is non-blank and safe for storage namespaces,
 * credential vault scopes, and file paths.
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

    /** Native platform package compiled against Echo's exact SDK/Compose ABI (`.edll`, `.eso`, `.edylib`, `.edex`, `.eapk`, `.emjs`). */
    @SerialName("native")
    Native,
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
 * Package archive container format encoding the target runtime/platform in its file extension.
 *
 * Every format uses a standard ZIP container containing `manifest.json`, `assets/`, and
 * `artifacts/...`:
 * - [Wasm][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.Wasm] -> `.ewasm`
 * - [Windows][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.Windows] -> `.edll`
 * - [Linux][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.Linux] -> `.eso`
 * - [MacOS][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.MacOS] -> `.edylib`
 * - [AndroidDex][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.AndroidDex] -> `.edex`
 * - [AndroidApk][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.AndroidApk] -> `.eapk` (Android archive bundling Android resources)
 * - [Web][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.Web] -> `.emjs`
 *
 * Archive filenames follow `<id>-<version>.<ext>` where `<id>` is the single declared extension ID
 * for single-extension packages or `packageId` for multi-extension packages.
 */
@Serializable
public enum class EchoPackageFormat(
    public val fileExtension: String,
    public val runtime: EchoRuntimeKind,
) {
    /** Cross-platform sandboxed Kotlin/Wasm-WASI package archive (`.ewasm`). */
    @SerialName("ewasm")
    Wasm("ewasm", EchoRuntimeKind.Wasm),

    /** Native Windows x64 package archive (`.edll`). */
    @SerialName("edll")
    Windows("edll", EchoRuntimeKind.Native),

    /** Native Linux package archive (`.eso`). */
    @SerialName("eso")
    Linux("eso", EchoRuntimeKind.Native),

    /** Native macOS package archive (`.edylib`). */
    @SerialName("edylib")
    MacOS("edylib", EchoRuntimeKind.Native),

    /** Native Android DEX-only package archive (`.edex`). */
    @SerialName("edex")
    AndroidDex("edex", EchoRuntimeKind.Native),

    /** Native Android package archive with bundled Android resources (`.eapk`). */
    @SerialName("eapk")
    AndroidApk("eapk", EchoRuntimeKind.Native),

    /** Native Web (`wasmJs`) package archive (`.emjs`). */
    @SerialName("emjs")
    Web("emjs", EchoRuntimeKind.Native);

    /** Dotted file extension including the leading dot (e.g., `".ewasm"`). */
    public val dotExtension: String
        get() = ".$fileExtension"

    public companion object {
        /** All recognized Echo package archive file extensions without leading dots. */
        public val allFileExtensions: Set<String> = entries.mapTo(linkedSetOf()) { it.fileExtension }

        /** Matches [fileName]'s dotted file extension (e.g., `"myext-1.0.0.ewasm"` or `".ewasm"`) to its [EchoPackageFormat][dev.brahmkshatriya.echo.manifest.EchoPackageFormat], or `null` if unknown. */
        public fun fromFileName(fileName: String): EchoPackageFormat? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return null
            return entries.firstOrNull { it.fileExtension == ext }
        }

        /**
         * Resolves the native [EchoPackageFormat][dev.brahmkshatriya.echo.manifest.EchoPackageFormat] for a target identifier (e.g., `"windows"`,
         * `"mingwX64"`, `"linux"`, `"linuxX64"`, `"macos"`, `"macosArm64"`, `"android"`, `"web"`,
         * `"wasmJs"`), selecting [AndroidApk][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.AndroidApk] over [AndroidDex][dev.brahmkshatriya.echo.manifest.EchoPackageFormat.AndroidDex] for `"android"` when
         * [hasAndroidResources] is `true`.
         */
        public fun forNativeTarget(
            target: String,
            hasAndroidResources: Boolean = false,
        ): EchoPackageFormat? = when (target.trim().lowercase()) {
            "windows", "mingwx64", "win64", "edll", "dll" -> Windows
            "linux", "linuxx64", "linuxarm64", "eso", "so" -> Linux
            "macos", "macosarm64", "macosx64", "darwin", "edylib", "dylib" -> MacOS
            "android-apk", "eapk", "apk" -> AndroidApk
            "android-dex", "edex", "dex" -> AndroidDex
            "android" -> if (hasAndroidResources) AndroidApk else AndroidDex
            "web", "wasmjs", "wasm-js", "js", "emjs", "mjs" -> Web
            else -> null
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
            format: EchoPackageFormat,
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
 * Shared storage/credential namespace opt-in across all Wasm extensions bundled in the same
 * package (unused by native extensions).
 *
 * @property storage When `true`, enables shared package-wide storage (`packageStorage`).
 * @property credentials When `true`, enables shared package-wide credentials (`packageCredentials`).
 */
@Serializable
public data class EchoSharedPermissions(
    public val storage: Boolean = false,
    public val credentials: Boolean = false,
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
 * Binary artifact locations referenced from [EchoManifest.artifacts][dev.brahmkshatriya.echo.manifest.EchoManifest.artifacts].
 *
 * @property wasm Primary Wasm module artifact when `runtime == EchoRuntimeKind.Wasm`.
 * @property platforms Per-target native binary artifacts keyed by platform ID when `runtime == EchoRuntimeKind.Native`.
 */
@Serializable
public data class EchoArtifacts(
    public val wasm: EchoArtifactEntry? = null,
    public val platforms: Map<String, EchoArtifactEntry> = emptyMap(),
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
 * Sandbox capability permissions enforced host-side for a single declared Wasm extension
 * (native extensions do not declare or enforce sandbox permissions).
 *
 * Normally generated automatically by `dev.brahmkshatriya.echo.wasm` from `permissions { ... }`.
 *
 * @property http Allowed HTTP/HTTPS host patterns (exact hosts, wildcard subdomains like `"*.cdn.example.com"`, or `"*"`).
 * @property storage Whether access to `EchoStorage` is permitted.
 * @property credentials Whether access to `EchoCredentials` is permitted.
 * @property webView Allowed WebView host patterns.
 * @property extensions Cross-extension communication policy ([EchoCrossExtensionPermission][dev.brahmkshatriya.echo.manifest.EchoCrossExtensionPermission]).
 * @property webSocket Allowed WebSocket (`ws://`/`wss://`) host patterns (exact hosts, `"*.domain"`, or `"*"`).
 * @property tcp Allowed raw TCP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"host:8000-8999"`, `"*:port"`, or `"*"`).
 * @property udp Allowed raw UDP endpoint patterns (`"host:port"`, `"host:*"`, `"*.domain:port"`, `"host:5000-5999"`, `"*:port"`, or `"*"`).
 */
@Serializable
public data class EchoExtensionPermissions(
    public val http: List<String> = emptyList(),
    public val storage: Boolean = false,
    public val credentials: Boolean = false,
    public val webView: List<String> = emptyList(),
    public val extensions: EchoCrossExtensionPermission = EchoCrossExtensionPermission(),
    public val webSocket: List<String> = emptyList(),
    public val tcp: List<String> = emptyList(),
    public val udp: List<String> = emptyList(),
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
 * @property permissions Host-enforced sandbox permissions for Wasm extensions ([EchoExtensionPermissions][dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions]); unused by native extensions.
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
 * Root `manifest.json` model stored inside every Echo package archive (`.ewasm`, `.edll`, `.eso`,
 * `.edylib`, `.edex`, `.eapk`, or `.emjs`).
 *
 * Typically, generated automatically by Echo's `generateEchoManifest` Gradle task from the project's
 * `echoExtensionRepo { ... }` DSL configuration.
 *
 * @property schemaVersion Manifest schema version (`1`).
 * @property packageId Unique reverse-DNS package identifier.
 * @property version Human-readable package version string (e.g., `"1.0.0"`).
 * @property versionCode Monotonically increasing integer version code for update comparison.
 * @property runtime Execution runtime kind ([EchoRuntimeKind][dev.brahmkshatriya.echo.manifest.EchoRuntimeKind]).
 * @property protocolVersion Bridge protocol version ([dev.brahmkshatriya.echo.protocol.ECHO_BRIDGE_PROTOCOL_VERSION], currently `1`).
 * @property minEchoVersion Minimum compatible Echo host version (defaults to `"0.0.1"`).
 * @property sdkVersion Echo SDK version this package was built against (if recorded).
 * @property abiVersion Optional native ABI stamp (required when `runtime == EchoRuntimeKind.Native`).
 * @property authors Package authors listed in Echo's info sheet.
 * @property repoUrl Optional source repository URL.
 * @property updateUrl Optional remote update/catalog URL.
 * @property license Optional SPDX license identifier or URL.
 * @property sharedPermissions Package-wide shared storage/credentials policy for Wasm extensions ([EchoSharedPermissions][dev.brahmkshatriya.echo.manifest.EchoSharedPermissions]); unused by native extensions.
 * @property artifacts Package binary artifacts and SHA-256 digests ([EchoArtifacts][dev.brahmkshatriya.echo.manifest.EchoArtifacts]).
 * @property extensions All extensions bundled inside this archive ([EchoExtensionEntry][dev.brahmkshatriya.echo.manifest.EchoExtensionEntry]).
 */
@Serializable
public data class EchoManifest(
    public val schemaVersion: Int = 1,
    public val packageId: String,
    public val version: String,
    public val versionCode: Int,
    public val runtime: EchoRuntimeKind,
    public val protocolVersion: Int = 1,
    public val minEchoVersion: String = "0.0.1",
    public val sdkVersion: String? = null,
    public val abiVersion: String? = null,
    public val authors: List<EchoAuthor> = emptyList(),
    public val repoUrl: String? = null,
    public val updateUrl: String? = null,
    public val license: String? = null,
    public val sharedPermissions: EchoSharedPermissions = EchoSharedPermissions(),
    public val artifacts: EchoArtifacts = EchoArtifacts(),
    public val extensions: List<EchoExtensionEntry> = emptyList(),
)

/**
 * Platform-specific archive download descriptor used inside an [EchoCatalogPackage][dev.brahmkshatriya.echo.manifest.EchoCatalogPackage].
 *
 * @property url Download URL for the native package archive (`.edll`, `.eso`, `.edylib`, `.edex`, `.eapk`, or `.emjs`).
 * @property sha256 Hex SHA-256 checksum verified prior to installation.
 * @property signature Optional cryptographic signature.
 */
@Serializable
public data class EchoCatalogDownload(
    public val url: String,
    public val sha256: String,
    public val signature: String? = null,
)

/**
 * Single repository catalog entry describing an installable Echo package (`.ewasm` or native `.edll`/`.eso`/`.edylib`/`.edex`/`.eapk`/`.emjs`).
 *
 * @property packageId Reverse-DNS package identifier matching [EchoManifest.packageId][dev.brahmkshatriya.echo.manifest.EchoManifest.packageId].
 * @property runtime Execution tier of the package.
 * @property version Display version string.
 * @property versionCode Integer version used for update checks.
 * @property abiVersion Native ABI stamp when [runtime][dev.brahmkshatriya.echo.manifest.EchoCatalogPackage.runtime] is [EchoRuntimeKind.Native][dev.brahmkshatriya.echo.manifest.EchoRuntimeKind.Native].
 * @property downloadUrl Primary download URL (for universal `.ewasm` archives).
 * @property sha256 Hex SHA-256 digest of [downloadUrl][dev.brahmkshatriya.echo.manifest.EchoCatalogPackage.downloadUrl].
 * @property downloads Optional platform-keyed download entries for native multi-target packages.
 * @property manifest Full embedded [EchoManifest][dev.brahmkshatriya.echo.manifest.EchoManifest] preview for catalog listings.
 */
@Serializable
public data class EchoCatalogPackage(
    public val packageId: String,
    public val runtime: EchoRuntimeKind,
    public val version: String,
    public val versionCode: Int,
    public val abiVersion: String? = null,
    public val downloadUrl: String? = null,
    public val sha256: String? = null,
    public val downloads: Map<String, EchoCatalogDownload> = emptyMap(),
    public val manifest: EchoManifest,
)

/**
 * Extension repository catalog (`catalog.json`) listing installable Echo extension packages.
 *
 * @property schemaVersion Catalog schema version (`1`).
 * @property name Human-readable repository display name.
 * @property packages Packages offered by this repository.
 */
@Serializable
public data class EchoCatalog(
    public val schemaVersion: Int = 1,
    public val name: String,
    public val packages: List<EchoCatalogPackage> = emptyList(),
)

/**
 * Lightweight extension entry inside a simple [EchoExtensionStore] JSON document.
 *
 * Unlike [EchoCatalogPackage], this format does not require embedding a full [EchoManifest] so
 * community extension stores can be authored and updated by hand or CI using a minimal JSON schema.
 *
 * @property id Unique extension identifier.
 * @property packageId Optional package identifier; falls back to [id] when omitted.
 * @property name Display name shown in Echo.
 * @property version Version string advertised by the store and used for store update checks.
 * @property versionCode Optional monotonically increasing integer version code.
 * @property description Short description of the extension.
 * @property runtime Optional target runtime kind (`wasm` when omitted).
 * @property abiVersion Optional native ABI stamp when [runtime] is [EchoRuntimeKind.Native].
 * @property icon Optional icon URL.
 * @property author Optional author or maintainer display name.
 * @property category Optional category (`"content"`, `"tracker"`, `"lyrics"`, or `"others"`).
 * @property tags Optional search/category tags.
 * @property adultContent Whether this extension can contain 18+ / adult content (`"no"`, `"maybe"`, or `"yes"`; defaults to [EchoAdultContent.No][dev.brahmkshatriya.echo.manifest.EchoAdultContent.No]).
 * @property downloadUrl Direct package archive URL (e.g., `.ewasm` or platform archive).
 * @property downloads Optional platform-keyed package download URLs (e.g., `"linux"`, `"android"`).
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
    public val abiVersion: String? = null,
    public val icon: String? = null,
    public val author: String? = null,
    public val category: String? = null,
    public val tags: List<String> = emptyList(),
    public val downloadUrl: String? = null,
    public val downloads: Map<String, String> = emptyMap(),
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
