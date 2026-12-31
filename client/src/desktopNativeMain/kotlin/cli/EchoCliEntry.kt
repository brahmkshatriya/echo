package dev.brahmkshatriya.echo.app.cli

import dev.brahmkshatriya.echo.app.extensions.ECHO_CLI_COMMAND
import dev.brahmkshatriya.echo.app.extensions.ECHO_CLI_FLAG
import dev.brahmkshatriya.echo.core.EchoCoreClient
import dev.brahmkshatriya.echo.core.coreHasGraphicalDisplay
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.cli.CliConsole
import kotlinx.coroutines.runBlocking

/**
 * Unified desktop CLI & interactive TUI entrypoint (`echoapp --cli [...]`).
 *
 * Connects to any active `echo-core` daemon (or spawns one with `--no-tray` by default, or tray ON
 * if `--background` / `--tray` is passed and tray is supported in this environment).
 */
object EchoCliEntry {
    fun isCliMode(args: Array<String>): Boolean = args.any { it == ECHO_CLI_FLAG }

    fun run(rawArgs: Array<String>): Int {
        val options = parseGlobalCliOptions(rawArgs)
        val console = CliConsole()
        if (options.showHelp) {
            console.println(echoFullCliUsage())
            return 0
        }

        val isDaemonQuit = options.subcommandArgs.size >= 2 &&
            options.subcommandArgs[0].equals("daemon", ignoreCase = true) &&
            options.subcommandArgs[1].lowercase() in setOf("quit", "stop", "shutdown")
        if (isDaemonQuit) {
            return runBlocking { quitExistingDaemonOnly(console, options.json) }
        }

        val interactiveTui = options.subcommandArgs.isEmpty()
        if (interactiveTui && !console.isInteractive) {
            console.error("TUI needs a real terminal (TTY). Pass a command or `--help`.")
            console.println(echoFullCliUsage())
            return 2
        }

        return runBlocking {
            val wantTray = options.keepBackground == true
            val attached = EchoCoreClient.ensureCoreAndAttachCli(
                enableTray = wantTray,
                canRenderUi = coreHasGraphicalDisplay(),
            )
            if (attached == null) {
                console.error("Could not start or reach echo-core.")
                return@runBlocking 1
            }
            val connection = attached.first
            val spawnedNewCore = attached.second
            val ctx = CliRuntimeContext(
                connection = connection,
                spawnedNewCore = spawnedNewCore,
                options = options,
                console = console,
                interactiveTuiMode = interactiveTui,
            )
            try {
                ctx.client.initialize()
                ctx.refreshStatusFromCore()
                if (wantTray && !spawnedNewCore) {
                    // User explicitly asked for tray/background on an existing core
                    ctx.client.setTrayEnabled(true)
                    ctx.trayActive = true
                }
                if (interactiveTui) {
                    runEchoTui(ctx)
                    0
                } else {
                    dispatchCliSubcommand(ctx, options.subcommandArgs)
                }
            } finally {
                val shouldKeepCore = ctx.keepCoreRunningOnExit ||
                    (interactiveTui && ctx.playback.isPlaying && options.keepBackground != false)
                val autoEnableTray = shouldKeepCore &&
                    options.keepBackground != false &&
                    ctx.explicitTrayOverride != false &&
                    ctx.traySupported &&
                    !ctx.trayActive
                if (autoEnableTray) {
                    runCatchingNonCancellation { ctx.client.setTrayEnabled(true) }
                }
                ctx.close()
                if (!shouldKeepCore && spawnedNewCore) {
                    connection.client.shutdownCoreAndClose()
                } else {
                    connection.client.close()
                }
            }
        }
    }

    internal suspend fun dispatchCliSubcommand(
        ctx: CliRuntimeContext,
        args: List<String>,
    ): Int {
        val cmd = args.firstOrNull()?.lowercase() ?: return 0
        val rest = args.drop(1)
        if (cmd == "help" || cmd == "-h" || cmd == "--help") {
            ctx.console.println(echoFullCliUsage())
            return 0
        }
        return when (cmd) {
            "play", "pause", "toggle", "stop", "next", "prev", "previous",
            "seek", "volume", "vol", "mute", "shuffle", "repeat", "status", "queue", "radio",
            -> handlePlaybackSubcommand(ctx, cmd, rest)

            "home", "library", "search", "info", "lyrics", "chapters", "subtitles",
            "like", "save", "follow", "playlist",
            -> handleMediaSubcommand(ctx, cmd, rest)

            "ext", "extension", "extensions", "auth", "settings", "audio-outputs", "outputs", "daemon",
            -> handleExtensionAndSystemSubcommand(ctx, cmd, rest)

            else -> {
                ctx.console.error("No clue what '$cmd' means. Try `$ECHO_CLI_COMMAND --help`.")
                2
            }
        }
    }

