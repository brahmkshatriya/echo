package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoDslException
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.extractTracks
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.system.exitProcess

public object EchoSmokeRunnerMain {
    @JvmStatic
    public fun main(args: Array<String>) {
        var packagePath: String? = null
        var live = false
        var query = "electronic"

        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--package" -> {
                    packagePath = args.getOrNull(++i)
                        ?: error("Missing path after --package")
                }
                "--live" -> live = true
                "--query" -> {
                    query = args.getOrNull(++i)
                        ?: error("Missing value after --query")
                }
                else -> error("Unknown echoTest argument '${args[i]}'")
            }
            i++
        }

        val archiveFile = File(packagePath ?: error("Usage: --package <file.ewasm> [--live] [--query <text>]"))
        require(archiveFile.isFile) { "Echo package does not exist: ${archiveFile.absolutePath}" }

        try {
            runBlocking {
                runSmokeArchive(archiveFile, live, query)
            }
        } catch (error: EchoException) {
            System.err.println(error.message ?: error.error.toString())
            exitProcess(1)
        } catch (error: EchoDslException) {
            System.err.println(error.message ?: "Invalid Echo extension configuration")
            exitProcess(1)
        }
    }

    private suspend fun runSmokeArchive(archiveFile: File, live: Boolean, query: String) {
        val archive = EchoPackageReader.read(archiveFile.readBytes(), verifyChecksums = true)
        val runtime = JvmEchoRuntimeResources.loadEmbeddedNanoWasmRuntime()
        val pushedEventsLock = Mutex()
        val pushedEvents = mutableListOf<String>()
        val manager = WasmExtensionManager(
            EchoWasmHostConfig(
                runtime = runtime,
                eventSink = { extId, event ->
                    pushedEventsLock.withLock { pushedEvents += "$extId:$event" }
                },
            ),
        )
        manager.use { activeManager ->
            val loaded = activeManager.loadPackage(archive, startImmediately = live)
            println(
                "ECHO_SMOKE: package=${archive.manifest.packageId} version=${archive.manifest.version} " +
                    "extensions=${loaded.joinToString { it.info.id }}",
            )
            val capturedEvents = pushedEventsLock.withLock { pushedEvents.toList() }
            if (capturedEvents.isNotEmpty()) {
                println("ECHO_EVENTS: count=${capturedEvents.size} events=$capturedEvents")
            }
            for (ext in loaded) {
                println(
                    "ECHO_EXT: id=${ext.info.id} capabilities=${ext.capabilities.sortedBy { it.name }} " +
                        "settings=${ext.settingsSchema.map { it.key }} auth=${ext.authMethods.map { it.id }}",
                )
                if (live) {
                    runLiveSmoke(ext, query)
                    ext.stop()
                }
            }
        }
    }

    private suspend fun runLiveSmoke(ext: LoadedWasmEchoExtension, query: String) {
        var sampleTrack: Track? = null
        if (Capability.HomeFeed in ext.capabilities) {
            val tabs = ext.homeTabs()
            val home = ext.homePage(tabs.firstOrNull(), cursor = null)
            sampleTrack = home.items.extractTracks().firstOrNull()
            println("ECHO_LIVE[${ext.info.id}]: homeTabs=${tabs.size} homeItems=${home.items.size}")
        }
        if (Capability.QuickSearch in ext.capabilities) {
            val suggestions = ext.quickSearch(query)
            println("ECHO_LIVE[${ext.info.id}]: quickSearch=$query count=${suggestions.size}")
        }
        if (Capability.SearchFeed in ext.capabilities) {
            val tabs = ext.searchTabs(query)
            val search = ext.searchResults(query, tabs.firstOrNull(), cursor = null)
            if (sampleTrack == null) {
                sampleTrack = search.items.extractTracks().firstOrNull()
            }
            println("ECHO_LIVE[${ext.info.id}]: search=$query items=${search.items.size}")
        }
        if (sampleTrack != null && Capability.TrackLoad in ext.capabilities) {
            val loadedTrack = ext.loadTrack(sampleTrack)
            println(
                "ECHO_LIVE[${ext.info.id}]: trackLoad=${loadedTrack.id} " +
                    "title=${loadedTrack.title} streamables=${loadedTrack.streamables.size}",
            )
            val streamable = loadedTrack.streamables.firstOrNull()
            if (streamable != null && Capability.TrackStream in ext.capabilities) {
                logResolvedStream(ext, loadedTrack, streamable)
            }
        }
        if (Capability.BackgroundEvents in ext.capabilities) {
            val streamed = withTimeoutOrNull(2_000.milliseconds) {
                ext.openBackgroundEvents().take(3).toList()
            }.orEmpty()
            println("ECHO_LIVE[${ext.info.id}]: backgroundEventsCount=${streamed.size} events=$streamed")
        }
    }

    private suspend fun logResolvedStream(
        ext: LoadedWasmEchoExtension,
        loadedTrack: Track,
        streamable: Streamable,
    ) {
        val media = ext.resolveStream(loadedTrack, streamable)
        if (media !is StreamMedia.Raw) {
            println("ECHO_LIVE[${ext.info.id}]: trackStream=${media::class.simpleName}")
            return
        }
        val reader = media.stream.open(0L, null)
        var totalRead = 0L
        var chunks = 0
        try {
            while (true) {
                val chunk = reader.read(64 * 1024) ?: break
                totalRead += chunk.size
                chunks++
            }
        } finally {
            reader.close()
        }
        println("ECHO_LIVE[${ext.info.id}]: trackStream=Raw bytes=$totalRead chunks=$chunks")
    }
}
