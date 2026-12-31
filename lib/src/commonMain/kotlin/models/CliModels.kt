package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Positional argument descriptor for an extension CLI command registered via `cli { command(...) }`.
 */
@Serializable
public data class CliArgSpec(
    public val name: String,
    public val description: String = "",
    public val required: Boolean = true,
    public val vararg: Boolean = false,
)

/**
 * Named flag (`--flag`) or value option (`--opt value`) descriptor for an extension CLI command.
 */
@Serializable
public data class CliOptionSpec(
    public val name: String,
    public val shortName: String? = null,
    public val description: String = "",
    public val isFlag: Boolean = false,
    public val defaultValue: String? = null,
)

/**
 * Schema metadata for an extension CLI command advertised during handshake.
 */
@Serializable
public data class CliCommandSpec(
    public val name: String,
    public val description: String = "",
    public val aliases: List<String> = emptyList(),
    public val args: List<CliArgSpec> = emptyList(),
    public val options: List<CliOptionSpec> = emptyList(),
)

/**
 * Single selectable entry presented by `cli.choose(...)` during an interactive extension CLI command.
 */
@Serializable
public data class CliChoiceOption(
    public val id: String,
    public val label: String,
    public val detail: String? = null,
)

/**
 * Parsed invocation payload sent to an extension's `cli { command(...) }` handler.
 */
@Serializable
public data class CliCommandInput(
    public val command: String,
    public val positional: List<String> = emptyList(),
    public val options: Map<String, String> = emptyMap(),
    public val flags: Set<String> = emptySet(),
    public val rawArgs: List<String> = emptyList(),
)

/**
 * Structured completion result returned by an extension CLI command.
 * See [CliFeatureScope][dev.brahmkshatriya.echo.dsl.CliFeatureScope] for an example.
 *
 * @property exitCode Process-style exit code (`0` for success, non-zero on failure).
 * @property message Optional final status message printed when the command finishes.
 * @property dataJson Optional JSON payload emitted directly when the CLI runs with `--json`.
 * @see dev.brahmkshatriya.echo.dsl.CliFeatureScope
 */
@Serializable
public data class CliCommandResult(
    public val exitCode: Int = 0,
    public val message: String? = null,
    public val dataJson: String? = null,
)
