package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiNode
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FormField
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebProfile
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.WebViewTask

internal fun <T : Any> requireDeclared(
    value: T?,
    dslErrors: MutableList<String>,
    errorMessage: String,
): T? {
    if (value == null) dslErrors += errorMessage
    return value
}

internal class TrackBinding(
    val loadHandler: suspend (Track) -> Track,
    val streamHandler: (suspend (Track, Streamable) -> StreamMedia)?,
    val chaptersHandler: (suspend (Track) -> List<Chapter>)?,
    val feed: BoundFeed<Track>?,
)

internal class TrackRegistrar(
    private val services: EchoServices,
    private val extensionId: String,
) : TrackFeatureScope, EchoServices by services {
    var loadHandler: (suspend (Track) -> Track)? = null
    var streamHandler: (suspend (Track, Streamable) -> StreamMedia)? = null
    var chaptersHandler: (suspend (Track) -> List<Chapter>)? = null
    var feedBinding: FeedBinding<Track>? = null

    override fun load(loader: suspend (Track) -> Track) {
        loadHandler = loader
    }

    override fun stream(resolver: suspend (Track, Streamable) -> StreamMedia) {
        streamHandler = resolver
    }

    override fun chapters(loader: suspend (Track) -> List<Chapter>) {
        chaptersHandler = loader
    }

    override fun feed(block: FeedScope.(track: Track) -> Unit) {
        feedBinding = FeedBinding(services, extensionId, "tracks", block)
    }

    fun build(dslErrors: MutableList<String>): TrackBinding? {
        val load = requireDeclared(loadHandler, dslErrors, "tracks { ... } requires `load { track -> ... }`")
            ?: return null
        return TrackBinding(load, streamHandler, chaptersHandler, feedBinding)
    }
}

internal class AlbumBinding(
    val loadHandler: suspend (Album) -> Album,
    val tracksHandler: suspend (Album, String?) -> FeedPage<Track>,
    val feed: BoundFeed<Album>?,
)

internal class AlbumRegistrar(
    private val services: EchoServices,
    private val extensionId: String,
) : AlbumFeatureScope, EchoServices by services {
    var loadHandler: (suspend (Album) -> Album)? = null
    var tracksHandler: (suspend (Album, String?) -> FeedPage<Track>)? = null
    var feedBinding: FeedBinding<Album>? = null

    override fun load(loader: suspend (Album) -> Album) {
        loadHandler = loader
    }

    override fun tracks(loader: suspend (album: Album, cursor: String?) -> FeedPage<Track>) {
        tracksHandler = loader
    }

    override fun feed(block: FeedScope.(album: Album) -> Unit) {
        feedBinding = FeedBinding(services, extensionId, "albums", block)
    }

    fun build(dslErrors: MutableList<String>): AlbumBinding? {
        val load = requireDeclared(loadHandler, dslErrors, "albums { ... } requires `load { album -> ... }`")
        val tracks = requireDeclared(tracksHandler, dslErrors, "albums { ... } requires `tracks { album, cursor -> ... }`")
        if (load == null || tracks == null) return null
        return AlbumBinding(load, tracks, feedBinding)
    }
}

internal class ArtistBinding(
    val loadHandler: suspend (Artist) -> Artist,
    val feed: BoundFeed<Artist>,
)

internal class ArtistRegistrar(
    private val services: EchoServices,
    private val extensionId: String,
) : ArtistFeatureScope, EchoServices by services {
    var loadHandler: (suspend (Artist) -> Artist)? = null
    var feedBinding: FeedBinding<Artist>? = null

    override fun load(loader: suspend (Artist) -> Artist) {
        loadHandler = loader
    }

    override fun feed(block: FeedScope.(artist: Artist) -> Unit) {
        feedBinding = FeedBinding(services, extensionId, "artists", block)
    }

    fun build(dslErrors: MutableList<String>): ArtistBinding? {
        val load = requireDeclared(loadHandler, dslErrors, "artists { ... } requires `load { artist -> ... }`")
        val feed = requireDeclared(
            feedBinding,
            dslErrors,
            "artists { ... } requires `feed { artist -> page { tab, cursor -> ... } }`",
        )
        if (load == null || feed == null) return null
        return ArtistBinding(load, feed)
    }
}

