package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.EchoPlayerCapabilities
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerSource

/**
 * DSL scope for registering a cross-platform playback engine inside `extension { player(...) { ... } }`.
 *
 * - **Required:** [createDeck], [load], [play], [pause], [stop], [seekTo], [setVolume], [setMuted],
 *   [setSpeed], [closeDeck]
 * - **Optional:** [capabilities], [setAudioOutput], [pollState]
 *
 * When [createDeck] returns a non-null [EchoPlayerDeckCreated.nativeDriverDeckId], Echo binds
 * high-rate state polling, video surfaces / SHM frames, and audio analyzers directly to the
 * bundled native driver ([EchoServices.driver]).
 *
 * ```kotlin
 * player(id = "custom_engine", name = "Custom Engine") {
 *     capabilities = EchoPlayerCapabilities(audio = true, video = true, hls = true)
 *     createDeck { EchoPlayerDeckCreated(deckId = "deck-1", capabilities = capabilities) }
 *     load { deckId, source, _, _ -> log.info("Load $deckId: $source") }
 *     play { deckId -> log.info("Play $deckId") }
 *     pause { deckId -> log.info("Pause $deckId") }
 *     stop { deckId -> log.info("Stop $deckId") }
 *     seekTo { deckId, posMs -> log.info("Seek $deckId -> $posMs") }
 *     setVolume { _, _ -> }
 *     setMuted { _, _ -> }
 *     setSpeed { _, _ -> }
 *     pollState { EchoPlayerDeckPollResult() }
 *     closeDeck { deckId -> log.info("Close $deckId") }
 * }
 * ```
 *
 * @see EchoScope.player
 * @see EchoServices.driver
 * @see EchoPlayerCapabilities
 * @see EchoPlayerDeckCreated
 * @see EchoPlayerSource
 * @see EchoPlayerDeckPollResult
 */
@EchoDsl
public interface EchoPlayerEngineScope : EchoServices {
    public var capabilities: EchoPlayerCapabilities

    public fun createDeck(handler: suspend (EchoPlayerDeckConfig) -> EchoPlayerDeckCreated)

    public fun load(
        handler: suspend (
            deckId: String,
            source: EchoPlayerSource,
            playWhenReady: Boolean,
            uriOverride: String?,
        ) -> Unit,
    )

    public fun play(handler: suspend (deckId: String) -> Unit)

    public fun pause(handler: suspend (deckId: String) -> Unit)

    public fun stop(handler: suspend (deckId: String) -> Unit)

    public fun seekTo(handler: suspend (deckId: String, positionMs: Long) -> Unit)

    public fun setVolume(handler: suspend (deckId: String, volume: Double) -> Unit)

    public fun setMuted(handler: suspend (deckId: String, muted: Boolean) -> Unit)

    public fun setSpeed(handler: suspend (deckId: String, speed: Double) -> Unit)

    public fun setAudioOutput(handler: suspend (deckId: String, deviceId: String?) -> Unit)

    public fun pollState(handler: suspend (deckId: String) -> EchoPlayerDeckPollResult)

    public fun closeDeck(handler: suspend (deckId: String) -> Unit)
}

internal class EchoPlayerEngineBinding(
    val descriptor: EchoPlayerEngineDescriptor,
    val createDeckHandler: suspend (EchoPlayerDeckConfig) -> EchoPlayerDeckCreated,
    val loadHandler: suspend (String, EchoPlayerSource, Boolean, String?) -> Unit,
    val playHandler: suspend (String) -> Unit,
    val pauseHandler: suspend (String) -> Unit,
    val stopHandler: suspend (String) -> Unit,
    val seekToHandler: suspend (String, Long) -> Unit,
    val setVolumeHandler: suspend (String, Double) -> Unit,
    val setMutedHandler: suspend (String, Boolean) -> Unit,
    val setSpeedHandler: suspend (String, Double) -> Unit,
    val setAudioOutputHandler: (suspend (String, String?) -> Unit)?,
    val pollStateHandler: (suspend (String) -> EchoPlayerDeckPollResult)?,
    val closeDeckHandler: suspend (String) -> Unit,
)

