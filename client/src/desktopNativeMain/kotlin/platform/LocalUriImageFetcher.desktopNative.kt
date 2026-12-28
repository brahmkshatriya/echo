package dev.brahmkshatriya.echo.app.platform

import dev.brahmkshatriya.echo.models.ImageSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.FileSystem

internal fun createDesktopFileUriImageFetcher(): OkioFileUriImageFetcher =
    OkioFileUriImageFetcher(fileSystem = FileSystem.SYSTEM, ioDispatcher = Dispatchers.IO)

internal actual suspend fun readLocalImageSourceBytes(
    uri: String,
    maxBytes: Int,
): ImageSource.Bytes? = readBoundedOkioImageSourceBytes(
    fileSystem = FileSystem.SYSTEM,
    ioDispatcher = Dispatchers.IO,
    uri = uri,
    maxBytes = maxBytes,
)
