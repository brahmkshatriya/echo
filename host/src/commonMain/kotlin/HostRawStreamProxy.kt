package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.SeekableByteStream

/**
 * Host-side loopback HTTP server exposing [SeekableByteStream] instances (`StreamMedia.Raw`) to
 * native player drivers (ExoPlayer, GStreamer, AVPlayer, Media Foundation) with HTTP `GET`/`HEAD`
 * and byte `Range` support.
 */
public interface HostRawStreamProxy : AutoCloseable {
    /** Registers [stream] for [deckId] and returns a loopback `http://127.0.0.1:<port>/...` URL. */
    public suspend fun register(
        deckId: String,
        stream: SeekableByteStream,
        mimeType: String,
    ): String

    /** Unregisters all raw stream routes owned by [deckId] and closes their underlying streams. */
    public suspend fun clearDeck(deckId: String)

    /** Stops the loopback server and releases all registered streams. */
    public suspend fun closeAsync()

    override fun close()
}

/**
 * Creates a platform [HostRawStreamProxy], or returns `null` on targets without loopback TCP
 * server sockets (such as browser WasmJS).
 */
public expect fun createHostRawStreamProxy(): HostRawStreamProxy?
