package dev.brahmkshatriya.echo.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.problems.Problems

internal data class EchoDslIssue(
    val id: String,
    val message: String,
    val solution: String,
    val lineHint: String? = null,
)

internal data class EchoExtensionValidationInput(
    val id: String,
    val displayName: String,
    val icon: String?,
)

internal object EchoDslValidator {
    fun collectIssues(echoExt: EchoExtensionRepoConfig<*>): List<EchoDslIssue> = collectIssues(
        packageId = echoExt.packageId.orNull,
        version = echoExt.version.orNull,
        versionCode = echoExt.versionCode.orNull ?: 0,
        minEchoVersion = echoExt.minEchoVersion.orNull,
        extensions = echoExt.declaredExtensions.entries.map { (key, value) ->
            EchoExtensionValidationInput(
                id = key,
                displayName = value.name.orNull.orEmpty(),
                icon = value.icon.orNull,
            )
        },
    )

    fun collectIssues(
        packageId: String?,
        version: String?,
        versionCode: Int,
        minEchoVersion: String?,
        extensions: List<EchoExtensionValidationInput>,
    ): List<EchoDslIssue> = buildList {
        validatePackageId(packageId, this)
        validateVersion(version, this)
        if (versionCode <= 0) {
            add(
                EchoDslIssue(
                    id = "invalid-version-code",
                    message = "Echo: `echoExtensionRepo { versionCode = $versionCode }` must be a positive integer (>= 1).",
                    solution = "Set `versionCode` to `1` or higher inside `echoExtensionRepo { ... }`.",
                    lineHint = "versionCode",
                ),
            )
        }
        val cleanMinEcho = minEchoVersion?.trim().orEmpty()
        if (cleanMinEcho.isEmpty()) {
            add(
                EchoDslIssue(
                    id = "blank-min-echo-version",
                    message = "Echo: `echoExtensionRepo { minEchoVersion = ... }` cannot be blank.",
                    solution = "Set `minEchoVersion` to a valid version (e.g. `\"0.0.1\"`), or omit it to use the default.",
                    lineHint = "minEchoVersion",
                ),
            )
        }
        if (extensions.isEmpty()) {
            add(
                EchoDslIssue(
                    id = "missing-extensions",
                    message = "Echo: At least one `extension(\"<id>\") { ... }` must be declared inside `echoExtensionRepo { ... }`.",
                    solution = "Add `extension(\"my_ext\") { name = \"My Extension\" }` inside `echoExtensionRepo { ... }` matching your `@Extension(\"my_ext\")` Kotlin declaration.",
                ),
            )
        } else {
            extensions.forEach { ext -> validateExtensionEntry(ext, this) }
        }
    }

    private fun validatePackageId(raw: String?, out: MutableList<EchoDslIssue>) {
        val packageId = raw?.trim().orEmpty()
        if (packageId.isEmpty()) {
            out += EchoDslIssue(
                id = "missing-package-id",
                message = "Echo: `echoExtensionRepo { packageId = ... }` is required (e.g. `packageId = \"com.example.myextension\"`).",
                solution = "Set `packageId` inside the `echoExtensionRepo { ... }` block in build.gradle.kts.",
            )
            return
        }
        if (!isSafeIdentifier(packageId)) {
            out += EchoDslIssue(
                id = "invalid-package-id",
                message = "Echo: `echoExtensionRepo { packageId = \"$packageId\" }` contains forbidden whitespace, path, or scope characters.",
                solution = "Use a reverse-DNS identifier without spaces, `/`, `\\`, `:`, or `..`, such as `com.example.myextension`.",
                lineHint = "packageId",
            )
        }
    }

    private fun validateVersion(raw: String?, out: MutableList<EchoDslIssue>) {
        val version = raw?.trim().orEmpty()
        if (version.isEmpty() || version == Project.DEFAULT_VERSION) {
            out += EchoDslIssue(
                id = "missing-version",
                message = "Echo: `echoExtensionRepo { version = ... }` (or top-level `project.version`) is required.",
                solution = "Set `version = \"1.0.0\"` inside the `echoExtensionRepo { ... }` block or at the top level of build.gradle.kts.",
            )
        }
    }