internal class PlaylistEditRegistrar(
    private val services: EchoServices,
) : PlaylistEditScope, EchoServices by services {
    var editablePlaylistsHandler: (suspend (Track?) -> List<Pair<Playlist, Boolean>>)? = null
    var createHandler: (suspend (String, String?) -> Playlist)? = null
    var deleteHandler: (suspend (Playlist) -> Unit)? = null
    var editMetadataHandler: (suspend (Playlist, String, String?) -> Unit)? = null
    var addTracksHandler: (suspend (Playlist, List<Track>, Int, List<Track>) -> Unit)? = null
    var removeTracksHandler: (suspend (Playlist, List<Track>, List<Int>) -> Unit)? = null
    var moveTrackHandler: (suspend (Playlist, List<Track>, Int, Int) -> Unit)? = null
    var editCoverHandler: (suspend (Playlist, ByteArray, String) -> Unit)? = null
    var editPrivacyHandler: (suspend (Playlist, Boolean) -> Unit)? = null
    var changedListener: (suspend (Playlist) -> Unit)? = null

    fun hasAnyEditHandler(): Boolean =
        editablePlaylistsHandler != null || createHandler != null || deleteHandler != null ||
            editMetadataHandler != null || addTracksHandler != null || removeTracksHandler != null ||
            moveTrackHandler != null

    override fun editablePlaylists(loader: suspend (track: Track?) -> List<Pair<Playlist, Boolean>>) {
        editablePlaylistsHandler = loader
    }

    override fun create(handler: suspend (title: String, description: String?) -> Playlist) {
        createHandler = handler
    }

    override fun delete(handler: suspend (Playlist) -> Unit) {
        deleteHandler = handler
    }

    override fun editMetadata(handler: suspend (playlist: Playlist, title: String, description: String?) -> Unit) {
        editMetadataHandler = handler
    }

    override fun addTracks(
        handler: suspend (playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>) -> Unit,
    ) {
        addTracksHandler = handler
    }

    override fun removeTracks(
        handler: suspend (playlist: Playlist, existing: List<Track>, indices: List<Int>) -> Unit,
    ) {
        removeTracksHandler = handler
    }

    override fun moveTrack(
        handler: suspend (playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int) -> Unit,
    ) {
        moveTrackHandler = handler
    }

    override fun editCover(handler: suspend (playlist: Playlist, bytes: ByteArray, mimeType: String) -> Unit) {
        editCoverHandler = handler
    }

    override fun editPrivacy(handler: suspend (playlist: Playlist, isPrivate: Boolean) -> Unit) {
        editPrivacyHandler = handler
    }

    override fun onChanged(listener: suspend (Playlist) -> Unit) {
        changedListener = listener
    }
}

internal class PlaylistBinding(
    val loadHandler: suspend (Playlist) -> Playlist,
    val tracksHandler: suspend (Playlist, String?) -> FeedPage<Track>,
    val feed: BoundFeed<Playlist>?,
    val editRegistrar: PlaylistEditRegistrar?,
)

