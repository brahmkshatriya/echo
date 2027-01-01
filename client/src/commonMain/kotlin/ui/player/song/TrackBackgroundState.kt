package dev.brahmkshatriya.echo.app.ui.player.song

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.brahmkshatriya.echo.app.extensions.ExtensionBackgroundCandidate
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.LocalExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.TrackCanvasBackgroundCandidate
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.storage.PersistedTrackBackgroundChoice
import dev.brahmkshatriya.echo.app.storage.PersistedTrackBackgroundPreference
import dev.brahmkshatriya.echo.app.ui.player.LocalKineticShapesEnabled
import dev.brahmkshatriya.echo.app.ui.player.LocalPlayerPresentation
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationMode
import dev.brahmkshatriya.echo.app.ui.player.PlayerPresentationState
import dev.brahmkshatriya.echo.app.ui.theme.LocalSongItemTheme
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.models.BackgroundMedia
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Resolved active background layer (either Backdrop or Canvas) for a single song player page.
 */
sealed interface ActivePlayerBackground {
    val showAbstractShapesDefault: Boolean
    val showKineticLyricsDefault: Boolean
    val displayTitle: String
    val displaySubtitle: String?

    data class BuiltIn(
        val theme: SongItemTheme,
        val globalAbstractShapesEnabled: Boolean,
    ) : ActivePlayerBackground {
        override val showAbstractShapesDefault: Boolean get() = globalAbstractShapesEnabled
        override val showKineticLyricsDefault: Boolean get() = true
        override val displayTitle: String
            get() = when (theme) {
                SongItemTheme.Colorful -> "Colorful"
                SongItemTheme.Surface -> "Surface"
                SongItemTheme.Shader -> "Fluid"
            }
        override val displaySubtitle: String get() = "Built-in"
    }

    data class Custom(
        val choice: PersistedTrackBackgroundChoice,
        val media: BackgroundMedia?,
        val isResolving: Boolean,
        val providerPackageId: String?,
        override val displayTitle: String,
        override val displaySubtitle: String?,
        override val showAbstractShapesDefault: Boolean,
        override val showKineticLyricsDefault: Boolean,
    ) : ActivePlayerBackground
}

