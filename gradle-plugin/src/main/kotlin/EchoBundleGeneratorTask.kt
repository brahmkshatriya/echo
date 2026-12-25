package dev.brahmkshatriya.echo.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

@DisableCachingByDefault(because = "Generates Kotlin EchoBundle and optional Wasm bridge sources from source scan")
abstract class GenerateEchoBundleTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectories: ConfigurableFileCollection

    @get:Input
    abstract val declaredIds: ListProperty<String>

    @get:Input
    abstract val generateWasmBridge: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val generateNativeEntry: Property<Boolean>

    @get:OutputDirectory
    abstract val outputCommonDirectory: DirectoryProperty

    @get:OutputDirectory
    @get:Optional
    abstract val outputWasmDirectory: DirectoryProperty

    @get:OutputDirectory
    @get:Optional
    abstract val outputNativeDirectory: DirectoryProperty

    @get:OutputFile
    abstract val outputReportFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val commonDir = outputCommonDirectory.get().asFile
        commonDir.deleteRecursively()
        commonDir.mkdirs()

        val scanned = EchoExtensionScanner.scanAndValidate(
            sourceRoots = sourceDirectories.files,
            declaredIds = declaredIds.get().toSet(),
        )

        val pkg = "dev.brahmkshatriya.echo.gradle.generated"
        val commonPkgDir = File(commonDir, pkg.replace('.', '/')).apply { mkdirs() }
        val isNative = generateNativeEntry.getOrElse(false)

        val idSetLiteral = scanned.joinToString(", ") { quote(it.id) }
        if (isNative) {
            writeNativeBundleSources(commonDir, commonPkgDir, pkg, idSetLiteral, scanned)
        } else {
            val branches = scanned.joinToString("\n") { decl ->
                "        ${quote(decl.id)} -> ${decl.referenceExpression}"
            }
            File(commonPkgDir, "GeneratedEchoBundle.kt").writeText(
                """
                package $pkg

                import dev.brahmkshatriya.echo.dsl.EchoBundle
                import dev.brahmkshatriya.echo.dsl.ExtensionDefinition

                public object GeneratedEchoBundle : EchoBundle {
                    private val ids: Set<String> = setOf($idSetLiteral)

                    override fun registeredIds(): Set<String> = ids

                    override fun create(id: String): ExtensionDefinition? = when (id) {
                $branches
                        else -> null
                    }
                }
                """.trimIndent() + "\n",
            )
        }

        val wasmDir = outputWasmDirectory.orNull?.asFile
        if (generateWasmBridge.get()) {
            val targetWasmDir = requireNotNull(wasmDir) {
                "outputWasmDirectory must be configured when generateWasmBridge is true"
            }
            targetWasmDir.deleteRecursively()
            targetWasmDir.mkdirs()
            val wasmPkgDir = File(targetWasmDir, pkg.replace('.', '/')).apply { mkdirs() }
            File(wasmPkgDir, "GeneratedEchoWasmEntry.kt").writeText(
                """
                package $pkg

                import dev.brahmkshatriya.echo.wasm.registerEchoWasmBundle

                public fun main() {
                    registerEchoWasmBundle(GeneratedEchoBundle)
                }
                """.trimIndent() + "\n",
            )
        } else {
            wasmDir?.deleteRecursively()
        }

        val nativeDir = outputNativeDirectory.orNull?.asFile
        if (isNative && nativeDir != null) {
            nativeDir.deleteRecursively()
            nativeDir.mkdirs()
            val entryDir = File(nativeDir, "dev/brahmkshatriya/runtimeloader/generated").apply { mkdirs() }
            File(entryDir, "RuntimeLoaderNativeEntry.kt").writeText(
                """
                @file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

                package dev.brahmkshatriya.runtimeloader.generated

                import kotlinx.cinterop.COpaquePointer
                import kotlinx.cinterop.StableRef

                public fun runtimeExtensionCreate(): COpaquePointer =
                    StableRef.create(RuntimeLoaderGeneratedEntry()).asCPointer()
                """.trimIndent() + "\n",
            )
        } else {
            nativeDir?.deleteRecursively()
        }

        val reportFile = outputReportFile.get().asFile
        reportFile.parentFile.mkdirs()
        reportFile.writeText(
            scanned.joinToString("\n", postfix = if (scanned.isEmpty()) "" else "\n") {
                "${it.id}\t${it.referenceExpression}"
            },
        )
    }

    private fun writeNativeBundleSources(
        commonDir: File,
        commonPkgDir: File,
        pkg: String,
        idSetLiteral: String,
        scanned: List<ScannedExtensionDeclaration>,
    ) {
        val createBranches = scanned.joinToString("\n") { decl ->
            "        ${quote(decl.id)} -> echoBundleDefinition(${decl.referenceExpression})"
        }
        val runtimeBranches = scanned.joinToString("\n") { decl ->
            "        ${quote(decl.id)} -> echoBundleInstantiate(${decl.referenceExpression}, services)"
        }
        File(commonPkgDir, "GeneratedEchoBundle.kt").writeText(
            """
            package $pkg

            import dev.brahmkshatriya.echo.dsl.EchoBundle
            import dev.brahmkshatriya.echo.dsl.EchoHostServices
            import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
            import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
            import dev.brahmkshatriya.echo.dsl.echoBundleDefinition
            import dev.brahmkshatriya.echo.dsl.echoBundleInstantiate
            import dev.brahmkshatriya.echo.models.FeedItem

            public class GeneratedEchoBundle : EchoBundle {
                private val ids: Set<String> = setOf($idSetLiteral)

                override fun registeredIds(): Set<String> = ids

                override fun create(id: String): ExtensionDefinition? = when (id) {
            $createBranches
                    else -> null
                }

                override fun createRuntime(id: String, services: EchoHostServices): EchoRuntimeInstance<FeedItem>? = when (id) {
            $runtimeBranches
                    else -> null
                }
            }
            """.trimIndent() + "\n",
        )

        val entryDir = File(commonDir, "dev/brahmkshatriya/runtimeloader/generated").apply { mkdirs() }
        File(entryDir, "RuntimeLoaderGeneratedEntry.kt").writeText(
            """
            package dev.brahmkshatriya.runtimeloader.generated

            import dev.brahmkshatriya.echo.dsl.EchoBundle
            import $pkg.GeneratedEchoBundle

            public class RuntimeLoaderGeneratedEntry : EchoBundle by GeneratedEchoBundle()
            """.trimIndent() + "\n",
        )
    }

    private fun quote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append("\\$")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }
}
