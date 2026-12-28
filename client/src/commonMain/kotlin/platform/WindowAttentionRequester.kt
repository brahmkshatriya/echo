package dev.brahmkshatriya.echo.app.platform

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Platform hook to bring Echo into focus or request user attention when an interactive extension
 * prompt (such as an interactive WebView) opens while the app window is not focused.
 */
interface WindowAttentionRequester {
    fun requestAttention(reason: String? = null)
    fun clearAttention() {}
}

val LocalWindowAttentionRequester = staticCompositionLocalOf<WindowAttentionRequester?> { null }
