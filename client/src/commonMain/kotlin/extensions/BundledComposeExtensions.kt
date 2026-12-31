package dev.brahmkshatriya.echo.app.extensions

import echo.client.generated.resources.Res

internal fun registerComposeBundledExtensionsLoader() {
    if (EchoBundledExtensionsRegistry.loader != null) return
    EchoBundledExtensionsRegistry.loader = {
        val indexText = runCatching {
            Res.readBytes("files/extensions/index.txt").decodeToString()
        }.getOrDefault("")
        indexText.lineSequence()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') }
            .map { fileName ->
                BuiltInExtensionArchive(
                    name = fileName,
                    loadBytes = { Res.readBytes("files/extensions/$fileName") },
                )
            }
            .toList()
    }
}
