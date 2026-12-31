package dev.brahmkshatriya.echo.gradle

import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.internal.tasks.testing.AssertionFailureDetails
import org.gradle.api.internal.tasks.testing.DefaultTestFailure
import org.gradle.api.internal.tasks.testing.DefaultTestFailureDetails
import org.gradle.api.internal.tasks.testing.TestExecuter
import org.gradle.api.internal.tasks.testing.TestExecutionSpec
import org.gradle.api.internal.tasks.testing.TestResultProcessor
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.api.tasks.testing.TestFailure
import org.gradle.api.tasks.testing.TestMetadataEvent
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.internal.serialize.PlaceholderException
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.internal.testing.TCServiceMessagesTestExecutionSpec
import org.jetbrains.kotlin.gradle.internal.testing.TCServiceMessagesTestExecutor
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTestFramework
import org.jetbrains.kotlin.gradle.utils.processes.ProcessLaunchOptions
import java.io.File

internal fun Project.configureCleanTestLogging() {
    val runningInIde = gradle.startParameter.initScripts.any { script ->
        val name = script.name.lowercase()
        "ij" in name || "idea" in name || "studio" in name
    } || providers.systemProperty("idea.active").orNull == "true"

    tasks.withType(AbstractTestTask::class.java).configureEach {
        testLogging {
            if (runningInIde) {
                // IDE test runners already render each TestFailure via Tooling API; keep Gradle's
                // console summary to the failing test name so errors aren't repeated a second time.
                showExceptions = false
                showCauses = false
                showStackTraces = false
            } else {
                exceptionFormat = TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
                showStackTraces = false
            }
        }
    }
}

internal fun Project.configureCleanWasmTestFailures(
    execOperations: ExecOperations,
    runnerClasspath: FileCollection,
) {
    val javaExecutable: Provider<String> = providers.provider {
        val suffix = if (System.getProperty("os.name").lowercase().contains("win")) ".exe" else ""
        File(System.getProperty("java.home"), "bin/java$suffix").absolutePath
    }
    tasks.withType(KotlinJsTest::class.java).configureEach {
        val taskPath = path
        fun wrapIfNeeded(fw: KotlinJsTestFramework?) {
            if (fw != null && fw !is EchoWasmTestFramework) {
                testFramework = EchoWasmTestFramework(
                    delegate = fw,
                    taskPath = taskPath,
                    execOperations = execOperations,
                    javaExecutable = javaExecutable,
                    runnerClasspath = runnerClasspath,
                )
            }
        }
        wrapIfNeeded(testFramework)
        onTestFrameworkSet { wrapIfNeeded(this) }
    }
}

internal class EchoWasmTestRunnerInputs(
    @Suppress("unused")
    @get:Classpath
    val runnerClasspath: FileCollection,
)

private class EchoWasmTestFramework(
    private val delegate: KotlinJsTestFramework,
    private val taskPath: String,
    private val execOperations: ExecOperations,
    private val javaExecutable: Provider<String>,
    private val runnerClasspath: FileCollection,
) : KotlinJsTestFramework by delegate {
    override val settingsState: String = "EchoNanoWasmRunner:${delegate.settingsState}"

    override val executable: Provider<String> = javaExecutable

    override val frameworkTaskInputs: Any = EchoWasmTestRunnerInputs(runnerClasspath)

    override fun createTestExecutionSpec(
        task: KotlinJsTest,
        launchOpts: ProcessLaunchOptions,
        nodeJsArgs: MutableList<String>,
        debug: Boolean,
    ): TestExecutionSpec {
        val baseSpec = delegate.createTestExecutionSpec(task, launchOpts, nodeJsArgs, debug)
        if (baseSpec !is TCServiceMessagesTestExecutionSpec) return baseSpec

        val compiledFile = task.inputFileProperty.get().asFile
        val compiledPath = compiledFile.absolutePath
        val wasmFile = if (compiledFile.name.endsWith(".mjs", ignoreCase = true)) {
            File(compiledFile.parentFile, compiledFile.name.removeSuffix(".mjs") + ".wasm")
        } else {
            compiledFile
        }
        val extraCliArgs = baseSpec.processArgs
            .dropWhile { it != compiledPath }
            .drop(1)
        val cp = runnerClasspath.files.joinToString(File.pathSeparator) { it.absolutePath }
        val args = buildList {
            add("-Dslf4j.internal.verbosity=ERROR")
            add("-cp")
            add(cp)
            add("dev.brahmkshatriya.echo.host.EchoWasmTestRunnerMain")
            add(wasmFile.absolutePath)
            addAll(extraCliArgs)
        }
        launchOpts.executable.set(javaExecutable)
        launchOpts.workingDir.set(compiledFile.parentFile)
        return TCServiceMessagesTestExecutionSpec(
            processLaunchOptions = launchOpts,
            processArgs = args,
            checkExitCode = false,
            clientSettings = baseSpec.clientSettings,
            dryRunArgs = args + "--dryRun",
        )
    }

    override fun createTestExecuter(): TestExecuter<*> {
        val base = delegate.createTestExecuter() ?: TCServiceMessagesTestExecutor(
            description = taskPath,
            runListeners = mutableListOf(),
            ignoreTcsmOverflow = false,
            ignoreRunFailures = false,
            execOps = execOperations,
        )
        @Suppress("UNCHECKED_CAST")
        val typed = base as TestExecuter<TestExecutionSpec>
        return object : TestExecuter<TestExecutionSpec> {
            override fun execute(spec: TestExecutionSpec, processor: TestResultProcessor) {
                typed.execute(spec, CleanWasmTestResultProcessor(processor))
            }

            override fun stopNow() = typed.stopNow()
        }
    }
}

@Suppress("UnstableApiUsage")
private class CleanWasmTestResultProcessor(
    private val delegate: TestResultProcessor,
) : TestResultProcessor by delegate {
    override fun failure(testId: Any, result: TestFailure) {
        delegate.failure(testId, sanitizeWasmTestFailure(result))
    }

    override fun published(testId: Any, event: TestMetadataEvent) {
        delegate.published(testId, event)
    }
}

@Suppress("UnstableApiUsage")
private fun sanitizeWasmTestFailure(failure: TestFailure): TestFailure {
    val details = failure.details
    val raw = failure.rawFailure
    val className = details.className.ifBlank { raw.javaClass.name }
    val rawMessage = details.message?.trim().orEmpty()
    val cleanMessage = rawMessage.removePrefix("$className: ").trim().ifEmpty { className }

    val rawStack = details.stacktrace.trim()
    val hasStackFrames = raw.stackTrace.isNotEmpty() ||
        rawStack.lineSequence().any { it.trimStart().startsWith("at ") }

    val display = if (cleanMessage == className) className else "$className: $cleanMessage"
    val cleanStacktrace = if (hasStackFrames) rawStack else ""
    val cleanRaw = PlaceholderException(className, cleanMessage, null, display, null, raw.cause).apply {
        stackTrace = if (hasStackFrames) raw.stackTrace else emptyArray()
    }
    val cleanDetails = if (details.isAssertionFailure) {
        AssertionFailureDetails(cleanMessage, className, cleanStacktrace, details.expected, details.actual)
    } else {
        DefaultTestFailureDetails(cleanMessage, className, cleanStacktrace)
    }
    return DefaultTestFailure(cleanRaw, cleanDetails, failure.causes)
}
