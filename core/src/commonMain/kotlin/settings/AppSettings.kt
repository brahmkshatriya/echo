package dev.brahmkshatriya.echo.app.settings

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.playback.MAX_AUDIO_FADE_DURATION_MS
import dev.brahmkshatriya.echo.app.playback.MAX_REPLAY_GAIN_PREAMP_DB
import dev.brahmkshatriya.echo.app.playback.MIN_REPLAY_GAIN_PREAMP_DB
import dev.brahmkshatriya.echo.app.ui.theme.PlayerColorSource
import dev.brahmkshatriya.echo.app.ui.theme.SongItemTheme
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.kmpstorage.KmpStorage
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

private const val SETTINGS_NAMESPACE = "app_settings"
private const val KEY_APP_SETTINGS_JSON = "echo_app_settings_v1"
private const val KEY_THEME_SEED_IMAGE_B64 = "echo_theme_seed_image_v1"
private const val MAX_AUDIO_FADE_SECONDS = (MAX_AUDIO_FADE_DURATION_MS / 1_000L).toInt()
const val DEFAULT_SLEEP_TIMER_MINUTES = 5
private const val MIN_SLEEP_TIMER_MINUTES = 1
private const val MAX_SLEEP_TIMER_MINUTES = 24 * 60
const val MIN_UI_ZOOM_PERCENT = 50
const val MAX_UI_ZOOM_PERCENT = 200
const val DEFAULT_UI_ZOOM_PERCENT = 100
const val UI_ZOOM_PERCENT_STEP = 5

@Serializable
enum class AppThemeMode(val label: String) {
    System("System"),
    Light("Light"),
    Dark("Dark"),
}

@Serializable
enum class TrayIconColor(val label: String) {
    Colored("Colored"),
    White("White"),
    Black("Black"),
}

@Serializable
enum class AppThemeGenerator(val label: String) {
    Rainbow("Rainbow"),
    Content("Content"),
    TonalSpot("Tonal Spot"),
    Expressive("Expressive"),
    Echo("Echo"),
}

@Serializable
enum class AppThemeSeedSource(val label: String) {
    System("System"),
    Color("Color"),
    Image("Image"),
}

@Serializable
data class SerializablePaletteSwatch(
    val argb: Int,
    val population: Int,
)

data class ThemeSeedPreset(
    val label: String,
    val argb: Long,
)

val DefaultThemeSeedColors: List<ThemeSeedPreset> = listOf(
    ThemeSeedPreset("Echo Blue", 0xFF22BBFFL),
    ThemeSeedPreset("Indigo", 0xFF6366F1L),
    ThemeSeedPreset("Violet", 0xFF8B5CF6L),
    ThemeSeedPreset("Rose", 0xFFEC4899L),
    ThemeSeedPreset("Crimson", 0xFFEF4444L),
    ThemeSeedPreset("Coral", 0xFFF97316L),
    ThemeSeedPreset("Amber", 0xFFEAB308L),
    ThemeSeedPreset("Emerald", 0xFF10B981L),
    ThemeSeedPreset("Teal", 0xFF14B8A6L),
)

@Serializable
enum class DynamicPageColorMode(
    val label: String,
    val summary: String,
) {
    ColorSource("Color Source", "Stick to your theme color"),
    PageArtwork("Page Artwork", "Match each page's artwork"),
    PlayerArtwork("Player Artwork", "Whole app matches what's playing"),
}

@Serializable
enum class StreamQualityPreference(
    val label: String,
    val summary: String,
) {
    Auto("Auto", "Matches your connection"),
    Highest("Highest", "Best quality, RIP data"),
    Balanced("Balanced", "Good enough for most ears"),
    Lowest("Data saver", "Crunchy, saves data"),
}

@Serializable
enum class ReplayGainMode(
    val label: String,
    val summary: String,
) {
    Off("Off", "Raw, untouched volume"),
    Auto("Auto", "Album gain in albums, track gain elsewhere"),
    Track("Track", "Same loudness for every track"),
    Album("Album", "Keep album dynamics intact"),
}

