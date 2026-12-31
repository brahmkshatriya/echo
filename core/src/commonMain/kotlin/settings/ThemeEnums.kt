package dev.brahmkshatriya.echo.app.ui.theme

import kotlinx.serialization.Serializable

@Serializable
enum class SongItemTheme { Colorful, Surface, Shader }

@Serializable
enum class PlayerColorSource(val label: String) {
    CoverArt("Cover Art"),
    AppColors("App Colors"),
}
