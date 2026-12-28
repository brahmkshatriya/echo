package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.manifest.EchoPackageFormat

data class EchoCliCommand(
    val installTargets: List<String> = emptyList(),
    val uninstallTargets: List<String> = emptyList(),
    val playFiles: List<String> = emptyList(),
    val listExtensions: Boolean = false,
    val openGui: Boolean = false,
    val showHelp: Boolean = false,
    val openUrl: String? = null,
    val unknownOptions: List<String> = emptyList(),
    val missingValueOptions: List<String> = emptyList(),
) {
    val hasCliActions: Boolean
        get() = showHelp ||
            unknownOptions.isNotEmpty() ||
            missingValueOptions.isNotEmpty() ||
            installTargets.isNotEmpty() ||
            uninstallTargets.isNotEmpty() ||
            listExtensions
}

fun isLikelyLocalFilePath(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return false
    }
    if (trimmed.startsWith("file://", ignoreCase = true)) return true
    if (trimmed.startsWith("/") || trimmed.startsWith("./") || trimmed.startsWith("../") ||
        trimmed.startsWith("~/") || trimmed.startsWith("~\\") || trimmed.startsWith(".\\") ||
        trimmed.startsWith("..\\")
    ) {
        return true
    }
    if (trimmed.length >= 3 && trimmed[0].isLetter() && trimmed[1] == ':' &&
        (trimmed[2] == '\\' || trimmed[2] == '/')
    ) {
        return true
    }
    val lower = trimmed.lowercase()
    return EchoPackageFormat.fromFileName(lower) != null ||
        isPlayableAudioFile(lower) ||
        lower.endsWith(".zip") ||
        lower.endsWith(".json")
}

private fun isIncomingUrlArg(arg: String): Boolean {
    if (arg.startsWith("file://", ignoreCase = true)) return false
    val colon = arg.indexOf(':')
    return colon > 1 && !arg.startsWith("-") && arg.none(Char::isWhitespace)
}

fun parseEchoCliArgs(
    args: Array<String>,
    isExistingLocalFile: (String) -> Boolean = { false },
): EchoCliCommand {
    val installTargets = mutableListOf<String>()
    val uninstallTargets = mutableListOf<String>()
    val playFiles = mutableListOf<String>()
    val unknownOptions = mutableListOf<String>()
    val missingValueOptions = mutableListOf<String>()
    var listExtensions = false
    var openGui = false
    var showHelp = false
    var openUrl: String? = null
    var hasExplicitActionFlag = false
    var i = 0

    while (i < args.size) {
        val raw = args[i].trim()
        i++
        if (raw.isEmpty()) continue
        when {
            raw == "-h" || raw == "--help" -> {
                showHelp = true
            }
            raw == "--list-extensions" || raw == "--extensions" -> {
                listExtensions = true
                hasExplicitActionFlag = true
            }
            raw == "--open" -> {
                openGui = true
            }
            raw == "-i" || raw == "--install" || raw == "--install-extension" -> {
                hasExplicitActionFlag = true
                val value = args.getOrNull(i)?.trim().orEmpty()
                if (value.isEmpty() || value.startsWith("-")) {
                    missingValueOptions += raw
                } else {
                    installTargets += value
                    i++
                }
            }
            raw.startsWith("--install=") || raw.startsWith("--install-extension=") -> {
                hasExplicitActionFlag = true
                val value = raw.substringAfter('=').trim()
                if (value.isEmpty()) missingValueOptions += raw.substringBefore('=')
                else installTargets += value
            }
            raw == "-u" || raw == "--uninstall" || raw == "--uninstall-extension" -> {
                hasExplicitActionFlag = true
                val value = args.getOrNull(i)?.trim().orEmpty()
                if (value.isEmpty() || value.startsWith("-")) {
                    missingValueOptions += raw
                } else {
                    uninstallTargets += value
                    i++
                }
            }
            raw.startsWith("--uninstall=") || raw.startsWith("--uninstall-extension=") -> {
                hasExplicitActionFlag = true
                val value = raw.substringAfter('=').trim()
                if (value.isEmpty()) missingValueOptions += raw.substringBefore('=')
                else uninstallTargets += value
            }
            raw.startsWith("-") -> {
                unknownOptions += raw
            }
            isExistingLocalFile(raw) || isLikelyLocalFilePath(raw) -> {
                val baseName = raw.substringAfterLast('/').substringAfterLast('\\')
                if (EchoPackageFormat.fromFileName(baseName) == null && isPlayableAudioFile(baseName)) {
                    playFiles += raw
                    openGui = true
                } else {
                    installTargets += raw
                    if (!hasExplicitActionFlag) openGui = true
                }
            }
            openUrl == null && isIncomingUrlArg(raw) -> {
                openUrl = raw
            }
            else -> {
                unknownOptions += raw
            }
        }
    }

    return EchoCliCommand(
        installTargets = installTargets,
        uninstallTargets = uninstallTargets,
        playFiles = playFiles,
        listExtensions = listExtensions,
        openGui = openGui,
        showHelp = showHelp,
        openUrl = openUrl,
        unknownOptions = unknownOptions,
        missingValueOptions = missingValueOptions,
    )
}

fun echoCliUsage(programName: String = "echo"): String = """
    Usage: $programName [options] [file-or-url...]

    Pass local audio files (.mp3, .flac, .ogg, .opus, .m4a, .wav, ...),
    extension packages (.ewasm, .eso, .edll, .edylib, .edex), or URLs to open in Echo.

    Options:
      -i, --install <source>     Install or update extension(s) from a local file
                                 (.ewasm, .eso, .edll, .edylib, .edex, .zip, .json),
                                 URL, store URL, or repo shortcode (owner/repo, gh:..., gl:...).
                                 Repeatable.
      -u, --uninstall <id>       Uninstall a user-installed extension by extension ID or package ID.
                                 Repeatable.
          --list-extensions      List installed extensions.
          --open                 Also open (or focus) the Echo window after CLI actions.
      -h, --help                 Show this help message and exit.
""".trimIndent()
