package dev.brahmkshatriya.echo.protocol

public const val ECHO_BRIDGE_PROTOCOL_VERSION: Int = 2

/**
 * Transport contract between Echo hosts and sandboxed Wasm guest extensions.
 *
 * Operations are carried as polymorphic CBOR requests ([EchoWireRequest], [EchoStreamRequest]) so new
 * capabilities and optional fields evolve without modifying this interface or manually numbering ops.
 */
public interface EchoWasmBridge {
    /** Performs version/capability negotiation and activates one extension in this instance. */
    public suspend fun handshake(request: ByteArray): ByteArray

    /** Executes a CBOR-encoded [EchoWireRequest] and returns a CBOR [WireEnvelope]. */
    public suspend fun invoke(request: ByteArray): ByteArray

    /**
     * Opens a streaming channel described by a CBOR-encoded [EchoStreamRequest].
     *
     * Returns a CBOR [WireEnvelope] containing [WireStreamOpenResponse] or a structured `EchoError`.
     */
    public suspend fun streamOpen(request: ByteArray): ByteArray

    /**
     * Reads up to [maxBytes] of raw bytes from an open stream [streamId].
     *
     * Returns a non-empty chunk while data is available, or an empty [ByteArray] at end-of-stream.
     */
    public suspend fun streamRead(streamId: Long, maxBytes: Int): ByteArray

    /**
     * Writes a raw chunk into an open stream [streamId] (host-to-guest or duplex input).
     *
     * Returns the number of bytes accepted.
     */
    public suspend fun streamWrite(streamId: Long, chunk: ByteArray): Int

    /**
     * Closes an open stream [streamId] with a reason code from [EchoStreamCloseReason].
     */
    public suspend fun streamClose(streamId: Long, reason: Int)
}
