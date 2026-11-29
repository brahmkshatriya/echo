package dev.brahmkshatriya.echo.app.platform

import androidx.compose.ui.graphics.Path

/** Expand a filled outline by a measured distance, with rounded outer joins. */
internal expect fun platformOutsetProgressButtonPath(path: Path, distance: Float): Path
