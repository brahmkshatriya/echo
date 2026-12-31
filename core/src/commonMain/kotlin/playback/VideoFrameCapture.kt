package dev.brahmkshatriya.echo.app.playback

/**
 * Platform-specific headless video frame capture handle returned by a [PlayerDeck] when streaming
 * video frames across processes (e.g., from headless `echo --core` into `echo --ui` over SHM).
 */
expect interface PlatformVideoFrameCapture : AutoCloseable