internal class EchoPlayerEngineRegistrar(
    private val services: EchoServices,
    private val id: String,
    private val name: String,
) : EchoPlayerEngineScope, EchoServices by services {
    override var capabilities: EchoPlayerCapabilities = EchoPlayerCapabilities()

    private var createDeckHandler: (suspend (EchoPlayerDeckConfig) -> EchoPlayerDeckCreated)? = null
    private var loadHandler: (suspend (String, EchoPlayerSource, Boolean, String?) -> Unit)? = null
    private var playHandler: (suspend (String) -> Unit)? = null
    private var pauseHandler: (suspend (String) -> Unit)? = null
    private var stopHandler: (suspend (String) -> Unit)? = null
    private var seekToHandler: (suspend (String, Long) -> Unit)? = null
    private var setVolumeHandler: (suspend (String, Double) -> Unit)? = null
    private var setMutedHandler: (suspend (String, Boolean) -> Unit)? = null
    private var setSpeedHandler: (suspend (String, Double) -> Unit)? = null
    private var setAudioOutputHandler: (suspend (String, String?) -> Unit)? = null
    private var pollStateHandler: (suspend (String) -> EchoPlayerDeckPollResult)? = null
    private var closeDeckHandler: (suspend (String) -> Unit)? = null

    override fun createDeck(handler: suspend (EchoPlayerDeckConfig) -> EchoPlayerDeckCreated) {
        createDeckHandler = handler
    }

    override fun load(
        handler: suspend (String, EchoPlayerSource, Boolean, String?) -> Unit,
    ) {
        loadHandler = handler
    }

    override fun play(handler: suspend (String) -> Unit) {
        playHandler = handler
    }

    override fun pause(handler: suspend (String) -> Unit) {
        pauseHandler = handler
    }

    override fun stop(handler: suspend (String) -> Unit) {
        stopHandler = handler
    }

    override fun seekTo(handler: suspend (String, Long) -> Unit) {
        seekToHandler = handler
    }

    override fun setVolume(handler: suspend (String, Double) -> Unit) {
        setVolumeHandler = handler
    }

    override fun setMuted(handler: suspend (String, Boolean) -> Unit) {
        setMutedHandler = handler
    }

    override fun setSpeed(handler: suspend (String, Double) -> Unit) {
        setSpeedHandler = handler
    }

    override fun setAudioOutput(handler: suspend (String, String?) -> Unit) {
        setAudioOutputHandler = handler
    }

    override fun pollState(handler: suspend (String) -> EchoPlayerDeckPollResult) {
        pollStateHandler = handler
    }

    override fun closeDeck(handler: suspend (String) -> Unit) {
        closeDeckHandler = handler
    }

    fun build(dslErrors: MutableList<String>): EchoPlayerEngineBinding? {
        if (id.isBlank()) dslErrors += "player(...) id must not be blank"
        if (name.isBlank()) dslErrors += "player(...) name must not be blank"
        val create = createDeckHandler
        val load = loadHandler
        val play = playHandler
        val pause = pauseHandler
        val stop = stopHandler
        val seek = seekToHandler
        val vol = setVolumeHandler
        val muted = setMutedHandler
        val speed = setSpeedHandler
        val close = closeDeckHandler
        if (create == null) dslErrors += "player('$id') requires createDeck { ... }"
        if (load == null) dslErrors += "player('$id') requires load { ... }"
        if (play == null) dslErrors += "player('$id') requires play { ... }"
        if (pause == null) dslErrors += "player('$id') requires pause { ... }"
        if (stop == null) dslErrors += "player('$id') requires stop { ... }"
        if (seek == null) dslErrors += "player('$id') requires seekTo { ... }"
        if (vol == null) dslErrors += "player('$id') requires setVolume { ... }"
        if (muted == null) dslErrors += "player('$id') requires setMuted { ... }"
        if (speed == null) dslErrors += "player('$id') requires setSpeed { ... }"
        if (close == null) dslErrors += "player('$id') requires closeDeck { ... }"
        if (
            create == null || load == null || play == null || pause == null || stop == null ||
            seek == null || vol == null || muted == null || speed == null || close == null
        ) {
            return null
        }
        return EchoPlayerEngineBinding(
            descriptor = EchoPlayerEngineDescriptor(id = id, name = name, capabilities = capabilities),
            createDeckHandler = create,
            loadHandler = load,
            playHandler = play,
            pauseHandler = pause,
            stopHandler = stop,
            seekToHandler = seek,
            setVolumeHandler = vol,
            setMutedHandler = muted,
            setSpeedHandler = speed,
            setAudioOutputHandler = setAudioOutputHandler,
            pollStateHandler = pollStateHandler,
            closeDeckHandler = close,
        )
    }
}
