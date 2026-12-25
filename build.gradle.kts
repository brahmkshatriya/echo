import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.file.RelativePath
import org.gradle.api.plugins.ExtensionAware
import org.gradle.jvm.tasks.Jar
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinxSerialization) apply false

    alias(libs.plugins.composeHotReload) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false

    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidKMPLibrary) apply false
    alias(libs.plugins.kotlinAndroid) apply false
    alias(libs.plugins.wasmtimeHost) apply false
    alias(libs.plugins.runtimeLoaderHost) apply false
}

private val ktorWasiModules = listOf(
    "ktor-client-core",
    "ktor-client-wasi",
    "ktor-network",
    "ktor-websockets",
    "ktor-http",
    "ktor-http-cio",
    "ktor-io",
    "ktor-utils",
    "ktor-events",
    "ktor-sse",
    "ktor-serialization",
    "ktor-websocket-serialization",
)

val echoGroup = property("GROUP").toString()
val echoSdkVersion = providers.gradleProperty("ECHO_SDK_VERSION").orElse("0.1.0").get()
val ktorVersion = libs.versions.ktor.get()
val compileSdkParts = libs.versions.compileSdk.get().split('.').map(String::toInt)
val minSdkVersion = libs.versions.minSdk.get().toInt()

subprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<KotlinMultiplatformExtension> {
            jvmToolchain(21)
        }
    }

    pluginManager.withPlugin("com.android.kotlin.multiplatform.library") {
        extensions.configure<KotlinMultiplatformExtension> {
            (this as ExtensionAware).extensions.configure(KotlinMultiplatformAndroidLibraryExtension::class.java) {
                namespace = "$echoGroup.${project.name}"
                compileSdk {
                    version = release(compileSdkParts[0]) { minorApiLevel = compileSdkParts[1] }
                }
                minSdk = minSdkVersion
            }
        }
    }
}

configure(listOf(project(":lib"), project(":test"), project(":host"))) {
    group = echoGroup
    version = echoSdkVersion

    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<KotlinMultiplatformExtension> {
            explicitApi()
        }
    }

    val moduleName = name
    configurations.matching {
        it.name.startsWith("wasmWasi") || it.name.startsWith("wasmtime")
    }.configureEach {
        resolutionStrategy.dependencySubstitution {
            for (artifact in ktorWasiModules) {
                substitute(module("io.ktor:$artifact"))
                    .using(module("dev.brahmkshatriya.ktorwasi:$artifact:$ktorVersion"))
                    .because("Use Wasm/WASI-enabled Ktor artifacts for echo:$moduleName")
            }
        }
    }

    tasks.withType<Jar>().configureEach {
        if (name == "sourcesJar" || name.endsWith("SourcesJar")) {
            includeEmptyDirs = false
            eachFile {
                if (name.endsWith(".kt")) {
                    val regex = Regex("""^package\s+([A-Za-z_][A-Za-z0-9_.]*)""")
                    val pkg = file.useLines { lines ->
                        lines.map(String::trim)
                            .firstNotNullOfOrNull { regex.find(it)?.groupValues?.get(1) }
                    }
                    if (!pkg.isNullOrBlank()) {
                        val sourceSetPrefix = relativePath.segments.firstOrNull()
                        val pkgSegments = pkg.split('.').toTypedArray()
                        relativePath = if (sourceSetPrefix != null && relativePath.segments.size >= 2) {
                            RelativePath(true, sourceSetPrefix, *pkgSegments, name)
                        } else {
                            RelativePath(true, *pkgSegments, name)
                        }
                    }
                }
            }
        }
    }
}
