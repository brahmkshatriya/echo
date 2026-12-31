package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.EchoDsl
import dev.brahmkshatriya.echo.models.CliArgSpec
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CliOptionSpec
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.asException

/**
 * Host-provided interactive terminal session available to extension `cli { command(...) }` handlers.
 *
 * When invoked from Echo's interactive terminal CLI (`echoapp --cli ext <id> <cmd>`), these calls
 * stream output directly to the user's terminal and pause execution while awaiting user input.
 */
public interface EchoCliSession {
    /** Writes a line of text to standard output. */
    public suspend fun println(text: String = "")

    /** Writes a line of error/diagnostic text to standard error. */
    public suspend fun error(text: String)

    /**
     * Prompts the user for text input. Returns [default] when the session is non-interactive,
     * or `null` if cancelled (or if [default] is `null` in a non-interactive session).
     */
    public suspend fun prompt(
        label: String,
        default: String? = null,
        secret: Boolean = false,
    ): String?

    /**
     * Prompts the user for a yes/no confirmation, falling back to [default] when non-interactive.
     */
    public suspend fun confirm(
        message: String,
        default: Boolean = false,
    ): Boolean

    /**
     * Prompts the user to pick one option from [options], returning the chosen [CliChoiceOption.id]
     * or `null` if cancelled or non-interactive.
     */
    public suspend fun choose(
        title: String,
        options: List<CliChoiceOption>,
    ): String?
}

/** Fallback [EchoCliSession] used when no interactive CLI client is attached. */
public object NonInteractiveEchoCliSession : EchoCliSession {
    override suspend fun println(text: String): Unit = Unit
    override suspend fun error(text: String): Unit = Unit
    override suspend fun prompt(label: String, default: String?, secret: Boolean): String? = default
    override suspend fun confirm(message: String, default: Boolean): Boolean = default
    override suspend fun choose(title: String, options: List<CliChoiceOption>): String? = null
}

/**
 * Convenience accessor over parsed CLI arguments passed to a `cli { command(...) }` handler.
 */
public class CliArgs internal constructor(
    public val input: CliCommandInput,
    private val optionDefaults: Map<String, String> = emptyMap(),
) {
    public val command: String get() = input.command
    public val positional: List<String> get() = input.positional
    public val rawArgs: List<String> get() = input.rawArgs

    public fun arg(index: Int): String? = input.positional.getOrNull(index)

    public fun requireArg(index: Int, name: String = "arg$index"): String =
        input.positional.getOrNull(index)?.takeIf(String::isNotBlank)
            ?: throw EchoError.Custom("cli-missing-arg", "Missing required argument <$name>").asException()

    public fun option(name: String): String? =
        input.options[name] ?: optionDefaults[name]

    public fun flag(name: String): Boolean =
        name in input.flags || input.options[name]?.equals("true", ignoreCase = true) == true
}

/**
 * Execution receiver inside a `cli { command(...) { handle { ... } } }` block.
 */
@EchoDsl
public interface CliExecutionScope : EchoServices {
    /** Active host CLI session for printing and prompting. */
    public val cli: EchoCliSession

    public suspend fun println(text: String = ""): Unit = cli.println(text)
    public suspend fun error(text: String): Unit = cli.error(text)
    public suspend fun prompt(label: String, default: String? = null, secret: Boolean = false): String? =
        cli.prompt(label, default, secret)

    public suspend fun confirm(message: String, default: Boolean = false): Boolean =
        cli.confirm(message, default)

    public suspend fun choose(title: String, options: List<CliChoiceOption>): String? =
        cli.choose(title, options)
}

/**
 * Builder scope for defining a single extension CLI command inside `cli { command(...) { ... } }`.
 */
@EchoDsl
public interface CliCommandBuilderScope {
    public fun arg(
        name: String,
        description: String = "",
        required: Boolean = true,
        vararg: Boolean = false,
    )

    public fun flag(
        name: String,
        shortName: String? = null,
        description: String = "",
    )

    public fun option(
        name: String,
        shortName: String? = null,
        description: String = "",
        defaultValue: String? = null,
    )

    public fun alias(vararg names: String)

    public fun handle(handler: suspend CliExecutionScope.(CliArgs) -> CliCommandResult)

    public fun run(handler: suspend CliExecutionScope.(CliArgs) -> Unit) {
        handle { args ->
            handler(args)
            CliCommandResult(exitCode = 0)
        }
    }
}

/**
 * Registration scope exposed via [EchoScope.cli] for interactive CLI subcommands
 * (`echoapp --cli ext <id> <command>`).
 *
 * - **Inside [command]:** declare [CliCommandBuilderScope.arg], [CliCommandBuilderScope.option],
 *   [CliCommandBuilderScope.flag], [CliCommandBuilderScope.alias], and either
 *   [CliCommandBuilderScope.run] or [CliCommandBuilderScope.handle]
 * - **Inside `run` / `handle`:** access [CliExecutionScope] (`println`, `error`, `prompt`,
 *   `confirm`, `choose`, plus all [EchoServices]) and parsed [CliArgs]
 *
 * ```kotlin
 * cli {
 *     command("sync", "Sync local cache") {
 *         arg("folder", description = "Optional folder filter", required = false)
 *         flag("force", shortName = "f", description = "Rebuild from scratch")
 *         option("limit", shortName = "n", defaultValue = "50")
 *         alias("s")
 *         run { args ->
 *             val folder = args.arg(0) ?: "all"
 *             val limit = args.option("limit")
 *             if (args.flag("force") && !confirm("Rebuild $folder?")) return@run
 *             println("Synced $folder (limit=$limit)")
 *         }
 *     }
 * }
 * ```
 *
 * @see EchoScope.cli
 * @see CliCommandBuilderScope
 * @see CliExecutionScope
 * @see CliArgs
 * @see CliCommandResult
 */
