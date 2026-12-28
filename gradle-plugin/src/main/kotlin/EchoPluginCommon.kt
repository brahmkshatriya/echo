package dev.brahmkshatriya.echo.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentSelector
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.FileCollection
import org.gradle.api.problems.Problems
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

internal fun echoSdkVersion(): String =
    EchoWasmExtensionPlugin::class.java.`package`?.implementationVersion ?: "1.0.0"

internal fun Project.configureKtorWasiSubstitution(ktorVersion: String) {
    configurations.matching {
        it.name.startsWith("wasmWasi") || it.name.startsWith("wasmtime")
    }.configureEach {
        resolutionStrategy.dependencySubstitution {
            all {
                val selector = requested as? ModuleComponentSelector ?: return@all
                if (selector.group == "io.ktor") {
                    useTarget(
                        "dev.brahmkshatriya.ktorwasi:${selector.module}:$ktorVersion",
                        "Use Wasm/WASI-enabled Ktor artifacts",
                    )
                }
            }
        }
    }
}

internal fun Project.defaultEchoAssetDirs(): ConfigurableFileCollection = files(
    layout.projectDirectory.dir("src/commonMain/resources"),
    layout.projectDirectory.dir("assets"),
)

internal fun Project.collectEchoUserSourceDirs(
    kmp: KotlinMultiplatformExtension,
    target: ConfigurableFileCollection,
) {
    val buildRoot = layout.buildDirectory.get().asFile.canonicalFile
    kmp.sourceSets
        .filter { !it.name.endsWith("Test") && !it.name.endsWith("TestFixtures") }
        .flatMap { it.kotlin.srcDirs }
        .filter { dir -> !dir.canonicalFile.startsWith(buildRoot) }
        .distinct()
        .forEach { target.from(it) }
}

@Suppress("UnstableApiUsage")
internal fun Project.configureCommonEchoExtensionRepo(
    echoExt: EchoExtensionRepoConfig<*>,
    problems: Problems,
) {
    echoExt.version.convention(
        providers.provider {
            project.version.toString().takeIf { it.isNotBlank() && it != Project.DEFAULT_VERSION }
        },
    )
    afterEvaluate {
        if (state.failure == null) {
            EchoDslValidator.validateOrThrow(this, echoExt, problems)
        }
    }
}

internal fun Project.registerEchoDocsTask(sdkVersion: String) {
    tasks.register<GenerateEchoDocsTask>("echoDocs") {
        group = "echo"
        description = "Generates version-matched Echo DSL reference markdown."
        this.sdkVersion.set(sdkVersion)
        outputDoc.convention(layout.buildDirectory.file("echo/echo-dsl-reference.md"))
    }
}

internal fun Project.createExtensionSnapshotsProvider(
    ext: EchoExtensionRepoConfig<*>,
): Provider<List<EchoExtensionSnapshot>> = providers.provider {
    ext.declaredExtensions.entries.sortedBy { it.key }.map { buildExtensionSnapshot(it.value) }
}

internal fun buildExtensionSnapshot(item: EchoExtensionConfig): EchoExtensionSnapshot {
    val wasmItem = item as? EchoWasmExtensionConfig
    return EchoExtensionSnapshot(
        id = item.id,
        displayName = item.name.orNull.orEmpty(),
        description = item.description.orNull.orEmpty(),
        icon = item.icon.orNull,
        tags = item.tags.get(),
        adultContent = item.adultContent.get().manifestValue,
        http = wasmItem?.permissions?.http?.get().orEmpty(),
        webSocket = wasmItem?.permissions?.webSocket?.get().orEmpty(),
        tcp = wasmItem?.permissions?.tcp?.get().orEmpty(),
        udp = wasmItem?.permissions?.udp?.get().orEmpty(),
        storage = wasmItem?.permissions?.storage?.get() ?: false,
        credentials = wasmItem?.permissions?.credentials?.get() ?: false,
        webView = wasmItem?.permissions?.webView?.get().orEmpty(),
        crossExtensionEnabled = wasmItem?.permissions?.crossExtensionEnabled?.get() ?: false,
        crossExtensionIds = wasmItem?.permissions?.crossExtensionIds?.get().orEmpty(),
        links = item.links.rules.toList(),
    )
}

internal fun runEchoSmokeRunner(
    execOperations: ExecOperations,
    runnerClasspath: FileCollection,
    packageFile: File,
    liveMode: Boolean = false,
    searchQuery: String? = null,
    failureLabel: String = "Echo extension smoke verification",
) {
    val argsList = buildList {
        add("--package")
        add(packageFile.absolutePath)
        if (liveMode) {
            add("--live")
            if (!searchQuery.isNullOrBlank()) {
                add("--query")
                add(searchQuery)
            }
        }
    }
    val stdout = ByteArrayOutputStream()
    val stderr = ByteArrayOutputStream()
    val result = execOperations.javaexec {
        classpath(runnerClasspath)
        mainClass.set("dev.brahmkshatriya.echo.host.EchoSmokeRunnerMain")
        args(argsList)
        standardOutput = stdout
        errorOutput = stderr
        isIgnoreExitValue = true
    }
    val cleanOut = stdout.toString(Charsets.UTF_8).trim()
    if (cleanOut.isNotEmpty()) {
        println(cleanOut)
    }
    if (result.exitValue != 0) {
        val cleanErr = stderr.toString(Charsets.UTF_8)
            .lineSequence()
            .filterNot { it.startsWith("SLF4J(") }
            .joinToString("\n")
            .trim()
        throw GradleException(
            cleanErr.ifEmpty { "$failureLabel failed (exit code ${result.exitValue})" },
        )
    }
}

internal fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    file.inputStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