internal class PlaylistRegistrar(
    private val services: EchoServices,
    private val extensionId: String,
) : PlaylistFeatureScope, EchoServices by services {
    var loadHandler: (suspend (Playlist) -> Playlist)? = null
    var tracksHandler: (suspend (Playlist, String?) -> FeedPage<Track>)? = null
    var feedBinding: FeedBinding<Playlist>? = null
    var editRegistrar: PlaylistEditRegistrar? = null

    override fun load(loader: suspend (Playlist) -> Playlist) {
        loadHandler = loader
    }

    override fun tracks(loader: suspend (playlist: Playlist, cursor: String?) -> FeedPage<Track>) {
        tracksHandler = loader
    }

    override fun feed(block: FeedScope.(playlist: Playlist) -> Unit) {
        feedBinding = FeedBinding(services, extensionId, "playlists", block)
    }

    override fun editing(block: PlaylistEditScope.() -> Unit) {
        val target = editRegistrar ?: PlaylistEditRegistrar(services).also { editRegistrar = it }
        target.apply(block)
    }

    fun build(dslErrors: MutableList<String>): PlaylistBinding? {
        val load = requireDeclared(loadHandler, dslErrors, "playlists { ... } requires `load { playlist -> ... }`")
        val tracks = requireDeclared(tracksHandler, dslErrors, "playlists { ... } requires `tracks { playlist, cursor -> ... }`")
        if (load == null || tracks == null) return null
        return PlaylistBinding(load, tracks, feedBinding, editRegistrar)
    }
}

internal class RadioBinding(
    val fromHandler: suspend (Actionable, Actionable?) -> Radio,
    val tracksHandler: suspend (Radio, String?) -> FeedPage<Track>,
)

internal class RadioRegistrar(
    private val services: EchoServices,
) : RadioFeatureScope, EchoServices by services {
    var fromHandler: (suspend (Actionable, Actionable?) -> Radio)? = null
    var tracksHandler: (suspend (Radio, String?) -> FeedPage<Track>)? = null

    override fun from(generator: suspend (item: Actionable, context: Actionable?) -> Radio) {
        fromHandler = generator
    }

    override fun tracks(loader: suspend (radio: Radio, cursor: String?) -> FeedPage<Track>) {
        tracksHandler = loader
    }

    fun build(dslErrors: MutableList<String>): RadioBinding? {
        val from = requireDeclared(fromHandler, dslErrors, "radio { ... } requires `from { item, context -> ... }`")
        val tracks = requireDeclared(tracksHandler, dslErrors, "radio { ... } requires `tracks { radio, cursor -> ... }`")
        if (from == null || tracks == null) return null
        return RadioBinding(from, tracks)
    }
}

internal open class ToggleActionRegistrar(
    private val services: EchoServices,
) : ToggleActionScope, EchoServices by services {
    var checkHandler: (suspend (Actionable) -> Boolean)? = null
    var setHandler: (suspend (Actionable, Boolean) -> Unit)? = null

    override fun check(checker: suspend (Actionable) -> Boolean) {
        checkHandler = checker
    }

    override fun set(setter: suspend (Actionable, Boolean) -> Unit) {
        setHandler = setter
    }
}

internal class FollowActionRegistrar(
    services: EchoServices,
) : ToggleActionRegistrar(services), FollowActionScope {
    var countHandler: (suspend (Actionable) -> Long?)? = null

    override fun count(resolver: suspend (Actionable) -> Long?) {
        countHandler = resolver
    }
}

internal class ActionsRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : ActionsFeatureScope, EchoServices by services {
    var like: ToggleActionRegistrar? = null
    var save: ToggleActionRegistrar? = null
    var follow: FollowActionRegistrar? = null
    var hide: ToggleActionRegistrar? = null
    var shareResolver: (suspend (Actionable) -> String)? = null
    val customHandlers = linkedMapOf<String, Pair<CustomActionSpec, suspend (ActionContext) -> Unit>>()

    private fun <R : ToggleActionRegistrar> registerToggle(
        actionName: String,
        stateParam: String,
        registrar: R,
        block: R.() -> Unit,
    ): R {
        registrar.apply(block)
        if (registrar.checkHandler == null) {
            dslErrors += "actions { $actionName { ... } } requires `check { item -> ... }`"
        }
        if (registrar.setHandler == null) {
            dslErrors += "actions { $actionName { ... } } requires `set { item, $stateParam -> ... }`"
        }
        return registrar
    }

    override fun like(block: ToggleActionScope.() -> Unit) {
        like = registerToggle("like", "liked", ToggleActionRegistrar(services), block)
    }

    override fun save(block: ToggleActionScope.() -> Unit) {
        save = registerToggle("save", "saved", ToggleActionRegistrar(services), block)
    }

