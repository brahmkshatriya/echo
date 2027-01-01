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
import com.github.luben.zstd.Zstd
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipFile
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
    internal abstract val extensionSnapshots: ListProperty<EchoExtensionSnapshot>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val wasmFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val driverArtifactFiles: ConfigurableFileCollection

    @get:Input
    @get:Optional
    abstract val driverSpecs: ListProperty<EchoDriverSpec>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val assetDirectories: ConfigurableFileCollection

    @get:Classpath
    @get:Optional
    abstract val runtimeClasspath: ConfigurableFileCollection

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
        val wasm = wasmFile.orNull?.asFile
            ?: throw GradleException("Missing compiled extension.wasm for manifest generation")
        val wasmSha = sha256Hex(wasm)
        val runtimeId = resolveRuntimeIdFromClasspath(runtimeClasspath.files)
        val driverArtifacts = collectDriverArtifacts()

        val manifestJson = buildJsonObject {
            put("schemaVersion", 1)
            put("packageId", pkgId)
            put("version", ver)
            put("versionCode", code)
            put("runtime", runtime)
            put("protocolVersion", 2)
            put("minEchoVersion", minVer)
            put("sdkVersion", sdkVersion.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("runtimeId", runtimeId?.let(::JsonPrimitive) ?: JsonNull)
            put("authors", buildJsonArray { authors.get().forEach { add(buildAuthorJson(it)) } })
            put("repoUrl", repoUrl.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("updateUrl", updateUrl.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("license", license.orNull?.let(::JsonPrimitive) ?: JsonNull)
            put("artifacts", buildArtifactsJson(wasmSha, driverArtifacts))
            put(
                "extensions",
                buildJsonArray {
                    snapshots.forEach { snapshot ->
                        add(buildExtensionJson(snapshot, assetFiles))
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

    private data class DriverArtifactDigest(
        val kind: String,
        val archivePath: String,
        val sha256: String,
        val entryClass: String?,
        val args: List<String>,
        val extraFiles: Map<String, String>,
    )

    private fun collectDriverArtifacts(): Map<String, DriverArtifactDigest> {
        val specs = driverSpecs.orNull.orEmpty()
        if (specs.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, DriverArtifactDigest>()
        for (spec in specs) {
            val sourceFile = File(spec.sourcePath)
            if (!sourceFile.isFile) {
                throw GradleException("Missing driver artifact for '${spec.platform}': $sourceFile")
            }
            val extraHashes = linkedMapOf<String, String>()
            for ((archiveRel, extraSrc) in spec.extraFiles.toSortedMap()) {
                val extraFile = File(extraSrc)
                if (!extraFile.isFile) {
                    throw GradleException("Missing extra driver file for '${spec.platform}': $extraFile")
                }
                extraHashes[archiveRel] = sha256Hex(extraFile)
            }
            result[spec.platform] = DriverArtifactDigest(
                kind = spec.kind,
                archivePath = spec.archivePath,
                sha256 = sha256Hex(sourceFile),
                entryClass = spec.entryClass,
                args = spec.args,
                extraFiles = extraHashes,
            )
        }
        return result
    }

    private fun buildArtifactsJson(
        wasmSha: String,
        driverArtifacts: Map<String, DriverArtifactDigest>,
    ): JsonElement = buildJsonObject {
        put(
            "wasm",
            buildJsonObject {
                put("path", "artifacts/extension.wasm")
                put("sha256", wasmSha)
                put("signature", JsonNull)
            },
        )
        if (driverArtifacts.isNotEmpty()) {
            put("drivers", buildDriverArtifactsJson(driverArtifacts))
        }
    }

    private fun buildDriverArtifactsJson(
        driverArtifacts: Map<String, DriverArtifactDigest>,
    ): JsonElement = buildJsonObject {
        for (entry in driverArtifacts.entries.sortedBy { it.key }) {
            put(entry.key, buildSingleDriverArtifactJson(entry.value))
        }
    }

    private fun buildSingleDriverArtifactJson(digest: DriverArtifactDigest): JsonElement = buildJsonObject {
        put("kind", digest.kind)
        put("path", digest.archivePath)
        put("sha256", digest.sha256)
        digest.entryClass?.let { put("entryClass", it) }
        if (digest.args.isNotEmpty()) {
            put("args", buildJsonArray { digest.args.forEach(::add) })
        }
        if (digest.extraFiles.isNotEmpty()) {
            put(
                "extraFiles",
                buildJsonObject {
                    for (extra in digest.extraFiles.entries) {
                        put(extra.key, extra.value)
                    }
                },
            )
        }
        put("signature", JsonNull)
    }

    private fun buildExtensionJson(
        snapshot: EchoExtensionSnapshot,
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
            put("permissions", buildPermissionsJson(snapshot))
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
        put("webView", buildJsonArray { snapshot.webView.forEach(::add) })
        put(
            "extensions",
            buildJsonObject {
                put("enabled", snapshot.crossExtensionEnabled)
                put("ids", buildJsonArray { snapshot.crossExtensionIds.forEach(::add) })
            },
        )
        if (snapshot.nativeDriver) {
            put("nativeDriver", true)
        }
        if (snapshot.files) {
            put("files", true)
        }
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
        FileOutputStream(outArchive).use { fos ->
            val zip = DeterministicEchoZipWriter(fos)
            zip.writeEntry("manifest.json", manifest.readBytes(), allowZstd = false)
            wasmFile.orNull?.asFile?.let { wasm ->
                zip.writeEntry("artifacts/extension.wasm", wasm.readBytes(), allowZstd = true)
            }
            for (entry in extraEntries) {
                zip.writeEntry(entry.first, entry.second.readBytes(), allowZstd = true)
            }
            for ((key, value) in assetFiles.toSortedMap()) {
                zip.writeEntry("assets/$key", value.readBytes(), allowZstd = true)
            }
            zip.finish()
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
                id("dev.brahmkshatriya.echo.wasm") version "$${sdkVersion.get()}"
            }

            echoExtensionRepo {
                packageId = "com.example.provider"
                version = "1.0.0"
                versionCode = 1
                minEchoVersion = "0.1.0"
                extension("my_ext") {
                    name = "My Extension"
                    permissions {
                        http("api.example.com")
                        webSocket("ws.example.com")
                        tcp("stream.example.com:9000")
                        udp("224.0.0.251:5353")
                    }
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
                        page { _, _ -> emptyList<FeedItem>().toFeedPage() }
                    }
                }
                search {
                    feed { q ->
                        page { _, _ ->
                            val song = track("t-1", q)
                            listOf(song).toMediaFeedPage()
                        }
                    }
                }
                tracks {
                    load { it }
                    stream { track, _ -> "https://cdn.example/${track.id}".toStreamMedia() }
                }
            }
            ```

            ## Conditional Settings Visibility (`visibleWhen`)
            Every `SettingsScope` control (`switch`, `text`, `slider`, `choice`, `multiChoice`,
            `extensionPicker`, `action`, `category`, `custom`, `page`) accepts `visibleWhen: SettingCondition?`,
            or wrap multiple rows in `visibleWhen(condition) { ... }` without adding a category header.
            Evaluated live on the host without waking hibernated Wasm extensions:
            ```kotlin
            val mode by settings.choice("proxy_mode", "Proxy", listOf(ChoiceOption("none", "None"), ChoiceOption("custom", "Custom")), default = "none")
            settings.visibleWhen(mode.isEqualTo("custom")) {
                val host by text("proxy_host", "Host")
                val port by slider("proxy_port", "Port", range = 1..65535, default = 8080)
                val auth by switch("proxy_auth", "Use Auth")
                val pass by text("proxy_pass", "Password", secret = true, visibleWhen = auth.isTrue() and host.isNotBlank())
                listOf(host, port, auth, pass)
            }
            ```

            ## Unified Feed Sections, Cards & Categories
            `FeedItem.Section` holds `List<FeedCard>` (`FeedItem.Media` and/or `FeedItem.Category`) with
            `SectionLayout` (`Horizontal(rows = 1..4)`, `Grid`, `Vertical`), `MediaCardStyle` (`Auto`, `Row`,
            `Square`, `Tile`, `Portrait`, `Wide`, `Rich`), `CategoryStyle` (`Auto`, `Chip`, `Tile`, `Card`,
            `Poster`), `CardColor` (`None`, `Auto`, `Custom("#RRGGBB")`), and `CategoryImage` (`Start`,
            `Angled`, `Cover`):
            ```kotlin
            val shelf = section("featured", "Featured") {
                layout = SectionLayout.Horizontal(rows = 1)
                numbered = false
                card(album, loadTracks = true) // carded MediaList with lazy paged inline tracks
                category(
                    id = "chill",
                    title = "Chill",
                    image = CategoryImage.Cover("https://cdn.example/chill.jpg".toImageSource()),
                    backgroundColor = CardColor.Auto,
                    feed = FeedRef("mood:chill", "Chill"),
                )
            }
            ```

            ## Host-Backed Image Re-encoding (`imageProcessor`)
            Always available without extra permissions (up to 16 MiB, 16,384 px per side, 33.5 MP; proportional
            downscaling only):
            ```kotlin
            val thumb = imageProcessor.reencode(
                bytes = rawBytes,
                format = ImageFormat.Jpeg, // Jpeg, Png, or Webp
                quality = 80,
                maxWidth = 512,
                maxHeight = 512,
            )
            val cover = thumb.toImageSource()
            ```

            ## Custom Player Backgrounds (`background`) & Tracker `isLoaded`
            - Register `background { scope = BackgroundScope.OwnExtension /* or AllExtensions */; forTrack { track, extId -> ... }; load { bg -> ... } }`
              returning `PlayerBackground` items with `BackgroundMedia.Video`, `BackgroundMedia.Image`, or
              `BackgroundMedia.Shader(sksl)` (auto-bound uniforms: `uResolution`, `uTime`, `uBeat`, `uEnergy`,
              `uTilt`, `uIsDark`, `uColorPrimary`/`Secondary`/`Tertiary`/`Surface`, `uArtwork`, `uArtworkSize`,
              `uArtworkMix`). Configure default overlays via `showAbstractShapes` and `showKineticLyrics`
              (also available on `StreamMedia.BackgroundVideo`).
            - In `tracker { onTrackChanged / onPlayingChanged }`, `TrackPlaybackDetails.isLoaded` is `false`
              while playback starts from partial metadata and flips to `true` once `tracks { load { ... } }`
              completes.

            ## Date & Time (`kotlinx-datetime`)
            Wasm extensions have `kotlinx-datetime` (including IANA time zone data via `kotlinx-datetime-zoneinfo`)
            provided out of the box by the Echo host runtime:
            ```kotlin
            val now = kotlin.time.Clock.System.now()
            val nyDate = now.toLocalDateTime(TimeZoneContext.System.get("America/New_York")).date
            val parsed = LocalDate.parse("2026-12-30")
            ```

            ## Custom Dependencies
            Any additional Kotlin Multiplatform (`wasmWasi`) dependencies added to `commonMain` or `wasmWasiMain`
            `implementation(...)` are automatically bundled into `extension.wasm` inside your `.ewasm` package,
            while shared Echo host runtime libraries stay dynamically linked.

            ## HTTP, Redirects, Timeouts, Proxies & Streaming
            `http` is a host-managed Ktor `HttpClient` (`expectSuccess = false`, host-enforced redirects and
            `permissions { http(...) }`).
            - **Disable redirects:** `val noRedirect = http.config { followRedirects = false }` (close in `onStop`).
            - **Per-request timeouts:** `val timed = http.config { install(HttpTimeout) { requestTimeoutMillis = 15_000 } }`
              (`HttpTimeout.INFINITE_TIMEOUT_MS` is preserved for streaming requests).
            - **Large responses & uploads:** Bodies up to 1 MiB transfer inline; larger responses,
              chunked streams, and SSE (`text/event-stream` / NDJSON) stream incrementally without
              waiting for 1 MiB, and uploads over 1 MiB stream in chunks up to 128 MiB.
            - **Custom proxy:** Create a dedicated `HttpClient { engine { proxy = ProxyBuilder.http(Url("...")) } }`
              (close in `onStop`). For proxied audio/video playback, pass `proxyUrl` on `StreamMedia.Http` / `toStreamMedia`.

            ## Ktor WebSockets, TCP & UDP
            Wasm extensions link against Ktor (`ktor-client-wasi` with cooperative non-blocking `WebSockets`,
            plus `ktor-network`) provided by the Echo host runtime (no extra dependency required). WebSocket
            sessions run concurrently alongside HTTP calls without blocking the guest VM and are decoupled from
            host HTTP timeouts:
            ```kotlin
            // WebSockets (requires permissions { webSocket("ws.example.com") })
            val wsClient = http.config { install(WebSockets) }
            onStop { wsClient.close() }
            // Inside any suspend handler:
            // wsClient.webSocket("wss://ws.example.com/events") { send("ping") }

            // TCP / UDP (requires permissions { tcp(...); udp(...) }; throws UnsupportedOperationException on Web/wasmJs)
            // val selector = SelectorManager(Dispatchers.Default)
            // val tcp = aSocket(selector).tcp().connect("stream.example.com", 9000)
            // val udp = aSocket(selector).udp().bind(InetSocketAddress("0.0.0.0", 0))
            ```

            ## Parallel Workers, Hibernation & Runtime Limits
            - **Parallel workers:** Set `workers = 2..4` inside `extension { ... }` to let Echo run
              independent read/feed/search/image calls across multiple isolated Wasm VMs in parallel.
              `resolveStream` prefers secondary workers so primary worker `0` stays responsive during
              sustained `StreamMedia.Raw` reads, and setting writes broadcast asynchronously across siblings.
              Persist shared state via `storage`, `accounts`, or `settings` rather than mutable singletons.
            - **Idle hibernation:** Echo hibernates idle workers (45 s foreground, 8 s player, 5 s background)
              unless `backgroundEvents` is registered. Hibernation also closes any launched native driver
              (relaunched lazily on the next `driver.call(...)`). `onStart` runs on every cold start and
              hibernation wake. `settings.onChange` automatically wakes hibernated extensions, and
              `onSelected` replays on wake while selected.
            - **Runtime ceilings:** 128 MiB linear memory per VM on native targets (64 MiB default on Web);
              45 s per-invocation CPU timeout (paused during host HTTP and streaming chunks, WebSocket/TCP/UDP,
              WebView, native driver, `EchoFiles`, `EchoImageProcessor`, and interactive UI waits;
              `backgroundEvents` uses unbounded wait between events); 3.5 s `onStop` timeout; 16 MiB CBOR
              frame limit for non-streaming RPC payloads; 256 concurrent `SeekableByteStream` handles; 56
              concurrent guest async host-call slots (64 host HTTP slots on native and Web; excess calls
              queue cleanly).
            - **Cross-extension IPC:** `extensions.get(id)` exposes read-only feed, media, radio, lyrics,
              background, `shareUrl`, `resolveLink`, `loadImage`, and user-state check methods enforced by a
              host allowlist (up to 3 hops, cycle-protected).
            - **Versioned runtimes (`runtimeId`):** Each `.ewasm` records `runtimeId` in `manifest.json`. Echo
              bundles the latest runtime, keeps previously used runtimes in local storage across app updates,
              and downloads older runtimes on demand via jsDelivr / GitHub (`brahmkshatriya/echo` `runtime` branch).

            ## Third-Party Native Drivers (Desktop, Android, Web)
            Extensions can bundle platform native drivers via `echoExtensionRepo { drivers { ... } }` together
            with `permissions { nativeDriver() }`:
            - `desktopProcess(platform, executable, ...)`: executable speaking 4-byte length-prefixed CBOR over
              loopback TCP (`--port`, `--parent-pid`, and `ECHO_DRIVER_TOKEN` env var).
            - `androidDex(file = ..., entryClass = ...)`: R8-shrunk DEX `.jar` implementing
              `dev.brahmkshatriya.echo.host.EchoAndroidDriver` (optional `attachVideoTextureView` /
              `attachVideoSurface`; built with `registerEchoAndroidDriverDexTask` for KMP Android or
              `com.android.library` modules; `.so` files in `extraFiles` are staged on the native library
              search path and `DexClassLoader` instances are cached across hibernation cycles).
            - `webJs(file = ...)`: ES module `.mjs` exporting `call(method, arg)` and optional `close()`
              (`extraFiles` are not staged on Web; return plain strings, JSON-serializable objects, or CBOR
              `Uint8Array` when preserving whole-number floats).
            - iOS does not support third-party native drivers; check `driver.isAvailable` before calling.

            ## Push Events & Streaming
            Echo automatically invalidates the affected playlist and/or Library after direct `playlist.editing`
            mutations (`create`, `delete`, `editMetadata`, `addTracks`, `removeTracks`, `moveTrack`, `editCover`,
            `editPrivacy`). Emit `ExtensionEvent.FeedInvalidated` via `events.emit(...)` (or yield it from
            `backgroundEvents { ... }`) for indirect side effects (like liking a track updating a virtual Liked Songs
            playlist), custom actions, or background/remote changes:
            - `Scope.All`: invalidates and reloads all feeds and open media pages (`feedId` ignored)
            - `Scope.Home`: invalidates and reloads Home (`feedId` ignored)
            - `Scope.Library`: invalidates and reloads Library (`feedId` ignored)
            - `Scope.MediaItem`: invalidates and reloads an open media detail page (`Track`, `Album`, `Artist`, `Playlist`, or `Radio`), any feed displaying that item ID, and cached Library pages (`feedId` = item ID, or `null` for all media items)
            - `Scope.Dynamic`: invalidates and reloads an open dynamic `FeedRef` page (`feedId` = `FeedRef.id`, or `null` for all dynamic feeds)

            ```kotlin
            // Inline push events from any handler (mutating playlists, likes, settings, background sync)
            events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All))
            events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
            events.emit(
                ExtensionEvent.FeedInvalidated(
                    scope = ExtensionEvent.FeedInvalidated.Scope.MediaItem,
                    feedId = "pl-1",
                ),
            )
            events.emit(
                ExtensionEvent.FeedInvalidated(
                    scope = ExtensionEvent.FeedInvalidated.Scope.Dynamic,
                    feedId = "feed:featured",
                ),
            )

            // Other push events: Progress, LiveMetadata, UiInvalidated
            // To request re-authentication, use accounts.requestReauth(...)
            accounts.requestReauth(message = "Session expired")

            // Persistent background event source (keeps the extension running once started)
            backgroundEvents {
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

private const val RUNTIME_RESOURCE_PREFIX = "echo/nanowasm/runtime/"

internal fun resolveRuntimeIdFromClasspath(files: Iterable<File>): String? {
    for (file in files.sortedBy(File::getAbsolutePath)) {
        if (!file.exists()) continue
        if (file.isDirectory) {
            val runtimeDir = File(file, RUNTIME_RESOURCE_PREFIX)
            val manifestFile = File(runtimeDir, "runtime.tsv")
            if (!manifestFile.isFile) continue
            return computeRuntimeIdFromLines(manifestFile.readText()) { moduleFile ->
                File(runtimeDir, moduleFile).takeIf(File::isFile)?.readBytes()
            }
        } else if (file.name.endsWith(".jar", ignoreCase = true)) {
            ZipFile(file).use { zip ->
                val manifestEntry = zip.getEntry("${RUNTIME_RESOURCE_PREFIX}runtime.tsv") ?: return@use
                val manifestText = zip.getInputStream(manifestEntry).use { it.readBytes().decodeToString() }
                val id = computeRuntimeIdFromLines(manifestText) { moduleFile ->
                    val entry = zip.getEntry("$RUNTIME_RESOURCE_PREFIX$moduleFile") ?: return@computeRuntimeIdFromLines null
                    zip.getInputStream(entry).use { it.readBytes() }
                }
                if (id != null) return id
            }
        }
    }
    return null
}

internal fun computeRuntimeIdFromLines(
    manifestText: String,
    readModuleBytes: (fileName: String) -> ByteArray?,
): String? {
    val entries = mutableListOf<Pair<String, String>>()
    for (rawLine in manifestText.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val parts = line.split('\t')
        if (parts.size != 2) return null
        entries += parts[0] to parts[1]
    }
    if (entries.isEmpty()) return null
    val digest = MessageDigest.getInstance("SHA-256")
    fun shaHex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    val canonical = buildString {
        for (entry in entries) {
            val bytes = readModuleBytes(entry.second) ?: return null
            append(entry.first).append('\t').append(entry.second).append('\t').append(shaHex(bytes)).append('\n')
        }
    }
    val hashHex = digest.digest(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    return "rt-${hashHex.take(16)}"
}

private const val ZIP_METHOD_STORED = 0
private const val ZIP_METHOD_DEFLATE = 8
private const val ZIP_METHOD_ZSTD = 93
private const val ZIP_UTF8_FLAG = 0x0800
private const val ZSTD_PACK_LEVEL = 19

private class DeterministicEchoZipWriter(
    private val out: OutputStream,
) {
    private class CentralRecord(
        val nameBytes: ByteArray,
        val method: Int,
        val versionNeeded: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localOffset: Long,
    )

    private class CompressedEntry(
        val method: Int,
        val payload: ByteArray,
    )

    private val records = mutableListOf<CentralRecord>()
    private var offset = 0L

    fun writeEntry(path: String, raw: ByteArray, allowZstd: Boolean) {
        val nameBytes = path.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(raw) }.value
        val compressed = pickBestCompression(raw, allowZstd)
        val method = compressed.method
        val payload = compressed.payload
        val versionNeeded = if (method == ZIP_METHOD_ZSTD) 63 else 20
        val localOffset = offset

        val header = ByteArrayOutputStream(30 + nameBytes.size)
        writeU32(header, 0x04034b50L)
        writeU16(header, versionNeeded)
        writeU16(header, ZIP_UTF8_FLAG)
        writeU16(header, method)
        writeU16(header, 0)
        writeU16(header, 0)
        writeU32(header, crc)
        writeU32(header, payload.size.toLong())
        writeU32(header, raw.size.toLong())
        writeU16(header, nameBytes.size)
        writeU16(header, 0)
        header.write(nameBytes)

        val headerBytes = header.toByteArray()
        out.write(headerBytes)
        out.write(payload)
        offset += headerBytes.size.toLong() + payload.size.toLong()

        records += CentralRecord(
            nameBytes = nameBytes,
            method = method,
            versionNeeded = versionNeeded,
            crc = crc,
            compressedSize = payload.size.toLong(),
            uncompressedSize = raw.size.toLong(),
            localOffset = localOffset,
        )
    }

    fun finish() {
        val cdStart = offset
        val cd = ByteArrayOutputStream()
        for (rec in records) {
            writeU32(cd, 0x02014b50L)
            writeU16(cd, rec.versionNeeded)
            writeU16(cd, rec.versionNeeded)
            writeU16(cd, ZIP_UTF8_FLAG)
            writeU16(cd, rec.method)
            writeU16(cd, 0)
            writeU16(cd, 0)
            writeU32(cd, rec.crc)
            writeU32(cd, rec.compressedSize)
            writeU32(cd, rec.uncompressedSize)
            writeU16(cd, rec.nameBytes.size)
            writeU16(cd, 0)
            writeU16(cd, 0)
            writeU16(cd, 0)
            writeU16(cd, 0)
            writeU32(cd, 0L)
            writeU32(cd, rec.localOffset)
            cd.write(rec.nameBytes)
        }
        val cdBytes = cd.toByteArray()
        out.write(cdBytes)

        val eocd = ByteArrayOutputStream(22)
        writeU32(eocd, 0x06054b50L)
        writeU16(eocd, 0)
        writeU16(eocd, 0)
        writeU16(eocd, records.size)
        writeU16(eocd, records.size)
        writeU32(eocd, cdBytes.size.toLong())
        writeU32(eocd, cdStart)
        writeU16(eocd, 0)
        out.write(eocd.toByteArray())
        out.flush()
    }

    private fun pickBestCompression(raw: ByteArray, allowZstd: Boolean): CompressedEntry {
        if (raw.isEmpty()) return CompressedEntry(ZIP_METHOD_STORED, raw)
        var bestMethod = ZIP_METHOD_STORED
        var bestPayload = raw

        val deflated = rawDeflateBest(raw)
        if (deflated.size < bestPayload.size) {
            bestMethod = ZIP_METHOD_DEFLATE
            bestPayload = deflated
        }
        if (allowZstd && raw.size >= 64) {
            val zstdBytes = runCatching { Zstd.compress(raw, ZSTD_PACK_LEVEL) }.getOrNull()
            if (zstdBytes != null && zstdBytes.size < bestPayload.size) {
                bestMethod = ZIP_METHOD_ZSTD
                bestPayload = zstdBytes
            }
        }
        return CompressedEntry(bestMethod, bestPayload)
    }

    private fun rawDeflateBest(raw: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Long) {
        out.write((value and 0xFFL).toInt())
        out.write(((value ushr 8) and 0xFFL).toInt())
        out.write(((value ushr 16) and 0xFFL).toInt())
        out.write(((value ushr 24) and 0xFFL).toInt())
    }
}
