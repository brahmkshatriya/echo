package dev.brahmkshatriya.echo.gradle

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject

@DisableCachingByDefault(because = "Generates manifest.json with SHA-256 digests")
abstract class GenerateEchoManifestTask : DefaultTask() {
    @get:Input
    @get:Optional
    abstract val packageId: Property<String>

    @get:Input
    @get:Optional
    abstract val packageVersion: Property<String>

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val runtimeKind: Property<String>

    @get:Input
    abstract val minEchoVersion: Property<String>

    @get:Input
    @get:Optional
    abstract val sdkVersion: Property<String>

    @get:Input
    @get:Optional
    abstract val abiVersion: Property<String>

    @get:Input
    abstract val authors: ListProperty<EchoAuthorConfig>

    @get:Input
    @get:Optional
    abstract val repoUrl: Property<String>

    @get:Input
    @get:Optional
    abstract val updateUrl: Property<String>

    @get:Input
    @get:Optional
    abstract val license: Property<String>

    @get:Input
    @get:Optional
    abstract val sharedStorage: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val sharedCredentials: Property<Boolean>

    @get:Input
    internal abstract val extensionSnapshots: ListProperty<EchoExtensionSnapshot>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val wasmFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val platformArtifactFiles: ConfigurableFileCollection

    /**
     * Native platform artifact descriptors formatted as `<platformKey>\t<archivePath>\t<sourceFilePath>`.
     */
    @get:Input
    @get:Optional
    abstract val platformArtifactSpecs: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val assetDirectories: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputManifest: RegularFileProperty

    private val json = Json {
        prettyPrint = true
    }