@Stable
class TrackBackgroundController internal constructor(
    private val extensionComponent: ExtensionComponent,
    private val presentation: PlayerPresentationState,
    private val scope: CoroutineScope,
    private val onGlobalBuiltInThemeChange: (SongItemTheme) -> Unit,
) {
    var trackExtensionId by mutableStateOf<String?>(null)
        private set
    var trackId by mutableStateOf<String?>(null)
        private set
    var currentMedia by mutableStateOf<PlayableMedia?>(null)
        private set

    var globalBuiltInTheme by mutableStateOf(SongItemTheme.Colorful)
        internal set
    var globalAbstractShapesEnabled by mutableStateOf(true)
        internal set

    var isLoadingCandidates by mutableStateOf(false)
        private set
    var trackCanvases by mutableStateOf<List<TrackCanvasBackgroundCandidate>>(emptyList())
        private set
    var extensionBackgrounds by mutableStateOf<List<ExtensionBackgroundCandidate>>(emptyList())
        private set

    var selectedBackdropChoice by mutableStateOf<PersistedTrackBackgroundChoice?>(null)
        private set
    var resolvedBackdropMedia by mutableStateOf<BackgroundMedia.Shader?>(null)
        private set
    var isResolvingBackdrop by mutableStateOf(false)
        private set

    var selectedCanvasChoice by mutableStateOf<PersistedTrackBackgroundChoice?>(null)
        private set
    var canvasDisabledByUser by mutableStateOf(false)
        private set
    var resolvedCanvasMedia by mutableStateOf<BackgroundMedia?>(null)
        private set
    var isResolvingCanvas by mutableStateOf(false)
        private set
    var resolvedDefaultAbstractShapes by mutableStateOf<Boolean?>(null)
        private set
    var resolvedDefaultKineticLyrics by mutableStateOf<Boolean?>(null)
        private set

    var userShowAbstractShapesOverride by mutableStateOf<Boolean?>(null)
        private set
    var userShowKineticLyricsOverride by mutableStateOf<Boolean?>(null)
        private set

    private var backdropResolveJob: Job? = null
    private var canvasResolveJob: Job? = null
    private var pendingEnterKineticOnResolve: Boolean = false

    val shaderExtensionBackgrounds: List<ExtensionBackgroundCandidate>
        get() = extensionBackgrounds.filter { it.background.media is BackgroundMedia.Shader }

    val canvasExtensionBackgrounds: List<ExtensionBackgroundCandidate>
        get() = extensionBackgrounds.filterNot { it.background.media is BackgroundMedia.Shader }

    val effectiveBackdropChoice: PersistedTrackBackgroundChoice
        get() = selectedBackdropChoice ?: PersistedTrackBackgroundChoice.BuiltIn(globalBuiltInTheme)

    val activeBackdrop: ActivePlayerBackground
        get() = when (val choice = effectiveBackdropChoice) {
            is PersistedTrackBackgroundChoice.BuiltIn -> ActivePlayerBackground.BuiltIn(
                theme = choice.theme,
                globalAbstractShapesEnabled = globalAbstractShapesEnabled,
            )

            is PersistedTrackBackgroundChoice.Extension -> {
                val candidate = shaderExtensionBackgrounds.firstOrNull {
                    it.providerExtensionId == choice.providerExtensionId &&
                        it.background.id == choice.backgroundId
                }
                if (candidate == null) {
                    ActivePlayerBackground.BuiltIn(
                        theme = globalBuiltInTheme,
                        globalAbstractShapesEnabled = globalAbstractShapesEnabled,
                    )
                } else {
                    ActivePlayerBackground.Custom(
                        choice = choice,
                        media = resolvedBackdropMedia ?: candidate.background.media,
                        isResolving = isResolvingBackdrop,
                        providerPackageId = candidate.providerPackageId,
                        displayTitle = candidate.background.title,
                        displaySubtitle = candidate.providerExtensionName,
                        showAbstractShapesDefault = candidate.background.showAbstractShapes,
                        showKineticLyricsDefault = candidate.background.showKineticLyrics,
                    )
                }
            }

            is PersistedTrackBackgroundChoice.TrackCanvas -> ActivePlayerBackground.BuiltIn(
                theme = globalBuiltInTheme,
                globalAbstractShapesEnabled = globalAbstractShapesEnabled,
            )
        }

    val activeCanvasBackground: ActivePlayerBackground.Custom?
        get() = when (val choice = selectedCanvasChoice) {
            null, is PersistedTrackBackgroundChoice.BuiltIn -> null
            is PersistedTrackBackgroundChoice.TrackCanvas -> {
                val candidate = trackCanvases.firstOrNull { it.streamable.id == choice.streamableId }
                candidate?.let {
                    ActivePlayerBackground.Custom(
                        choice = choice,
                        media = resolvedCanvasMedia ?: it.resolvedMedia,
                        isResolving = isResolvingCanvas,
                        providerPackageId = extensionComponent.get(it.extensionId)?.packageId,
                        displayTitle = it.title,
                        displaySubtitle = it.extensionName,
                        showAbstractShapesDefault = resolvedDefaultAbstractShapes ?: it.showAbstractShapes,
                        showKineticLyricsDefault = resolvedDefaultKineticLyrics ?: it.showKineticLyrics,
                    )
                }
            }

            is PersistedTrackBackgroundChoice.Extension -> {
                val candidate = canvasExtensionBackgrounds.firstOrNull {
                    it.providerExtensionId == choice.providerExtensionId &&
                        it.background.id == choice.backgroundId
                }
                candidate?.let {
                    ActivePlayerBackground.Custom(
                        choice = choice,
                        media = resolvedCanvasMedia ?: it.background.media,
                        isResolving = isResolvingCanvas,
                        providerPackageId = it.providerPackageId,
                        displayTitle = it.background.title,
                        displaySubtitle = it.providerExtensionName,
                        showAbstractShapesDefault = resolvedDefaultAbstractShapes ?: it.background.showAbstractShapes,
                        showKineticLyricsDefault = resolvedDefaultKineticLyrics ?: it.background.showKineticLyrics,
                    )
                }
            }
        }

    /** Custom shader rendered in the player's actual background layer (`PlayerArtworkHost`). */
    val activeShaderBackground: ActivePlayerBackground.Custom?
        get() = (activeBackdrop as? ActivePlayerBackground.Custom)
            ?.takeIf { it.media is BackgroundMedia.Shader }

    /** Video or image rendered inside the kinetic / full-view container. */
    val activeKineticMediaBackground: ActivePlayerBackground.Custom?
        get() = activeCanvasBackground
            ?.takeIf { it.media is BackgroundMedia.Video || it.media is BackgroundMedia.Image }

    /** True when the track's active canvas is a video (resolved or pending track canvas). */
    val isVideoBackgroundActive: Boolean
        get() {
            val canvas = activeCanvasBackground ?: return false
            return canvas.media is BackgroundMedia.Video ||
                canvas.choice is PersistedTrackBackgroundChoice.TrackCanvas
        }

    /**
     * Effective [SongItemTheme] for host chrome & actual player background:
     * shaders run in the actual background (`SongItemTheme.Shader`), while video and image
     * canvases sit inside the kinetic container over the active backdrop.
     */
    val effectiveThemeMode: SongItemTheme
        get() = when (val backdrop = activeBackdrop) {
            is ActivePlayerBackground.BuiltIn -> backdrop.theme
            is ActivePlayerBackground.Custom -> SongItemTheme.Shader
        }

    val isCustomBackgroundActive: Boolean
        get() = activeShaderBackground != null || activeCanvasBackground != null

    val isCustomShaderActive: Boolean
        get() = activeShaderBackground != null

    val effectiveShowAbstractShapes: Boolean
        get() = userShowAbstractShapesOverride
            ?: activeCanvasBackground?.showAbstractShapesDefault
            ?: activeBackdrop.showAbstractShapesDefault

    val effectiveShowKineticLyrics: Boolean
        get() = userShowKineticLyricsOverride
            ?: activeCanvasBackground?.showKineticLyricsDefault
            ?: activeBackdrop.showKineticLyricsDefault

    val headerSummary: String
        get() {
            val backdropTitle = activeBackdrop.displayTitle
            val canvasTitle = activeCanvasBackground?.displayTitle
            return if (!canvasTitle.isNullOrBlank()) "$backdropTitle · $canvasTitle" else backdropTitle
        }

    internal suspend fun loadForMedia(media: PlayableMedia?) {
        currentMedia = media
        val extId = media?.extensionId
        val track = media?.sourceTrack
        if (extId.isNullOrBlank() || track == null) {
            resetForUnknownTrack()
            return
        }
        val trackChanged = trackExtensionId != extId || trackId != track.id
        trackExtensionId = extId
        trackId = track.id
        if (trackChanged) {
            clearTrackSelectionState()
        }

        isLoadingCandidates = true
        try {
            val result = extensionComponent.backgrounds.loadBackgroundsForTrack(
                track = track,
                trackExtensionId = extId,
            )
            if (trackExtensionId != extId || trackId != track.id) return
            val effectiveCanvases = if (!trackChanged && result.trackCanvases.isEmpty() && trackCanvases.isNotEmpty()) {
                trackCanvases
            } else {
                result.trackCanvases
            }
            trackCanvases = effectiveCanvases
            extensionBackgrounds = result.extensionBackgrounds
            applyInitialSelection(
                saved = result.savedPreference,
                canvases = effectiveCanvases,
                extBackgrounds = result.extensionBackgrounds,
                preserveManualBackdrop = !trackChanged && selectedBackdropChoice != null,
                preserveManualCanvas = !trackChanged && (selectedCanvasChoice != null || canvasDisabledByUser),
            )
        } finally {
            if (trackExtensionId == extId && trackId == track.id) {
                isLoadingCandidates = false
            }
        }
    }

    private fun clearTrackSelectionState() {
        backdropResolveJob?.cancel()
        backdropResolveJob = null
        canvasResolveJob?.cancel()
        canvasResolveJob = null
        pendingEnterKineticOnResolve = false
        selectedBackdropChoice = null
        resolvedBackdropMedia = null
        isResolvingBackdrop = false
        selectedCanvasChoice = null
        canvasDisabledByUser = false
        resolvedCanvasMedia = null
        isResolvingCanvas = false
        resolvedDefaultAbstractShapes = null
        resolvedDefaultKineticLyrics = null
        userShowAbstractShapesOverride = null
        userShowKineticLyricsOverride = null
    }

    private fun resetForUnknownTrack() {
        clearTrackSelectionState()
        trackExtensionId = null
        trackId = null
        trackCanvases = emptyList()
        extensionBackgrounds = emptyList()
        isLoadingCandidates = false
    }

    private fun applyInitialSelection(
        saved: PersistedTrackBackgroundPreference?,
        canvases: List<TrackCanvasBackgroundCandidate>,
        extBackgrounds: List<ExtensionBackgroundCandidate>,
        preserveManualBackdrop: Boolean,
        preserveManualCanvas: Boolean,
    ) {
        if (saved != null && !preserveManualCanvas) {
            userShowAbstractShapesOverride = saved.showAbstractShapes
            userShowKineticLyricsOverride = saved.showKineticLyrics
        }
        val legacyChoice = saved?.choice
        val savedBackdrop = saved?.backdropChoice
            ?: resolveLegacyBackdropChoice(legacyChoice, extBackgrounds)
        val savedCanvas = saved?.canvasChoice
            ?: resolveLegacyCanvasChoice(legacyChoice, extBackgrounds)
        val savedCanvasDisabled = saved?.canvasDisabled == true ||
            (saved?.canvasChoice == null && legacyChoice is PersistedTrackBackgroundChoice.BuiltIn)

        val sessionBackdrop = presentation.sessionBackdropShaderChoice
        val desiredBackdrop = when {
            preserveManualBackdrop -> selectedBackdropChoice
            savedBackdrop != null && isBackdropAvailable(savedBackdrop, extBackgrounds) -> savedBackdrop
            sessionBackdrop != null && isBackdropAvailable(sessionBackdrop, extBackgrounds) -> sessionBackdrop
            else -> null
        }
        if (desiredBackdrop != selectedBackdropChoice ||
            (desiredBackdrop is PersistedTrackBackgroundChoice.Extension && resolvedBackdropMedia == null)
        ) {
            applyBackdropInMemory(desiredBackdrop)
        }

        val sessionCanvas = presentation.sessionCanvasChoice
        val autoVideoCanvas = findAutoVideoChoice(canvases, extBackgrounds)
        val desiredCanvasDisabled = if (preserveManualCanvas) canvasDisabledByUser else savedCanvasDisabled
        val desiredCanvas = when {
            preserveManualCanvas -> selectedCanvasChoice
            desiredCanvasDisabled -> null
            savedCanvas != null && isCanvasAvailable(savedCanvas, canvases, extBackgrounds) -> savedCanvas
            sessionCanvas != null && isCanvasAvailable(sessionCanvas, canvases, extBackgrounds) -> sessionCanvas
            autoVideoCanvas != null -> autoVideoCanvas
            else -> null
        }
        canvasDisabledByUser = desiredCanvasDisabled
        if (desiredCanvas != selectedCanvasChoice || (desiredCanvas != null && resolvedCanvasMedia == null)) {
            applyCanvasInMemory(desiredCanvas)
        }
    }

    private fun resolveLegacyBackdropChoice(
        legacy: PersistedTrackBackgroundChoice?,
        extBackgrounds: List<ExtensionBackgroundCandidate>,
    ): PersistedTrackBackgroundChoice? = when (legacy) {
        is PersistedTrackBackgroundChoice.BuiltIn -> legacy
        is PersistedTrackBackgroundChoice.Extension -> {
            val isShader = extBackgrounds.any {
                it.providerExtensionId == legacy.providerExtensionId &&
                    it.background.id == legacy.backgroundId &&
                    it.background.media is BackgroundMedia.Shader
            }
            if (isShader) legacy else null
        }
        else -> null
    }

    private fun resolveLegacyCanvasChoice(
        legacy: PersistedTrackBackgroundChoice?,
        extBackgrounds: List<ExtensionBackgroundCandidate>,
    ): PersistedTrackBackgroundChoice? = when (legacy) {
        is PersistedTrackBackgroundChoice.TrackCanvas -> legacy
        is PersistedTrackBackgroundChoice.Extension -> {
            val isShader = extBackgrounds.any {
                it.providerExtensionId == legacy.providerExtensionId &&
                    it.background.id == legacy.backgroundId &&
                    it.background.media is BackgroundMedia.Shader
            }
            if (isShader) null else legacy
        }
        else -> null
    }

    private fun findAutoVideoChoice(
        canvases: List<TrackCanvasBackgroundCandidate>,
        extBackgrounds: List<ExtensionBackgroundCandidate>,
    ): PersistedTrackBackgroundChoice? {
        canvases.firstOrNull()?.let { canvas ->
            return PersistedTrackBackgroundChoice.TrackCanvas(canvas.streamable.id)
        }
        extBackgrounds.firstOrNull { candidate ->
            candidate.isTrackSpecific && candidate.background.media is BackgroundMedia.Video
        }?.let { extVideo ->
            return PersistedTrackBackgroundChoice.Extension(
                providerExtensionId = extVideo.providerExtensionId,
                backgroundId = extVideo.background.id,
            )
        }
        return null
    }

    private fun isBackdropAvailable(
        choice: PersistedTrackBackgroundChoice,
        extBackgrounds: List<ExtensionBackgroundCandidate>,
    ): Boolean = when (choice) {
        is PersistedTrackBackgroundChoice.BuiltIn -> true
        is PersistedTrackBackgroundChoice.Extension -> extBackgrounds.any {
            it.providerExtensionId == choice.providerExtensionId &&
                it.background.id == choice.backgroundId &&
                it.background.media is BackgroundMedia.Shader
        }
        is PersistedTrackBackgroundChoice.TrackCanvas -> false
    }

    private fun isCanvasAvailable(
        choice: PersistedTrackBackgroundChoice,
        canvases: List<TrackCanvasBackgroundCandidate>,
        extBackgrounds: List<ExtensionBackgroundCandidate>,
    ): Boolean = when (choice) {
        is PersistedTrackBackgroundChoice.BuiltIn -> false
        is PersistedTrackBackgroundChoice.TrackCanvas -> canvases.any { it.streamable.id == choice.streamableId }
        is PersistedTrackBackgroundChoice.Extension -> extBackgrounds.any {
            it.providerExtensionId == choice.providerExtensionId &&
                it.background.id == choice.backgroundId &&
                it.background.media !is BackgroundMedia.Shader
        }
    }

    fun selectBuiltInBackdrop(theme: SongItemTheme) {
        val choice = PersistedTrackBackgroundChoice.BuiltIn(theme)
        onGlobalBuiltInThemeChange(theme)
        presentation.sessionBackdropShaderChoice = null
        applyBackdropInMemory(choice)
        persistBackdropChoice(choice)
    }

    fun selectExtensionBackdrop(candidate: ExtensionBackgroundCandidate) {
        val choice = PersistedTrackBackgroundChoice.Extension(
            providerExtensionId = candidate.providerExtensionId,
            backgroundId = candidate.background.id,
        )
        presentation.sessionBackdropShaderChoice = choice
        applyBackdropInMemory(choice)
        persistBackdropChoice(choice)
    }

    fun selectTrackCanvas(candidate: TrackCanvasBackgroundCandidate) {
        val choice = PersistedTrackBackgroundChoice.TrackCanvas(candidate.streamable.id)
        if (selectedCanvasChoice == choice) {
            disableCanvas()
            return
        }
        presentation.sessionCanvasChoice = null
        canvasDisabledByUser = false
        pendingEnterKineticOnResolve = false
        userShowAbstractShapesOverride = null
        userShowKineticLyricsOverride = null
        applyCanvasInMemory(choice)
        persistCanvasChoice(choice, disabled = false)
        enterKineticIfOnCover()
    }

    fun selectExtensionCanvas(candidate: ExtensionBackgroundCandidate) {
        val choice = PersistedTrackBackgroundChoice.Extension(
            providerExtensionId = candidate.providerExtensionId,
            backgroundId = candidate.background.id,
        )
        if (selectedCanvasChoice == choice) {
            disableCanvas()
            return
        }
        presentation.sessionCanvasChoice = choice
        canvasDisabledByUser = false
        userShowAbstractShapesOverride = null
        userShowKineticLyricsOverride = null
        val existingMedia = candidate.background.media
        pendingEnterKineticOnResolve = existingMedia == null
        applyCanvasInMemory(choice)
        persistCanvasChoice(choice, disabled = false)
        if (existingMedia is BackgroundMedia.Video || existingMedia is BackgroundMedia.Image) {
            enterKineticIfOnCover()
        }
    }

    fun disableCanvas() {
        presentation.sessionCanvasChoice = null
        canvasDisabledByUser = true
        pendingEnterKineticOnResolve = false
        userShowAbstractShapesOverride = null
        userShowKineticLyricsOverride = null
        applyCanvasInMemory(null)
        persistCanvasChoice(null, disabled = true)
    }

    private fun enterKineticIfOnCover() {
        if (presentation.mode == PlayerPresentationMode.Cover) {
            presentation.showKinetic(preserveChrome = true)
        }
    }

    fun setShowAbstractShapes(enabled: Boolean) {
        userShowAbstractShapesOverride = enabled
        persistOverlayOverrides()
    }

    fun setShowKineticLyrics(enabled: Boolean) {
        userShowKineticLyricsOverride = enabled
        persistOverlayOverrides()
    }

    private fun applyBackdropInMemory(choice: PersistedTrackBackgroundChoice?) {
        backdropResolveJob?.cancel()
        backdropResolveJob = null
        selectedBackdropChoice = choice
        resolvedBackdropMedia = null
        isResolvingBackdrop = false

        val extChoice = choice as? PersistedTrackBackgroundChoice.Extension ?: return
        val candidate = extensionBackgrounds.firstOrNull {
            it.providerExtensionId == extChoice.providerExtensionId &&
                it.background.id == extChoice.backgroundId
        } ?: return
        val existingShader = candidate.background.media as? BackgroundMedia.Shader
        if (existingShader != null) {
            resolvedBackdropMedia = existingShader
        } else {
            resolveExtensionBackdropAsync(candidate)
        }
    }

    private fun applyCanvasInMemory(choice: PersistedTrackBackgroundChoice?) {
        canvasResolveJob?.cancel()
        canvasResolveJob = null
        selectedCanvasChoice = choice
        resolvedCanvasMedia = null
        isResolvingCanvas = false
        resolvedDefaultAbstractShapes = null
        resolvedDefaultKineticLyrics = null

        when (choice) {
            null, is PersistedTrackBackgroundChoice.BuiltIn -> Unit
            is PersistedTrackBackgroundChoice.TrackCanvas -> {
                val candidate = trackCanvases.firstOrNull { it.streamable.id == choice.streamableId } ?: return
                if (candidate.resolvedMedia != null) {
                    resolvedCanvasMedia = candidate.resolvedMedia
                    resolvedDefaultAbstractShapes = candidate.showAbstractShapes
                    resolvedDefaultKineticLyrics = candidate.showKineticLyrics
                } else {
                    resolveTrackCanvasAsync(candidate)
                }
            }

            is PersistedTrackBackgroundChoice.Extension -> {
                val candidate = extensionBackgrounds.firstOrNull {
                    it.providerExtensionId == choice.providerExtensionId &&
                        it.background.id == choice.backgroundId
                } ?: return
                if (candidate.background.media != null) {
                    resolvedCanvasMedia = candidate.background.media
                    resolvedDefaultAbstractShapes = candidate.background.showAbstractShapes
                    resolvedDefaultKineticLyrics = candidate.background.showKineticLyrics
                } else {
                    resolveExtensionCanvasAsync(candidate)
                }
            }
        }
    }

    private fun resolveTrackCanvasAsync(candidate: TrackCanvasBackgroundCandidate) {
        val track = currentMedia?.sourceTrack ?: return
        val expectedChoice = PersistedTrackBackgroundChoice.TrackCanvas(candidate.streamable.id)
        isResolvingCanvas = true
        canvasResolveJob = scope.launch {
            try {
                val resolved = extensionComponent.backgrounds.resolveTrackCanvas(
                    track = track,
                    extensionId = candidate.extensionId,
                    streamable = candidate.streamable,
                )
                if (selectedCanvasChoice == expectedChoice && resolved != null) {
                    applyResolvedTrackCanvas(candidate.streamable.id, resolved)
                }
            } finally {
                if (selectedCanvasChoice == expectedChoice) {
                    isResolvingCanvas = false
                }
            }
        }
    }

    private fun applyResolvedTrackCanvas(
        streamableId: String,
        resolved: StreamMedia.BackgroundVideo,
    ) {
        val media = BackgroundMedia.Video(url = resolved.url, headers = resolved.headers)
        resolvedCanvasMedia = media
        resolvedDefaultAbstractShapes = resolved.showAbstractShapes
        resolvedDefaultKineticLyrics = resolved.showKineticLyrics
        trackCanvases = trackCanvases.map { existing ->
            if (existing.streamable.id != streamableId) existing
            else existing.copy(
                resolvedMedia = media,
                showAbstractShapes = resolved.showAbstractShapes,
                showKineticLyrics = resolved.showKineticLyrics,
            )
        }
    }

    private fun resolveExtensionBackdropAsync(candidate: ExtensionBackgroundCandidate) {
        val expectedChoice = PersistedTrackBackgroundChoice.Extension(
            providerExtensionId = candidate.providerExtensionId,
            backgroundId = candidate.background.id,
        )
        isResolvingBackdrop = true
        backdropResolveJob = scope.launch {
            try {
                val loaded = extensionComponent.backgrounds.resolveExtensionBackground(
                    providerExtensionId = candidate.providerExtensionId,
                    background = candidate.background,
                )
                if (selectedBackdropChoice == expectedChoice && loaded != null) {
                    applyResolvedExtensionBackdrop(candidate.providerExtensionId, candidate.background.id, loaded)
                }
            } finally {
                if (selectedBackdropChoice == expectedChoice) {
                    isResolvingBackdrop = false
                }
            }
        }
    }

    private fun applyResolvedExtensionBackdrop(
        providerExtensionId: String,
        backgroundId: String,
        loaded: PlayerBackground,
    ) {
        resolvedBackdropMedia = loaded.media as? BackgroundMedia.Shader
        updateExtensionCandidate(providerExtensionId, backgroundId, loaded)
    }

    private fun resolveExtensionCanvasAsync(candidate: ExtensionBackgroundCandidate) {
        val expectedChoice = PersistedTrackBackgroundChoice.Extension(
            providerExtensionId = candidate.providerExtensionId,
            backgroundId = candidate.background.id,
        )
        isResolvingCanvas = true
        canvasResolveJob = scope.launch {
            try {
                val loaded = extensionComponent.backgrounds.resolveExtensionBackground(
                    providerExtensionId = candidate.providerExtensionId,
                    background = candidate.background,
                )
                if (selectedCanvasChoice == expectedChoice && loaded != null) {
                    applyResolvedExtensionCanvas(candidate.providerExtensionId, candidate.background.id, loaded)
                }
            } finally {
                if (selectedCanvasChoice == expectedChoice) {
                    isResolvingCanvas = false
                }
            }
        }
    }

    private fun applyResolvedExtensionCanvas(
        providerExtensionId: String,
        backgroundId: String,
        loaded: PlayerBackground,
    ) {
        updateExtensionCandidate(providerExtensionId, backgroundId, loaded)
        val shouldEnterKinetic = pendingEnterKineticOnResolve
        pendingEnterKineticOnResolve = false
        val loadedShader = loaded.media as? BackgroundMedia.Shader
        if (loadedShader != null) {
            // A lazy extension background turned out to be a shader -> promote it to Backdrop.
            val choice = PersistedTrackBackgroundChoice.Extension(providerExtensionId, backgroundId)
            selectedCanvasChoice = null
            resolvedCanvasMedia = null
            presentation.sessionCanvasChoice = null
            presentation.sessionBackdropShaderChoice = choice
            selectedBackdropChoice = choice
            resolvedBackdropMedia = loadedShader
            persistBackdropChoice(choice)
            return
        }
        resolvedCanvasMedia = loaded.media
        resolvedDefaultAbstractShapes = loaded.showAbstractShapes
        resolvedDefaultKineticLyrics = loaded.showKineticLyrics
        if (shouldEnterKinetic && (loaded.media is BackgroundMedia.Video || loaded.media is BackgroundMedia.Image)) {
            enterKineticIfOnCover()
        }
    }

    private fun updateExtensionCandidate(
        providerExtensionId: String,
        backgroundId: String,
        loaded: PlayerBackground,
    ) {
        extensionBackgrounds = extensionBackgrounds.map { existing ->
            val matches = existing.providerExtensionId == providerExtensionId && existing.background.id == backgroundId
            if (matches) existing.copy(background = loaded) else existing
        }
    }

    private fun persistBackdropChoice(choice: PersistedTrackBackgroundChoice) {
        val extId = trackExtensionId ?: return
        val id = trackId ?: return
        scope.launch {
            extensionComponent.backgrounds.saveBackdropChoice(
                trackExtensionId = extId,
                trackId = id,
                backdropChoice = choice,
            )
        }
    }

    private fun persistCanvasChoice(choice: PersistedTrackBackgroundChoice?, disabled: Boolean) {
        val extId = trackExtensionId ?: return
        val id = trackId ?: return
        scope.launch {
            extensionComponent.backgrounds.saveCanvasChoice(
                trackExtensionId = extId,
                trackId = id,
                canvasChoice = choice,
                canvasDisabled = disabled,
                resetOverlayOverrides = true,
            )
        }
    }

    private fun persistOverlayOverrides() {
        val extId = trackExtensionId ?: return
        val id = trackId ?: return
        val shapes = userShowAbstractShapesOverride
        val lyrics = userShowKineticLyricsOverride
        scope.launch {
            extensionComponent.backgrounds.saveOverlayOverrides(
                trackExtensionId = extId,
                trackId = id,
                showAbstractShapes = shapes,
                showKineticLyrics = lyrics,
            )
        }
    }
}