    override fun follow(block: FollowActionScope.() -> Unit) {
        follow = registerToggle("follow", "following", FollowActionRegistrar(services), block)
    }

    override fun hide(block: ToggleActionScope.() -> Unit) {
        hide = registerToggle("hide", "hidden", ToggleActionRegistrar(services), block)
    }

    override fun share(resolver: suspend (Actionable) -> String) {
        shareResolver = resolver
    }

    override fun custom(
        id: String,
        label: String,
        targets: Set<ActionTarget>,
        subtitle: String?,
        handler: suspend (ActionContext) -> Unit,
    ) {
        if (id.isBlank()) dslErrors += "actions { custom(...) } requires a non-blank `id`"
        if (targets.isEmpty()) dslErrors += "actions { custom(\"$id\") } requires at least one ActionTarget"
        if (id.isNotBlank() && targets.isNotEmpty()) {
            customHandlers[id] = CustomActionSpec(id, label, targets, subtitle) to handler
        }
    }
}

private class WebLoginRegistrar(
    private val services: EchoServices,
) : WebLoginScope, EchoServices by services {
    override var headers: Map<String, String> = emptyMap()
    override var userAgent: String? = null
    override var profile: WebProfile = WebProfile.Ephemeral
    override var stopUrlPattern: String? = null
    override var captureCookieUrls: List<String> = emptyList()
    override var userScripts: List<String> = emptyList()
    override var evaluateJsOnStop: String? = null
    override var awaitPostMessage: Boolean = false
    var completeHandler: (suspend (WebViewResult) -> AuthResult)? = null

    override fun onComplete(handler: suspend (WebViewResult) -> AuthResult) {
        completeHandler = handler
    }
}

private class FormLoginRegistrar(
    private val services: EchoServices,
) : FormLoginScope, EchoServices by services {
    private val mutableFields = mutableListOf<FormField>()
    override var fields: List<FormField>
        get() = mutableFields.toList()
        set(value) {
            mutableFields.clear()
            mutableFields += value
        }
    var submitHandler: (suspend (Map<String, String>) -> AuthResult)? = null

    override fun field(
        key: String,
        label: String,
        type: FormField.FieldType,
        required: Boolean,
        hint: String?,
        default: String,
    ) {
        mutableFields += FormField(key, label, type, required, hint, default)
    }

    override fun onSubmit(handler: suspend (Map<String, String>) -> AuthResult) {
        submitHandler = handler
    }
}

private class CustomLoginStepRegistrar(
    private val services: EchoServices,
) : CustomLoginStepScope, EchoServices by services {
    var renderBlock: (suspend EchoUiRenderScope.() -> Unit)? = null
    var actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)? = null

    override fun render(block: suspend EchoUiRenderScope.() -> Unit) {
        renderBlock = block
    }

    override fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    ) {
        actionHandler = handler
    }
}

internal class RegisteredAuthStep(
    val render: suspend EchoUiRenderScope.() -> Unit,
    val actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)?,
)

private class CustomLoginRegistrar(
    private val services: EchoServices,
    private val methodId: String,
    private val dslErrors: MutableList<String>,
) : CustomLoginScope, EchoServices by services {
    var renderBlock: (suspend EchoUiRenderScope.() -> Unit)? = null
    var actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)? = null
    var stepActionHandler: (suspend (String?, String, String?, Map<String, String>) -> EchoUiActionResponse)? = null
    val steps = linkedMapOf<String, RegisteredAuthStep>()

    override fun render(block: suspend EchoUiRenderScope.() -> Unit) {
        renderBlock = block
    }

    override fun onAction(
        handler: suspend (actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    ) {
        actionHandler = handler
        stepActionHandler = null
    }

    override fun onAction(
        handler: suspend (step: String?, actionId: String, payload: String?, values: Map<String, String>) -> EchoUiActionResponse,
    ) {
        stepActionHandler = handler
        actionHandler = null
    }

    override fun step(id: String, block: CustomLoginStepScope.() -> Unit) {
        val clean = id.trim()
        if (clean.isEmpty()) {
            dslErrors += "auth { customLogin(\"$methodId\") { step(...) } } requires a non-blank `id`"
            return
        }
        val stepReg = CustomLoginStepRegistrar(services).apply(block)
        val stepRender = requireDeclared(
            value = stepReg.renderBlock,
            dslErrors = dslErrors,
            errorMessage = "auth { customLogin(\"$methodId\") { step(\"$clean\") { ... } } } requires `render { ... }`",
        ) ?: return
        steps[clean] = RegisteredAuthStep(stepRender, stepReg.actionHandler)
    }
}