    @TaskAction
    fun generate() {
        val snapshots = extensionSnapshots.get()
        val issues = EchoDslValidator.collectIssues(
            packageId = packageId.orNull,
            version = packageVersion.orNull,
            versionCode = versionCode.get(),
            minEchoVersion = minEchoVersion.orNull,
            extensions = snapshots.map { EchoExtensionValidationInput(it.id, it.displayName, it.icon) },
        )
        if (issues.isNotEmpty()) {
            throw GradleException(EchoDslValidator.formatIssuesSummary(issues))
        }
        val pkgId = packageId.get().trim()
        val ver = packageVersion.get().trim()
        val code = versionCode.get()
        val minVer = minEchoVersion.get().trim()
        val runtime = runtimeKind.get()

        val assetFiles = collectAssetFiles(assetDirectories.files)
        val wasmSha = if (runtime == "wasm") {
            val wasm = wasmFile.orNull?.asFile
                ?: throw GradleException("Missing compiled extension.wasm for manifest generation")
            sha256Hex(wasm)
        } else {
            null
        }

        val platformArtifacts = collectPlatformArtifacts()

        val manifestJson = buildJsonObject {
            put("schemaVersion", 1)
            put("packageId", pkgId)
            put("version", ver)
            put("versionCode", code)
            put("runtime", runtime)
            put("protocolVersion", 1)
            put("minEchoVersion", minVer)
            put("sdkVersion", sdkVersion.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("abiVersion", abiVersion.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("authors", buildJsonArray { authors.get().forEach { add(buildAuthorJson(it)) } })
            put("repoUrl", repoUrl.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("updateUrl", updateUrl.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("license", license.orNull?.let(::JsonPrimitive) ?: JsonNull)
            if (runtime == "wasm") {
                put(
                    "sharedPermissions",
                    buildJsonObject {
                        put("storage", sharedStorage.getOrElse(false))
                        put("credentials", sharedCredentials.getOrElse(false))
                    },
                )
            }
            put("artifacts", buildArtifactsJson(wasmSha, platformArtifacts))
            put(
                "extensions",
                buildJsonArray {
                    snapshots.forEach { snapshot ->
                        add(buildExtensionJson(snapshot, runtime, assetFiles))
                    }
                },
            )
        }

        val outFile = outputManifest.get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(json.encodeToString(JsonElement.serializer(), manifestJson) + "\n")
    }

    private fun buildAuthorJson(author: EchoAuthorConfig): JsonElement = buildJsonObject {
        put("name", author.name)
        put("url", author.url?.let(::JsonPrimitive) ?: JsonNull)
    }

    private data class PlatformArtifactDigest(
        val archivePath: String,
        val sha256: String,
    )

    private fun collectPlatformArtifacts(): Map<String, PlatformArtifactDigest> {
        val specs = platformArtifactSpecs.orNull.orEmpty()
        if (specs.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, PlatformArtifactDigest>()
        for (spec in specs) {
            val parts = spec.split('\t')
            if (parts.size != 3) {
                throw GradleException("Invalid platformArtifactSpecs entry: '$spec'")
            }
            val platformKey = parts[0].trim()
            val archivePath = parts[1].trim()
            val sourceFile = File(parts[2])
            if (!sourceFile.isFile) {
                throw GradleException("Missing native platform artifact for '$platformKey': $sourceFile")
            }
            result[platformKey] = PlatformArtifactDigest(
                archivePath = archivePath,
                sha256 = sha256Hex(sourceFile),
            )
        }
        return result
    }

    private fun buildArtifactsJson(
        wasmSha: String?,
        platformArtifacts: Map<String, PlatformArtifactDigest>,
    ): JsonElement = buildJsonObject {
        val wasmArtifact: JsonElement = if (wasmSha != null) {
            buildJsonObject {
                put("path", "artifacts/extension.wasm")
                put("sha256", wasmSha)
                put("signature", JsonNull)
            }
        } else {
            JsonNull
        }
        put("wasm", wasmArtifact)
        put("platforms", buildPlatformArtifactsJson(platformArtifacts))
    }

    private fun buildPlatformArtifactsJson(
        platformArtifacts: Map<String, PlatformArtifactDigest>,
    ): JsonElement = buildJsonObject {
        for (entry in platformArtifacts.entries) {
            val digest = entry.value
            put(
                entry.key,
                buildJsonObject {
                    put("path", digest.archivePath)
                    put("sha256", digest.sha256)
                    put("signature", JsonNull)
                },
            )
        }
    }

    private fun buildExtensionJson(
        snapshot: EchoExtensionSnapshot,
        runtime: String,
        assetFiles: Map<String, File>,
    ): JsonElement {
        val manifestIcon = snapshot.icon?.let { rawIcon -> resolveIconAssetPath(rawIcon, assetFiles) }
        val normalizedLinks = normalizeLinkRules(snapshot.id, snapshot.links)
        return buildJsonObject {
            put("id", snapshot.id)
            put("name", snapshot.displayName)
            put("description", snapshot.description)
            put("icon", manifestIcon?.let(::JsonPrimitive) ?: JsonNull)
            put("tags", buildJsonArray { snapshot.tags.forEach(::add) })
            put("adultContent", snapshot.adultContent)
            if (normalizedLinks.isNotEmpty()) {
                put("links", buildJsonArray { normalizedLinks.forEach { add(buildLinkRuleJson(it)) } })
            }
            if (runtime == "wasm") {
                put("permissions", buildPermissionsJson(snapshot))
            }
        }
    }

    private fun buildLinkRuleJson(link: EchoLinkRuleConfig): JsonElement = buildJsonObject {
        put("scheme", link.scheme)
        link.host?.let { put("host", it) }
        link.pathPrefix?.let { put("pathPrefix", it) }
    }

    private fun buildPermissionsJson(snapshot: EchoExtensionSnapshot): JsonElement = buildJsonObject {
        put("http", buildJsonArray { snapshot.http.forEach(::add) })
        put("webSocket", buildJsonArray { snapshot.webSocket.forEach(::add) })
        put("tcp", buildJsonArray { snapshot.tcp.forEach(::add) })
        put("udp", buildJsonArray { snapshot.udp.forEach(::add) })
        put("storage", snapshot.storage)
        put("credentials", snapshot.credentials)
        put("webView", buildJsonArray { snapshot.webView.forEach(::add) })
        put(
            "extensions",
            buildJsonObject {
                put("enabled", snapshot.crossExtensionEnabled)
                put("ids", buildJsonArray { snapshot.crossExtensionIds.forEach(::add) })
            },
        )
    }
}

@DisableCachingByDefault(because = "Packages manifest, binary artifact, and assets into an Echo ZIP archive")
abstract class PackageEchoArchiveTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifestFile: RegularFileProperty

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val wasmFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val extraArchiveFiles: ConfigurableFileCollection

    /** Extra archive entries formatted as `<archivePath>\t<sourceFilePath>`. */
    @get:Input
    @get:Optional
    abstract val extraArchiveEntries: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val assetDirectories: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputArchive: RegularFileProperty

    @TaskAction
    fun pack() {
        val manifest = manifestFile.get().asFile
        val outArchive = outputArchive.get().asFile
        outArchive.parentFile.mkdirs()

        val assetFiles = collectAssetFiles(assetDirectories.files)
        val extraEntries = parseExtraEntries()
        ZipOutputStream(FileOutputStream(outArchive)).use { zos ->
            zos.setLevel(Deflater.BEST_COMPRESSION)
            fun putFileEntry(path: String, file: File) {
                zos.putNextEntry(ZipEntry(path).apply { time = 0L })
                file.inputStream().use { input -> input.copyTo(zos) }
                zos.closeEntry()
            }

            putFileEntry("manifest.json", manifest)
            wasmFile.orNull?.asFile?.let { wasm ->
                putFileEntry("artifacts/extension.wasm", wasm)
            }
            for (entry in extraEntries) {
                putFileEntry(entry.first, entry.second)
            }
            for ((key, value) in assetFiles.toSortedMap()) {
                putFileEntry("assets/$key", value)
            }
        }
    }

    private fun parseExtraEntries(): List<Pair<String, File>> {
        val specs = extraArchiveEntries.orNull.orEmpty()
        return specs.map { spec ->
            val parts = spec.split('\t')
            if (parts.size != 2) {
                throw GradleException("Invalid extraArchiveEntries entry: '$spec'")
            }
            val file = File(parts[1])
            if (!file.isFile) {
                throw GradleException("Missing archive payload file for '${parts[0]}': $file")
            }
            parts[0] to file
        }
    }
}

@DisableCachingByDefault(because = "Verification task printing Echo extension summary and validating DSL instantiation")
abstract class CheckEchoExtensionTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifestFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val scanReportFile: RegularFileProperty

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val echoPackage: RegularFileProperty

    @get:Optional
    @get:Classpath
    abstract val runnerClasspath: ConfigurableFileCollection

    @Suppress("NewApi")
    @TaskAction
    fun verify() {
        val manifest = Json.parseToJsonElement(manifestFile.get().asFile.readText()).jsonObject
        val packageId = manifest["packageId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val version = manifest["version"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val runtime = manifest["runtime"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val extensionIds = manifest["extensions"]?.jsonArray
            ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
            .orEmpty()
        val discovered = scanReportFile.get().asFile.readLines().filter(String::isNotBlank)

        val pkgFile = echoPackage.orNull?.asFile
        if (pkgFile != null && !runnerClasspath.isEmpty) {
            runEchoSmokeRunner(
                execOperations = execOperations,
                runnerClasspath = runnerClasspath,
                packageFile = pkgFile,
                failureLabel = "Echo extension smoke verification",
            )
        }

        println(
            "Echo extension check passed: package=$packageId version=$version " +
                "runtime=$runtime extensions=$extensionIds scanned=$discovered",
        )
    }
}

@DisableCachingByDefault(because = "Generates Echo DSL reference markdown")
abstract class GenerateEchoDocsTask : DefaultTask() {
    @get:Input
    abstract val sdkVersion: Property<String>

    @get:OutputFile
    abstract val outputDoc: RegularFileProperty

    @TaskAction
    fun generate() {
        val out = outputDoc.get().asFile
        out.parentFile.mkdirs()
        out.writeText(
            $$"""
            # Echo Compose Extension SDK ($${sdkVersion.get()}) Reference

            ## Gradle DSL (Wasm)
            ```kotlin
            plugins {
                id("dev.brahmkshatriya.echo.wasm")
            }

            echoExtensionRepo {
                packageId = "com.example.provider"
                version = "1.0.0"
                versionCode = 1
                minEchoVersion = "0.0.1"
                extension("my_ext") {
                    name = "My Extension"
                    permissions {
                        http("api.example.com")
                        webSocket("ws.example.com")
                        tcp("stream.example.com:9000")
                        udp("224.0.0.251:5353")
                        storage()
                    }
                }
            }
            ```

            ## Gradle DSL (Native, no sandbox permissions)
            ```kotlin
            plugins {
                id("dev.brahmkshatriya.echo.native")
            }

            echoExtensionRepo {
                packageId = "com.example.nativeext"
                version = "1.0.0"
                versionCode = 1
                minEchoVersion = "0.0.1"
                extension("my_ext") {
                    name = "My Native Extension"
                }
            }
            ```

            ## Extension Declaration
            ```kotlin
            @Extension("my_ext")
            val myExt = extension {
                val hq by settings.switch("hq", "High Quality", default = true)
                home {
                    feed {
                        page { _, _ -> emptyList<StandardFeedItem>().toFeedPage() }
                    }
                }
                search {
                    feed { q ->
                        page { _, _ -> emptyList<StandardFeedItem>().toFeedPage() }
                    }
                }
                tracks {
                    load { it }
                    stream { track, _ -> "https://cdn.example/${track.id}".toStreamMedia() }
                }
            }
            ```

            ## Ktor WebSockets, TCP & UDP
            Wasm extensions link against Ktor (`ktor-client-wasi` and `ktor-network`) provided by the Echo host runtime:
            ```kotlin
            // WebSockets (add ktor-websockets dependency and permissions { webSocket("ws.example.com") })
            val wsClient = http.config { install(WebSockets) }
            onStop { wsClient.close() }
            wsClient.webSocket("wss://ws.example.com/events") {
                send("ping")
            }

            // TCP / UDP (requires permissions { tcp(...); udp(...) }; throws UnsupportedOperationException on Web/wasmJs)
            val selector = SelectorManager(Dispatchers.Default)
            val tcp = aSocket(selector).tcp().connect("stream.example.com", 9000)
            val udp = aSocket(selector).udp().bind(InetSocketAddress("0.0.0.0", 0))
            ```

            ## Push Events & Streaming
            Echo automatically invalidates the affected playlist and/or Library after direct `playlist.editing`
            mutations (`create`, `delete`, `editMetadata`, `addTracks`, `removeTracks`, `moveTrack`, `editCover`,
            `editPrivacy`). Emit `ExtensionEvent.FeedInvalidated` via `events.emit(...)` (or yield it from
            `eventStream { ... }`) for indirect side effects (like liking a track updating a virtual Liked Songs
            playlist), custom actions, or background/remote changes:
            - `Scope.All`: invalidates and reloads all feeds and open media pages (`feedId` ignored)
            - `Scope.Home`: invalidates and reloads Home (`feedId` ignored)
            - `Scope.Library`: invalidates and reloads Library (`feedId` ignored)
            - `Scope.Playlist`: invalidates and reloads an open playlist page (`feedId` = playlist ID, or `null` for all playlists)
            - `Scope.Dynamic`: invalidates and reloads an open dynamic `FeedRef` page (`feedId` = `FeedRef.id`, or `null` for all dynamic feeds)

            ```kotlin
            // Inline push events from any handler (mutating playlists, likes, settings, background sync)
            events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All))
            events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
            events.emit(
                ExtensionEvent.FeedInvalidated(
                    scope = ExtensionEvent.FeedInvalidated.Scope.Playlist,
                    feedId = playlist.id,
                ),
            )
            events.emit(
                ExtensionEvent.FeedInvalidated(
                    scope = ExtensionEvent.FeedInvalidated.Scope.Dynamic,
                    feedId = "feed:featured",
                ),
            )

            // Other push events: AuthStateChanged, Progress, LiveMetadata, Custom
            events.emit(ExtensionEvent.AuthStateChanged(requiresReauth = true, message = "Session expired"))

            // Pull-driven streaming event source collected automatically by the host while loaded
            eventStream {
                object : ExtensionEventReader {
                    override suspend fun next(): ExtensionEvent? = null
                }
            }
            ```
            """.trimIndent() + "\n",
        )
    }
}

internal fun collectAssetFiles(roots: Set<File>): Map<String, File> {
    val result = linkedMapOf<String, File>()
    for (root in roots.sortedBy(File::getAbsolutePath)) {
        if (!root.exists()) continue
        root.walkTopDown()
            .filter(File::isFile)
            .sortedBy(File::getAbsolutePath)
            .forEach { file ->
                val rel = file.relativeTo(root).invariantSeparatorsPath
                result.putIfAbsent(rel, file)
            }
    }
    return result
}

internal fun resolveIconAssetPath(rawIcon: String, assets: Map<String, File>): String {
    val clean = rawIcon.trim().removePrefix("assets/").trimStart('/')
    if (clean in assets) return "assets/$clean"
    throw GradleException(
        "Extension icon asset '$rawIcon' was not found in src/commonMain/resources or assets/. " +
            "Available assets: ${assets.keys.sorted()}",
    )
}

internal fun resolvePackageBaseName(
    packageId: String?,
    extensionIds: List<String>,
    fallbackName: String,
): String =
    extensionIds.singleOrNull()?.takeIf(String::isNotBlank)
        ?: packageId?.takeIf(String::isNotBlank)
        ?: fallbackName

private val schemePattern = Regex("^[a-z][a-z0-9+.-]*$")

internal fun normalizeLinkRules(
    extensionId: String,
    rawRules: List<EchoLinkRuleConfig>,
): List<EchoLinkRuleConfig> {
    if (rawRules.isEmpty()) return emptyList()
    return rawRules.map { rule ->
        val scheme = rule.scheme.trim().lowercase()
        if (!schemePattern.matches(scheme)) {
            throw GradleException(
                "Invalid link scheme '${rule.scheme}' for extension '$extensionId'. " +
                    "Schemes must match [a-z][a-z0-9+.-]*.",
            )
        }
        if (scheme == "echo") {
            throw GradleException(
                "Extension '$extensionId' cannot declare reserved scheme 'echo' inside links { ... }.",
            )
        }
        val host = rule.host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if ((scheme == "http" || scheme == "https") && (host == null || host == "*")) {
            throw GradleException(
                "Link rule for '$scheme' in extension '$extensionId' must specify a concrete host or '*.domain' (not empty or '*').",
            )
        }
        val pathPrefix = rule.pathPrefix?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            if (raw.startsWith('/')) raw else "/$raw"
        }
        EchoLinkRuleConfig(scheme = scheme, host = host, pathPrefix = pathPrefix)
    }.distinct()
}
