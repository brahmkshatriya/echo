package dev.brahmkshatriya.echo.core

import dev.brahmkshatriya.echo.app.extensions.BuiltInExtensionArchive
import dev.brahmkshatriya.echo.app.extensions.resolveDesktopResourceRoot
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingRegularFile
import dev.brahmkshatriya.echo.app.platform.desktopPathSeparator

fun desktopBuiltInExtensionArchives(): List<BuiltInExtensionArchive> {
    val extDir = findBundledDesktopExtensionsDir() ?: return emptyList()
    val sep = desktopPathSeparator()
    val indexText = coreReadBytesFile("$extDir${sep}index.txt")?.decodeToString() ?: return emptyList()
    return indexText.lineSequence()
        .map(String::trim)
        .filter { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') }
        .mapNotNull { fileName ->
            val path = "$extDir$sep$fileName"
            if (!desktopIsExistingRegularFile(path)) return@mapNotNull null
            BuiltInExtensionArchive(
                name = fileName,
                loadBytes = { coreReadBytesFile(path) ?: error("Missing bundled extension: $path") },
            )
        }
        .toList()
}

private fun findBundledDesktopExtensionsDir(): String? =
    bundledDesktopExtensionDirCandidates().firstOrNull { dir ->
        val sep = desktopPathSeparator()
        desktopIsExistingRegularFile("$dir${sep}index.txt")
    }

private fun bundledDesktopExtensionDirCandidates(): List<String> {
    val sep = desktopPathSeparator()
    return buildList {
        resolveDesktopResourceRoot()?.let { root ->
            add("$root${sep}composeResources${sep}echo.client.generated.resources${sep}files${sep}extensions")
            add("$root${sep}composeResources${sep}echo.desktop.generated.resources${sep}files${sep}extensions")
            add("$root${sep}files${sep}extensions")
            add("$root${sep}extensions")
        }
        coreCurrentExecutablePath()?.let { exe ->
            val dir = exe.substringBeforeLast('/').substringBeforeLast('\\')
            if (dir.isNotEmpty()) {
                add("$dir${sep}resources${sep}composeResources${sep}echo.client.generated.resources${sep}files${sep}extensions")
                add("$dir${sep}resources${sep}composeResources${sep}echo.desktop.generated.resources${sep}files${sep}extensions")
                add("$dir${sep}extensions")
            }
        }
    }
}
