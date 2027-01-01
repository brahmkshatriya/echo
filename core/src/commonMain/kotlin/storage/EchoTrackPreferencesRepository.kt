package dev.brahmkshatriya.echo.app.storage

import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Persisted quality choice for a specific `(extensionId, trackId)`.
 *
 * @property mode Either [MODE_MANUAL] or [MODE_AUTO].
 * @property qualityId Sanitized [dev.brahmkshatriya.echo.app.playback.MediaQuality.id] when [mode] is [MODE_MANUAL].
 * @property streamableId Raw [dev.brahmkshatriya.echo.models.Streamable.id] for resilient matching across re-indexing.
 */
@Serializable
data class PersistedTrackQualityPreference(
    val mode: String,
    val qualityId: String? = null,
    val streamableId: String? = null,
) {
    val isManual: Boolean get() = mode == MODE_MANUAL
    val isAuto: Boolean get() = mode == MODE_AUTO

    companion object {
        const val MODE_MANUAL: String = "manual"
        const val MODE_AUTO: String = "auto"

        fun manual(qualityId: String, streamableId: String? = null): PersistedTrackQualityPreference =
            PersistedTrackQualityPreference(
                mode = MODE_MANUAL,
                qualityId = qualityId,
                streamableId = streamableId,
            )

        fun auto(): PersistedTrackQualityPreference =
            PersistedTrackQualityPreference(mode = MODE_AUTO)
    }
}

/**
 * Persisted background target selected for a specific track.
 */
@Serializable
sealed interface PersistedTrackBackgroundChoice {
    /** Built-in player style (`Colorful`, `Surface`, or `Shader` / Fluid). */
    @Serializable
    data class BuiltIn(val theme: SongItemTheme) : PersistedTrackBackgroundChoice

    /** Track-specific canvas streamable (`Streamable.Kind.BackgroundVideo`), e.g. Spotify Canvas. */
    @Serializable
    data class TrackCanvas(val streamableId: String) : PersistedTrackBackgroundChoice

    /** Background supplied by an extension implementing `Capability.Background`. */
    @Serializable
    data class Extension(
        val providerExtensionId: String,
        val backgroundId: String,
    ) : PersistedTrackBackgroundChoice
}

/**
 * Persisted background choices and optional per-track overlay visibility overrides.
 *
 * [backdropChoice] controls the actual player background (built-in styles and custom shaders),
 * while [canvasChoice] / [canvasDisabled] control full-view media (track canvases, extension
 * videos and images). [choice] is retained for backwards-compatible reads of earlier records.
 */
@Serializable
data class PersistedTrackBackgroundPreference(
    val choice: PersistedTrackBackgroundChoice? = null,
    val backdropChoice: PersistedTrackBackgroundChoice? = null,
    val canvasChoice: PersistedTrackBackgroundChoice? = null,
    val canvasDisabled: Boolean = false,
    val showAbstractShapes: Boolean? = null,
    val showKineticLyrics: Boolean? = null,
)

/**
 * Combined per-track playback preferences stored in `echo_main`.
 */
data class PersistedTrackPlaybackPreferences(
    val quality: PersistedTrackQualityPreference? = null,
    val background: PersistedTrackBackgroundPreference? = null,
)

/**
 * Persistent storage for per-track playback preferences (last selected quality and background) in
 * `echo_main`, surviving app restarts and cache clears.
 */
class EchoTrackPreferencesRepository internal constructor(
    private val openDb: suspend () -> KmpDatabase,
) {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    suspend fun read(
        extensionId: String,
        trackId: String,
    ): PersistedTrackPlaybackPreferences? = withContext(Dispatchers.Default) {
        if (extensionId.isBlank() || trackId.isBlank()) return@withContext null
        val db = openDb()
        val row = db.get(TABLE_TRACK_PLAYBACK_PREFS, extensionId, trackId) ?: return@withContext null
        val quality = row.getStringOrNull("quality_json")?.let { raw ->
            decodeJsonOrNull {
                EchoStorageJson.decodeFromString(PersistedTrackQualityPreference.serializer(), raw)
            }
        }
        val background = row.getStringOrNull("background_json")?.let { raw ->
            decodeJsonOrNull {
                EchoStorageJson.decodeFromString(PersistedTrackBackgroundPreference.serializer(), raw)
            }
        }
        if (quality == null && background == null) null
        else PersistedTrackPlaybackPreferences(quality = quality, background = background)
    }

    suspend fun readQuality(
        extensionId: String,
        trackId: String,
    ): PersistedTrackQualityPreference? = read(extensionId, trackId)?.quality

    suspend fun readBackground(
        extensionId: String,
        trackId: String,
    ): PersistedTrackBackgroundPreference? = read(extensionId, trackId)?.background

    suspend fun saveQuality(
        extensionId: String,
        trackId: String,
        quality: PersistedTrackQualityPreference?,
    ) = withContext(Dispatchers.Default) {
        if (extensionId.isBlank() || trackId.isBlank()) return@withContext
        val db = openDb()
        val existingBackgroundJson = db.get(TABLE_TRACK_PLAYBACK_PREFS, extensionId, trackId)
            ?.getStringOrNull("background_json")
        val qualityJson = quality?.let {
            EchoStorageJson.encodeToString(PersistedTrackQualityPreference.serializer(), it)
        }
        if (qualityJson == null && existingBackgroundJson == null) {
            db.deleteByKey(TABLE_TRACK_PLAYBACK_PREFS, extensionId, trackId)
        } else {
            db.write {
                put(TABLE_TRACK_PLAYBACK_PREFS) {
                    "extension_id" to extensionId
                    "track_id" to trackId
                    "quality_json" to qualityJson
                    "background_json" to existingBackgroundJson
                    "updated_at_ms" to storageNowMs()
                }
            }
        }
        _revision.update { it + 1L }
    }

    suspend fun saveBackground(
        extensionId: String,
        trackId: String,
        background: PersistedTrackBackgroundPreference?,
    ) = withContext(Dispatchers.Default) {
        if (extensionId.isBlank() || trackId.isBlank()) return@withContext
        val db = openDb()
        val existingQualityJson = db.get(TABLE_TRACK_PLAYBACK_PREFS, extensionId, trackId)
            ?.getStringOrNull("quality_json")
        val backgroundJson = background
            ?.takeIf { it.choice != null || it.showAbstractShapes != null || it.showKineticLyrics != null }
            ?.let {
                EchoStorageJson.encodeToString(PersistedTrackBackgroundPreference.serializer(), it)
            }
        if (existingQualityJson == null && backgroundJson == null) {
            db.deleteByKey(TABLE_TRACK_PLAYBACK_PREFS, extensionId, trackId)
        } else {
            db.write {
                put(TABLE_TRACK_PLAYBACK_PREFS) {
                    "extension_id" to extensionId
                    "track_id" to trackId
                    "quality_json" to existingQualityJson
                    "background_json" to backgroundJson
                    "updated_at_ms" to storageNowMs()
                }
            }
        }
        _revision.update { it + 1L }
    }

    suspend fun clearExtension(extensionId: String) = withContext(Dispatchers.Default) {
        if (extensionId.isBlank()) return@withContext
        val db = openDb()
        db.write {
            deleteWhere(TABLE_TRACK_PLAYBACK_PREFS) {
                "extension_id" eq extensionId
            }
        }
        _revision.update { it + 1L }
    }

    internal companion object {
        const val TABLE_TRACK_PLAYBACK_PREFS: String = "track_playback_prefs"
    }
}