@Serializable
data class AppSettingsSnapshot(
    val themeMode: AppThemeMode = AppThemeMode.System,
    val useCustomTheme: Boolean = false,
    val themeSeedSource: AppThemeSeedSource = AppThemeSeedSource.Color,
    val themeGenerator: AppThemeGenerator = AppThemeGenerator.Echo,
    val dynamicPageColorMode: DynamicPageColorMode = DynamicPageColorMode.PageArtwork,
    val customSeedArgb: Long = 0xFF22BBFFL,
    val seedImageSwatches: List<SerializablePaletteSwatch> = emptyList(),
    val seedImageName: String? = null,
    val amoledEnabled: Boolean = false,
    val songItemTheme: SongItemTheme = SongItemTheme.Colorful,
    val wavyTimelineEnabled: Boolean = true,
    val playerColorSource: PlayerColorSource = PlayerColorSource.CoverArt,
    val kineticShapesEnabled: Boolean = true,
    val bouncyAnimationsEnabled: Boolean = true,
    val motionEffectsEnabled: Boolean = true,
    val streamQuality: StreamQualityPreference = StreamQualityPreference.Highest,
    val autoStartRadio: Boolean = true,
    val autoSkipUnplayableTracks: Boolean = true,
    val keepPlayerQueue: Boolean = true,
    val stopPlayerOnTaskRemoved: Boolean = false,
    val audioFadeSeconds: Int = 0,
    val replayGainMode: ReplayGainMode = ReplayGainMode.Auto,
    val replayGainPreampDb: Int = 0,
    val replayGainFallbackPreampDb: Int = 0,
    val replayGainPreventClipping: Boolean = true,
    val preferredPlayerExtensionId: String? = null,
    val sleepTimerMinutes: Int = DEFAULT_SLEEP_TIMER_MINUTES,
    val systemTrayEnabled: Boolean = true,
    val trayIconColor: TrayIconColor = TrayIconColor.Colored,
    val nativeTitleBar: Boolean = false,
    val uiZoomPercent: Int = DEFAULT_UI_ZOOM_PERCENT,
) {
    val uiZoomMultiplier: Float
        get() = uiZoomPercent.coerceIn(MIN_UI_ZOOM_PERCENT, MAX_UI_ZOOM_PERCENT) / 100f

    fun sanitized(): AppSettingsSnapshot = copy(
        audioFadeSeconds = audioFadeSeconds.coerceIn(0, MAX_AUDIO_FADE_SECONDS),
        replayGainPreampDb = replayGainPreampDb.coerceIn(MIN_REPLAY_GAIN_PREAMP_DB, MAX_REPLAY_GAIN_PREAMP_DB),
        replayGainFallbackPreampDb = replayGainFallbackPreampDb.coerceIn(
            MIN_REPLAY_GAIN_PREAMP_DB,
            MAX_REPLAY_GAIN_PREAMP_DB,
        ),
        sleepTimerMinutes = sleepTimerMinutes.coerceIn(MIN_SLEEP_TIMER_MINUTES, MAX_SLEEP_TIMER_MINUTES),
        uiZoomPercent = uiZoomPercent.coerceIn(MIN_UI_ZOOM_PERCENT, MAX_UI_ZOOM_PERCENT),
    )
}