internal sealed interface RegisteredAuthMethod {
    val spec: AuthMethodSpec

    class Web(
        override val spec: AuthMethodSpec.WebLogin,
        val handler: suspend (WebViewResult) -> AuthResult,
    ) : RegisteredAuthMethod

    class Form(
        override val spec: AuthMethodSpec.FormLogin,
        val handler: suspend (Map<String, String>) -> AuthResult,
    ) : RegisteredAuthMethod

    class Custom(
        override val spec: AuthMethodSpec.Custom,
        private val services: EchoServices,
        val render: suspend EchoUiRenderScope.() -> Unit,
        val actionHandler: (suspend (String, String?, Map<String, String>) -> EchoUiActionResponse)?,
        val stepActionHandler: (suspend (String?, String, String?, Map<String, String>) -> EchoUiActionResponse)?,
        val steps: Map<String, RegisteredAuthStep>,
    ) : RegisteredAuthMethod {
        suspend fun renderSurface(
            surfaceId: String,
            step: String?,
            payload: String?,
        ): EchoUiSurface? {
            val block = if (step != null) steps[step]?.render ?: render else render
            val scope = EchoUiRenderScope(services = services, step = step, payload = payload)
            scope.apply { block(this) }
            val children = scope.buildChildren()
            if (children.isEmpty()) return null
            val root = if (children.size == 1) children.single() else EchoUiNode.Column(children)
            return EchoUiSurface(
                surfaceId = surfaceId,
                title = spec.label,
                root = root,
            )
        }

        suspend fun invokeAction(
            step: String?,
            actionId: String,
            payload: String?,
            values: Map<String, String>,
        ): EchoUiActionResponse {
            if (step != null) {
                steps[step]?.actionHandler?.let { return it(actionId, payload, values) }
            }
            stepActionHandler?.let { return it(step, actionId, payload, values) }
            actionHandler?.let { return it(actionId, payload, values) }
            return EchoUiActionResponse(refresh = false)
        }
    }
}

internal class AuthRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : AuthFeatureScope, EchoServices by services {
    val accountChangedListeners = mutableListOf<suspend (Account?, Map<String, String>) -> Unit>()
    val methods = linkedMapOf<String, RegisteredAuthMethod>()

    private fun requireNonBlank(methodName: String, id: String, paramName: String, value: String) {
        if (value.isBlank()) {
            dslErrors += "auth { $methodName(\"$id\") } requires a non-blank `$paramName`"
        }
    }

    override fun onAccountChanged(listener: suspend (account: Account?, secrets: Map<String, String>) -> Unit) {
        accountChangedListeners += listener
    }

    override fun webLogin(
        id: String,
        label: String,
        initialUrl: String,
        block: WebLoginScope.() -> Unit,
    ) {
        requireNonBlank("webLogin", id, "id", id)
        requireNonBlank("webLogin", id, "label", label)
        requireNonBlank("webLogin", id, "initialUrl", initialUrl)
        val reg = WebLoginRegistrar(services).apply(block)
        val handler = requireDeclared(
            value = reg.completeHandler,
            dslErrors = dslErrors,
            errorMessage = "auth { webLogin(\"$id\") { ... } } requires `onComplete { result -> ... }`",
        ) ?: return
        if (id.isBlank() || label.isBlank()) return
        val spec = AuthMethodSpec.WebLogin(
            id = id,
            label = label,
            task = WebViewTask(
                url = initialUrl,
                headers = reg.headers,
                userAgent = reg.userAgent,
                profile = reg.profile,
                interactive = true,
                stopUrlPattern = reg.stopUrlPattern,
                captureCookieUrls = reg.captureCookieUrls,
                userScripts = reg.userScripts,
                evaluateJsOnStop = reg.evaluateJsOnStop,
                awaitPostMessage = reg.awaitPostMessage,
            ),
        )
        methods[id] = RegisteredAuthMethod.Web(spec, handler)
    }

