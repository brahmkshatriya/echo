package dev.brahmkshatriya.echo.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import okio.FileSystem

internal fun createIosFileUriImageFetcher(): OkioFileUriImageFetcher =
    OkioFileUriImageFetcher(fileSystem = FileSystem.SYSTEM, ioDispatcher = Dispatchers.IO)
