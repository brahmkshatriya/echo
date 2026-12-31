package dev.brahmkshatriya.echo.app.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.createPlatformKmpStorage

val AppSettingsSnapshot.customSeedColor: Color
    get() = Color(customSeedArgb)

val LocalAppSettings = compositionLocalOf<AppSettingsStore?> { null }

val LocalTrayIconSupported = compositionLocalOf { false }

val LocalNativeTitleBarSupported = compositionLocalOf { false }

@Composable
internal fun rememberAppSettingsStore(
    storage: KmpStorage? = null,
    appId: String = "dev.brahmkshatriya.echo",
): AppSettingsStore {
    val store = remember(storage, appId) {
        AppSettingsStore(storage = storage ?: createPlatformKmpStorage(appId))
    }
    LaunchedEffect(store) {
        store.load()
    }
    return store
}
