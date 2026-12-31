package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.kmpstorage.KmpStorage

internal actual suspend fun readBackupDatabaseFiles(
    storage: KmpStorage,
    prefixes: List<String>,
): Map<String, ByteArray> = emptyMap()

internal actual suspend fun replaceBackupDatabaseFiles(
    storage: KmpStorage,
    prefixes: List<String>,
    files: Map<String, ByteArray>,
) = Unit