    override fun formLogin(
        id: String,
        label: String,
        block: FormLoginScope.() -> Unit,
    ) {
        requireNonBlank("formLogin", id, "id", id)
        requireNonBlank("formLogin", id, "label", label)
        val reg = FormLoginRegistrar(services).apply(block)
        val handler = requireDeclared(
            value = reg.submitHandler,
            dslErrors = dslErrors,
            errorMessage = "auth { formLogin(\"$id\") { ... } } requires `onSubmit { values -> ... }`",
        ) ?: return
        if (id.isBlank() || label.isBlank()) return
        val spec = AuthMethodSpec.FormLogin(id = id, label = label, fields = reg.fields)
        methods[id] = RegisteredAuthMethod.Form(spec, handler)
    }

    override fun customLogin(
        id: String,
        label: String,
        block: CustomLoginScope.() -> Unit,
    ) {
        requireNonBlank("customLogin", id, "id", id)
        requireNonBlank("customLogin", id, "label", label)
        val reg = CustomLoginRegistrar(services, id, dslErrors).apply(block)
        val render = requireDeclared(
            value = reg.renderBlock,
            dslErrors = dslErrors,
            errorMessage = "auth { customLogin(\"$id\") { ... } } requires `render { ... }`",
        )
        if (render == null || id.isBlank() || label.isBlank()) return
        val spec = AuthMethodSpec.Custom(id = id, label = label)
        methods[id] = RegisteredAuthMethod.Custom(
            spec = spec,
            services = services,
            render = render,
            actionHandler = reg.actionHandler,
            stepActionHandler = reg.stepActionHandler,
            steps = reg.steps.toMap(),
        )
    }
}

internal class LyricsRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : LyricsFeatureScope, EchoServices by services {
    var forTrackHandler: (suspend (Track, String?) -> FeedPage<Lyrics>)? = null
    var searchHandler: (suspend (String, String?) -> FeedPage<Lyrics>)? = null
    var loadHandler: (suspend (Lyrics) -> Lyrics)? = null

    override fun forTrack(loader: suspend (track: Track, cursor: String?) -> FeedPage<Lyrics>) {
        forTrackHandler = loader
    }

    override fun search(loader: suspend (query: String, cursor: String?) -> FeedPage<Lyrics>) {
        searchHandler = loader
    }

    override fun load(loader: suspend (Lyrics) -> Lyrics) {
        loadHandler = loader
    }

    fun validate() {
        if (forTrackHandler == null && searchHandler == null) {
            dslErrors += "lyrics { ... } requires at least one of `forTrack` or `search`"
        }
    }
}

private class TrackerMarkRegistrar(
    private val services: EchoServices,
) : TrackerMarkScope, EchoServices by services {
    var thresholdHandler: (suspend (TrackPlaybackDetails) -> Long)? = null
    var markHandler: (suspend (TrackPlaybackDetails) -> Unit)? = null

    override fun thresholdMs(calculator: suspend (TrackPlaybackDetails) -> Long) {
        thresholdHandler = calculator
    }

    override fun handle(handler: suspend (TrackPlaybackDetails) -> Unit) {
        markHandler = handler
    }
}