    private fun validateExtensionEntry(
        ext: EchoExtensionValidationInput,
        out: MutableList<EchoDslIssue>,
    ) {
        if (ext.id.isBlank()) {
            out += EchoDslIssue(
                id = "blank-extension-id",
                message = "Echo: `extension(\"\")` ID cannot be blank.",
                solution = "Pass a non-blank extension ID matching your `@Extension(\"<id>\")` Kotlin declaration.",
                lineHint = "extension(",
            )
            return
        }
        if (!isSafeIdentifier(ext.id)) {
            out += EchoDslIssue(
                id = "invalid-extension-id",
                message = "Echo: `extension(\"${ext.id}\")` ID contains forbidden whitespace, path, or scope characters.",
                solution = "Use an identifier without whitespace, `/`, `\\`, `:`, or `..`.",
                lineHint = "\"${ext.id}\"",
            )
        }
        if (ext.displayName.trim().isEmpty()) {
            out += EchoDslIssue(
                id = "blank-extension-name",
                message = "Echo: `extension(\"${ext.id}\") { name = ... }` cannot be blank.",
                solution = "Set a non-blank `name` inside `extension(\"${ext.id}\") { ... }`, or omit it to default to `\"${ext.id}\"`.",
                lineHint = "\"${ext.id}\"",
            )
        }
        if (ext.icon != null && ext.icon.isBlank()) {
            out += EchoDslIssue(
                id = "blank-extension-icon",
                message = "Echo: `extension(\"${ext.id}\") { icon = ... }` cannot be blank.",
                solution = "Set `icon` to an asset path inside `assets/` or `src/commonMain/resources/`, or omit it.",
                lineHint = "\"${ext.id}\"",
            )
        }
    }

    internal fun isSafeIdentifier(raw: String): Boolean {
        if (raw.isEmpty() || raw.trim() != raw) return false
        if (raw.any(Char::isWhitespace)) return false
        if ('\u0000' in raw || '/' in raw || '\\' in raw || ':' in raw || ".." in raw || raw == ".") {
            return false
        }
        return true
    }

    fun formatIssuesSummary(issues: List<EchoDslIssue>): String = buildString {
        appendLine("Invalid echoExtensionRepo { ... } configuration:")
        issues.forEach { issue ->
            append(" - ")
            appendLine(issue.message)
        }
    }.trimEnd()

    @Suppress("UnstableApiUsage")
    fun validateOrThrow(
        project: Project,
        echoExt: EchoExtensionRepoConfig<*>,
        problems: Problems,
    ) {
        val issues = collectIssues(echoExt)
        if (issues.isEmpty()) return

        val buildFile = project.buildFile
        val hasBuildFile = buildFile.isFile
        val buildLines = if (hasBuildFile) {
            project.providers.fileContents(project.layout.projectDirectory.file(buildFile.absolutePath)).asText.orNull
                ?.lines()
                .orEmpty()
        } else {
            emptyList()
        }
        val echoBlockLine = findEchoBlockLine(buildLines)
        val group = problems.groups.packaging.distributions.group("echo-extension-dsl")

        val reportedProblems = issues.map { issue ->
            val line = issue.lineHint?.let { hint -> findHintLine(buildLines, echoBlockLine, hint) } ?: echoBlockLine
            if (hasBuildFile) {
                project.logger.error("e: ${buildFile.toPath().toUri()}:$line:1 ${issue.message}")
            } else {
                project.logger.error("e: ${issue.message}")
            }
            problems.reporter.create(group.problemId(issue.id)) {
                contextualLabel(issue.message)
                solution(issue.solution)
                if (hasBuildFile) {
                    lineInFileLocation(buildFile.absolutePath, line)
                }
            }
        }

        val summary = formatIssuesSummary(issues)
        throw problems.reporter.throwing(GradleException(summary), reportedProblems)
    }

    private fun findEchoBlockLine(lines: List<String>): Int {
        val echoRegex = Regex("""^\s*echoExtensionRepo\s*\{""")
        lines.forEachIndexed { idx, line ->
            if (echoRegex.containsMatchIn(line)) return idx + 1
        }
        return 1
    }

    private fun findHintLine(lines: List<String>, startLine: Int, hint: String): Int {
        val startIdx = (startLine - 1).coerceAtLeast(0)
        for (i in startIdx until lines.size) {
            if (lines[i].contains(hint)) return i + 1
        }
        return startLine
    }
}