val LocalTrackBackgroundController = staticCompositionLocalOf<TrackBackgroundController?> { null }

@Composable
internal fun rememberTrackBackgroundController(
    media: PlayableMedia?,
    enabled: Boolean = true,
): TrackBackgroundController {
    val extensionComponent = LocalExtensionComponent.current
    val presentation = LocalPlayerPresentation.current
    val globalThemeState = LocalSongItemTheme.current
    val globalAbstractShapes = LocalKineticShapesEnabled.current.value
    val scope = rememberCoroutineScope()
    val controller = remember(extensionComponent, presentation) {
        TrackBackgroundController(
            extensionComponent = extensionComponent,
            presentation = presentation,
            scope = scope,
            onGlobalBuiltInThemeChange = { next -> globalThemeState.value = next },
        )
    }
    controller.globalBuiltInTheme = globalThemeState.value
    controller.globalAbstractShapesEnabled = globalAbstractShapes

    val canvasSignature = remember(media?.sourceTrack?.streamables) {
        media?.sourceTrack?.streamables
            ?.filter { it.kind == Streamable.Kind.BackgroundVideo }
            ?.joinToString("|") { it.id }
            .orEmpty()
    }
    val trackExtensionHandleReady = remember(media?.extensionId, extensionComponent.extensions) {
        media?.extensionId?.let { extensionComponent.get(it)?.handle != null } == true
    }
    val backgroundExtensionsSignature = remember(extensionComponent.backgroundExtensions) {
        extensionComponent.backgroundExtensions.joinToString("|") { "${it.id}:${it.version}:${it.handle != null}" }
    }
    LaunchedEffect(
        enabled,
        media?.extensionId,
        media?.sourceTrack?.id,
        canvasSignature,
        trackExtensionHandleReady,
        backgroundExtensionsSignature,
    ) {
        if (!enabled) return@LaunchedEffect
        controller.loadForMedia(media)
    }
    return controller
}