@Stable
class AppSettingsStore(
    storage: KmpStorage,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private sealed interface SeedImageWrite {
        data object Unchanged : SeedImageWrite
        data class Put(val encodedBase64: String) : SeedImageWrite
        data object Remove : SeedImageWrite
    }

    private val persistLock = Mutex()
    @Volatile
    private var latestSnapshotToPersist: AppSettingsSnapshot = AppSettingsSnapshot()
    @Volatile
    private var pendingSeedImageWrite: SeedImageWrite = SeedImageWrite.Unchanged
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val kv = storage.keyValue(SETTINGS_NAMESPACE)

    var snapshot by mutableStateOf(AppSettingsSnapshot())
        private set

    var seedImageBytes by mutableStateOf<ByteArray?>(null)
        private set

    var loaded by mutableStateOf(false)
        private set

    var persistLocally: Boolean = true
    var onLocalSnapshotChanged: ((AppSettingsSnapshot) -> Unit)? = null

    fun applyRemoteSnapshot(remote: AppSettingsSnapshot) {
        val sanitized = remote.sanitized()
        snapshot = sanitized
        latestSnapshotToPersist = sanitized
        loaded = true
    }

    suspend fun <T> runDetached(block: suspend CoroutineScope.() -> T): T =
        scope.async(block = block).await()

    suspend fun load() {
        val raw = runCatchingNonCancellation {
            kv.getString(KEY_APP_SETTINGS_JSON)
        }.getOrNull()
        if (!raw.isNullOrBlank()) {
            runCatchingNonCancellation { json.decodeFromString(AppSettingsSnapshot.serializer(), raw) }
                .getOrNull()
                ?.sanitized()
                ?.let { decoded ->
                    snapshot = decoded
                    latestSnapshotToPersist = decoded
                }
        }
        val imageB64 = runCatchingNonCancellation {
            kv.getString(KEY_THEME_SEED_IMAGE_B64)
        }.getOrNull()
        if (!imageB64.isNullOrBlank()) {
            seedImageBytes = runCatchingNonCancellation { Base64.decode(imageB64) }.getOrNull()
        }
        loaded = true
    }

    fun update(transform: (AppSettingsSnapshot) -> AppSettingsSnapshot) {
        val next = transform(snapshot).sanitized()
        if (next == snapshot) return
        snapshot = next
        persist(next)
    }

    fun setSeedImage(
        fileName: String,
        thumbnailBytes: ByteArray,
        swatches: List<SerializablePaletteSwatch>,
    ) {
        seedImageBytes = thumbnailBytes
        val encodedImage = Base64.encode(thumbnailBytes)
        val next = snapshot.copy(
            useCustomTheme = true,
            themeSeedSource = AppThemeSeedSource.Image,
            seedImageName = fileName,
            seedImageSwatches = swatches,
        )
        snapshot = next
        persist(next, SeedImageWrite.Put(encodedImage))
    }

    fun clearSeedImage() {
        seedImageBytes = null
        val nextSource = if (snapshot.themeSeedSource == AppThemeSeedSource.Image) {
            AppThemeSeedSource.Color
        } else {
            snapshot.themeSeedSource
        }
        val next = snapshot.copy(
            themeSeedSource = nextSource,
            seedImageName = null,
            seedImageSwatches = emptyList(),
        )
        snapshot = next
        persist(next, SeedImageWrite.Remove)
    }

    fun resetToDefaults() {
        val defaults = AppSettingsSnapshot()
        snapshot = defaults
        seedImageBytes = null
        persist(defaults, SeedImageWrite.Remove)
    }

    fun exportJson(): String = json.encodeToString(AppSettingsSnapshot.serializer(), snapshot)

    fun importJsonWithSeedImage(raw: String, restoredSeedImage: ByteArray?): Result<Unit> = runCatching {
        val decoded = json.decodeFromString(AppSettingsSnapshot.serializer(), raw).sanitized()
        val hasRestoredImage = restoredSeedImage != null && restoredSeedImage.isNotEmpty()
        val effective = if (!hasRestoredImage && decoded.themeSeedSource == AppThemeSeedSource.Image) {
            decoded.copy(
                themeSeedSource = AppThemeSeedSource.Color,
                seedImageName = null,
                seedImageSwatches = emptyList(),
            )
        } else {
            decoded
        }
        snapshot = effective
        if (hasRestoredImage) {
            seedImageBytes = restoredSeedImage.copyOf()
            persist(effective, SeedImageWrite.Put(Base64.encode(restoredSeedImage)))
        } else {
            seedImageBytes = null
            persist(effective, SeedImageWrite.Remove)
        }
    }

    private fun persist(
        value: AppSettingsSnapshot,
        seedImageWrite: SeedImageWrite = SeedImageWrite.Unchanged,
    ) {
        latestSnapshotToPersist = value
        onLocalSnapshotChanged?.invoke(value)
        if (!persistLocally) {
            if (seedImageWrite is SeedImageWrite.Unchanged) return
        }
        if (seedImageWrite !is SeedImageWrite.Unchanged) {
            pendingSeedImageWrite = seedImageWrite
        }
        scope.launch {
            persistLock.withLock {
                try {
                    val imageWrite = pendingSeedImageWrite
                    if (imageWrite !is SeedImageWrite.Unchanged) {
                        pendingSeedImageWrite = SeedImageWrite.Unchanged
                    }
                    when (imageWrite) {
                        SeedImageWrite.Unchanged -> Unit
                        is SeedImageWrite.Put -> kv.putString(KEY_THEME_SEED_IMAGE_B64, imageWrite.encodedBase64)
                        SeedImageWrite.Remove -> kv.remove(KEY_THEME_SEED_IMAGE_B64)
                    }
                    if (!persistLocally) return@withLock
                    val currentToWrite = latestSnapshotToPersist
                    val encoded = withContext(Dispatchers.Default) {
                        json.encodeToString(AppSettingsSnapshot.serializer(), currentToWrite)
                    }
                    kv.putString(KEY_APP_SETTINGS_JSON, encoded)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Ignore transient storage write failure; in-memory state stays applied.
                }
            }
        }
    }
}

private val AppSettingsReaderJson = Json { ignoreUnknownKeys = true }

internal suspend fun loadAppSettingsSnapshot(storage: KmpStorage): AppSettingsSnapshot {
    return try {
        val raw = storage.keyValue(SETTINGS_NAMESPACE).getString(KEY_APP_SETTINGS_JSON)
        if (raw.isNullOrBlank()) {
            AppSettingsSnapshot()
        } else {
            AppSettingsReaderJson.decodeFromString(AppSettingsSnapshot.serializer(), raw).sanitized()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        AppSettingsSnapshot()
    }
}

fun createAppSettingsStore(
    extensions: ExtensionComponent,
): AppSettingsStore = AppSettingsStore(storage = extensions.storage)