internal class TrackerRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : TrackerFeatureScope, EchoServices by services {
    override var scope: TrackerScope = TrackerScope.OwnExtension
    var trackChangedHandler: (suspend (TrackPlaybackDetails?) -> Unit)? = null
    var playingChangedHandler: (suspend (TrackPlaybackDetails?, Boolean) -> Unit)? = null
    var seekHandler: (suspend (TrackPlaybackDetails) -> Unit)? = null
    var progressHandler: (suspend (TrackPlaybackDetails) -> Unit)? = null
    var progressIntervalMs: Long? = null
    var markThresholdHandler: (suspend (TrackPlaybackDetails) -> Long)? = null
    var markHandler: (suspend (TrackPlaybackDetails) -> Unit)? = null
    private var markDeclared: Boolean = false

    val hasPlaybackHandler: Boolean
        get() = trackChangedHandler != null ||
            playingChangedHandler != null ||
            seekHandler != null ||
            progressHandler != null

    val hasMarkHandler: Boolean
        get() = markThresholdHandler != null && markHandler != null

    override fun onTrackChanged(listener: suspend (TrackPlaybackDetails?) -> Unit) {
        trackChangedHandler = listener
    }

    override fun onPlayingChanged(listener: suspend (TrackPlaybackDetails?, isPlaying: Boolean) -> Unit) {
        playingChangedHandler = listener
    }

    override fun onSeek(listener: suspend (TrackPlaybackDetails) -> Unit) {
        seekHandler = listener
    }

    override fun onProgress(intervalMs: Long, listener: suspend (TrackPlaybackDetails) -> Unit) {
        if (intervalMs <= 0L) {
            dslErrors += "tracker { onProgress(...) }: intervalMs must be positive (got $intervalMs)"
        }
        progressIntervalMs = intervalMs.coerceAtLeast(1_000L)
        progressHandler = listener
    }

    override fun mark(block: TrackerMarkScope.() -> Unit) {
        markDeclared = true
        val reg = TrackerMarkRegistrar(services).apply(block)
        if (reg.thresholdHandler == null) {
            dslErrors += "tracker { mark { ... } } requires `thresholdMs { details -> ... }`"
        }
        if (reg.markHandler == null) {
            dslErrors += "tracker { mark { ... } } requires `handle { details -> ... }`"
        }
        markThresholdHandler = reg.thresholdHandler
        markHandler = reg.markHandler
    }

    fun validate() {
        if (!hasPlaybackHandler && !markDeclared) {
            dslErrors += "tracker { ... } requires at least one of `onTrackChanged`, `onPlayingChanged`, `onSeek`, `onProgress`, or `mark`"
        }
    }
}

internal class LinksRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : LinksFeatureScope, EchoServices by services {
    var resolver: (suspend (String) -> DeepLinkTarget?)? = null

    override fun resolve(resolver: suspend (url: String) -> DeepLinkTarget?) {
        this.resolver = resolver
    }

    fun validate() {
        if (resolver == null) {
            dslErrors += "links { ... } requires `resolve { url -> ... }`"
        }
    }
}

internal class ImagesRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : ImagesFeatureScope, EchoServices by services {
    var loader: (suspend (String) -> ImageSource?)? = null

    override fun load(loader: suspend (id: String) -> ImageSource?) {
        this.loader = loader
    }

    fun validate() {
        if (loader == null) {
            dslErrors += "images { ... } requires `load { id -> ... }`"
        }
    }
}

internal class BackgroundRegistrar(
    private val services: EchoServices,
    private val dslErrors: MutableList<String>,
) : BackgroundFeatureScope, EchoServices by services {
    override var scope: BackgroundScope = BackgroundScope.OwnExtension
    var forTrackHandler: (suspend (Track, String) -> List<PlayerBackground>)? = null
    var loadHandler: (suspend (PlayerBackground) -> PlayerBackground)? = null

    override fun forTrack(loader: suspend (track: Track, extensionId: String) -> List<PlayerBackground>) {
        forTrackHandler = loader
    }

    override fun load(loader: suspend (PlayerBackground) -> PlayerBackground) {
        loadHandler = loader
    }

    fun validate() {
        if (forTrackHandler == null) {
            dslErrors += "background { ... } requires `forTrack { track, extensionId -> ... }`"
        }
    }
}