@EchoDsl
public interface CliFeatureScope : EchoServices {
    /** Registers a CLI subcommand [name] configured via [CliCommandBuilderScope]. See [CliFeatureScope]. */
    public fun command(
        name: String,
        description: String = "",
        block: CliCommandBuilderScope.() -> Unit,
    )
}

internal class BoundCliExecutionScope(
    private val services: EchoServices,
    override val cli: EchoCliSession,
) : CliExecutionScope, EchoServices by services

internal data class RegisteredCliCommand(
    val spec: CliCommandSpec,
    val optionDefaults: Map<String, String>,
    val handler: suspend CliExecutionScope.(CliArgs) -> CliCommandResult,
)

private class CliCommandBuilder(
    private val name: String,
    private val description: String,
) : CliCommandBuilderScope {
    private val args = mutableListOf<CliArgSpec>()
    private val options = mutableListOf<CliOptionSpec>()
    private val aliases = linkedSetOf<String>()
    private var handler: (suspend CliExecutionScope.(CliArgs) -> CliCommandResult)? = null

    override fun arg(name: String, description: String, required: Boolean, vararg: Boolean) {
        val clean = name.trim()
        if (clean.isNotEmpty()) {
            args += CliArgSpec(clean, description, required, vararg)
        }
    }

    override fun flag(name: String, shortName: String?, description: String) {
        val clean = name.trim().trimStart('-')
        if (clean.isNotEmpty()) {
            options += CliOptionSpec(
                name = clean,
                shortName = shortName?.trim()?.trimStart('-')?.takeIf(String::isNotEmpty),
                description = description,
                isFlag = true,
            )
        }
    }

    override fun option(name: String, shortName: String?, description: String, defaultValue: String?) {
        val clean = name.trim().trimStart('-')
        if (clean.isNotEmpty()) {
            options += CliOptionSpec(
                name = clean,
                shortName = shortName?.trim()?.trimStart('-')?.takeIf(String::isNotEmpty),
                description = description,
                isFlag = false,
                defaultValue = defaultValue,
            )
        }
    }

    override fun alias(vararg names: String) {
        for (raw in names) {
            val clean = raw.trim().lowercase()
            if (clean.isNotEmpty() && clean != name) aliases += clean
        }
    }

    override fun handle(handler: suspend CliExecutionScope.(CliArgs) -> CliCommandResult) {
        this.handler = handler
    }

    fun build(dslErrors: MutableList<String>): RegisteredCliCommand? {
        val h = handler
        if (h == null) {
            dslErrors += "cli { command(\"$name\") } requires handle { ... } or run { ... }"
            return null
        }
        val defaults = options.mapNotNull { opt ->
            opt.defaultValue?.let { opt.name to it }
        }.toMap()
        return RegisteredCliCommand(
            spec = CliCommandSpec(
                name = name,
                description = description,
                aliases = aliases.toList(),
                args = args.toList(),
                options = options.toList(),
            ),
            optionDefaults = defaults,
            handler = h,
        )
    }
}

internal class CliRegistrar(
    private val services: EchoServices,
    private val cliSession: EchoCliSession,
    private val dslErrors: MutableList<String>,
) : CliFeatureScope, EchoServices by services {
    private val commands = linkedMapOf<String, RegisteredCliCommand>()
    private val aliasToName = linkedMapOf<String, String>()

    internal val specs: List<CliCommandSpec>
        get() = commands.values.map { it.spec }

    internal val hasCommands: Boolean
        get() = commands.isNotEmpty()

    override fun command(
        name: String,
        description: String,
        block: CliCommandBuilderScope.() -> Unit,
    ) {
        val clean = name.trim().lowercase()
        if (clean.isEmpty()) {
            dslErrors += "cli { command(...) } name must not be blank"
            return
        }
        val built = CliCommandBuilder(clean, description).apply(block).build(dslErrors) ?: return
        commands[clean] = built
        for (alias in built.spec.aliases) {
            aliasToName[alias] = clean
        }
    }

    internal suspend fun invoke(input: CliCommandInput): CliCommandResult {
        val normalized = input.command.trim().lowercase()
        val canonical = if (normalized in commands) normalized else aliasToName[normalized]
        val entry = canonical?.let(commands::get)
            ?: throw EchoError.NotSupported.asException("Unknown CLI command '${input.command}'")
        val scope = BoundCliExecutionScope(services, cliSession)
        val args = CliArgs(input = input.copy(command = entry.spec.name), optionDefaults = entry.optionDefaults)
        return entry.handler(scope, args)
    }
}
