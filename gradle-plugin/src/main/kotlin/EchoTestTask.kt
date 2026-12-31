package dev.brahmkshatriya.echo.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import javax.inject.Inject

/**
 * Runs headless Echo host smoke tests (`echoTest`) inside NanoWasm against the packaged `.ewasm`
 * archive.
 *
 * By default (`liveMode = false`), validates manifest loading, Wasm guest instantiation,
 * handshake, settings schema, and capability registration offline. Pass Gradle properties
 * `-PechoTestLive=true` (and optional `-PechoTestQuery=<term>`) to execute live HTTP queries
 * through the host HTTP sandbox.
 */
@DisableCachingByDefault(because = "Runs live or offline NanoWasm smoke test against the built .ewasm package")
abstract class EchoTestTask @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val echoPackage: RegularFileProperty

    @get:Classpath
    abstract val runnerClasspath: ConfigurableFileCollection

    @get:Input
    abstract val liveMode: Property<Boolean>

    @get:Input
    abstract val searchQuery: Property<String>

    @TaskAction
    fun runSmokeTest() {
        runEchoSmokeRunner(
            execOperations = execOperations,
            runnerClasspath = runnerClasspath,
            packageFile = echoPackage.get().asFile,
            liveMode = liveMode.get(),
            searchQuery = searchQuery.get(),
            failureLabel = "echoTest",
        )
    }
}