    private suspend fun quitExistingDaemonOnly(console: CliConsole, json: Boolean): Int {
        val existing = EchoCoreClient.connectExisting()
        if (existing == null) {
            if (json) console.println("""{"stopped":false,"reason":"not_running"}""")
            else console.println("echo-core isn't running.")
            return 0
        }
        existing.shutdownCoreAndClose()
        if (json) console.println("""{"stopped":true}""")
        else console.println("Stopped echo-core.")
        return 0
    }
}

private fun parseGlobalCliOptions(rawArgs: Array<String>): CliGlobalOptions {
    var json = false
    var keepBackground: Boolean? = null
    var extensionId: String? = null
    var showHelp = false
    val rest = mutableListOf<String>()

    var i = 0
    var seenSubcommand = false
    var passthroughAll = false
    while (i < rawArgs.size) {
        val arg = rawArgs[i]
        i++
        if (passthroughAll) {
            rest += arg
            continue
        }
        if (arg == "--") {
            passthroughAll = true
            if (seenSubcommand) rest += arg
            continue
        }
        if (!seenSubcommand && arg == ECHO_CLI_FLAG) continue
        if (arg == "--json") {
            json = true
            continue
        }
        if (!seenSubcommand && (arg == "--background" || arg == "--bg" || arg == "--tray")) {
            keepBackground = true
            continue
        }
        if (!seenSubcommand && (arg == "--no-background" || arg == "--no-tray")) {
            keepBackground = false
            continue
        }
        if (!seenSubcommand && (arg == "--ext" || arg == "-e") && i < rawArgs.size) {
            extensionId = rawArgs[i++]
            continue
        }
        if (!seenSubcommand && arg.startsWith("--ext=")) {
            extensionId = arg.substringAfter('=')
            continue
        }
        if (!seenSubcommand && (arg == "-h" || arg == "--help")) {
            showHelp = true
            continue
        }
        if (!arg.startsWith("-")) seenSubcommand = true
        rest += arg
    }
    return CliGlobalOptions(
        json = json,
        keepBackground = keepBackground,
        extensionId = extensionId,
        showHelp = showHelp,
        subcommandArgs = rest,
    )
}

internal fun echoFullCliUsage(): String = """
    Echo CLI & TUI. Just a music player, now in your terminal.

    Usage: $ECHO_CLI_COMMAND [options] [command [args...]]

    Run with no command to open the TUI.

    Options:
      --json                   JSON output
      --background, --tray     Keep echo-core alive in the tray
      --no-background          Shut down a freshly started echo-core on exit
      --ext <id>               Target a specific extension
      -h, --help               Show this help

    Playback:
      play [file|url|query] [--no-wait]  Resume, play files/URL, or search & play
      pause | toggle | stop              Pause, toggle, or stop and clear queue
      next | prev                        Skip forward or back
      seek <sec|mm:ss|+10|-10>           Jump to time or nudge
      volume [0..100|+5|-5]              Get or set volume
      mute [on|off|toggle]               Mute or unmute
      shuffle [on|off|toggle]            Toggle shuffle
      repeat [off|all|one]               Get or set repeat
      status                             Now playing & daemon status
      queue [list|play N|clear]          Manage queue
      radio                              Start radio from current track

    Browse & Media:
      home | library [tab]               Browse Home or Library
      search <query> [--play]            Search (--play starts #1)
      info                               Current track details
      lyrics | chapters | subtitles      Inspect lyrics, chapters, or subtitles
      like | save | follow [on|off]      React to current track or artist
      playlist [list|create|delete]      Manage playlists

    Extensions & System:
      ext list | install <src> | uninstall <id>
      ext enable|disable|reload|select <id>
      ext updates | update [pkg|--all]
      ext stores [list|add <url>|remove <url>]
      ext permissions <id> [show|grant|revoke <files|nativeDriver>]
      ext settings <id> [list|get|set|action|export|import]
      ext ui <id> [surfaceId]            Open extension UI window (needs display)
      ext <id> <cmd> [args...]           Run extension CLI command
      auth status|login|switch|logout [...]
      settings [list|set <key> <value>]
      audio-outputs [list|select <id|default>]
      daemon [status|tray <on|off>|quit]
""".trimIndent()
