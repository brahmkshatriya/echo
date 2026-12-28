package dev.brahmkshatriya.echo.gradle

import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.RelativePath
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.jvm.tasks.Jar
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

private val SDK_MODULES = listOf(":lib", ":test", ":host")
private val WASI_SDK_MODULES = listOf(":lib", ":test")
private val PACKAGE_REGEX = Regex("""^package\s+([A-Za-z_][A-Za-z0-9_.]*)""")
private const val ECHO_REPO_URL = "https://github.com/brahmkshatriya/echo"
private const val ECHO_LICENSE_NAME = "GNU General Public License v3.0"
private const val ECHO_LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.txt"

/**
 * Root workspace convention plugin (`id("dev.brahmkshatriya.echo.workspace")`) configuring shared
 * KMP/Android defaults and SDK publication/WASI settings across Echo subprojects.
 */
class EchoWorkspacePlugin : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        val echoGroup = property("GROUP").toString()
        val echoSdkVersion = providers.gradleProperty("ECHO_SDK_VERSION")
            .orElse(providers.environmentVariable("ECHO_SDK_VERSION"))
            .orElse("1.0.0")
            .get()
        val echoMavenRepository = providers.gradleProperty("echoMavenRepository")
            .orElse(providers.environmentVariable("ECHO_MAVEN_REPOSITORY"))
            .orElse(layout.buildDirectory.dir("maven-release-shard").map { it.asFile.absolutePath })
        val ktorVersion = libs.findVersion("ktor").get().requiredVersion
        val compileSdkParts = libs.findVersion("compileSdk").get().requiredVersion.split('.').map(String::toInt)
        val minSdkVersion = libs.findVersion("minSdk").get().requiredVersion.toInt()

        subprojects {
            configureSubprojectDefaults(echoGroup, compileSdkParts, minSdkVersion)
        }
        configure(SDK_MODULES.map(::project)) {
            configureSdkModule(echoGroup, echoSdkVersion, ktorVersion, echoMavenRepository.get())
        }
        configure(listOf(project(":client"))) {
            configureClientGeneratedVersions(echoSdkVersion)
            configureFlattenedSourcesJars()
            configureEchoMavenPublishing(
                echoMavenRepository = echoMavenRepository.get(),
                pomName = "Echo Client",
                pomDescription = "Echo Kotlin Multiplatform Compose client library and extension UI host.",
            )
        }
        registerPublishTasks()
    }
}

private fun Project.configureSubprojectDefaults(
    echoGroup: String,
    compileSdkParts: List<Int>,
    minSdkVersion: Int,
) {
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

private fun Project.configureSdkModule(
    echoGroup: String,
    echoSdkVersion: String,
    ktorVersion: String,
    echoMavenRepository: String,
) {
    group = echoGroup
    version = echoSdkVersion
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<KotlinMultiplatformExtension> {
            explicitApi()
        }
    }
    configureKtorWasiSubstitution(ktorVersion)
    configureFlattenedSourcesJars()
    val moduleDescription = when (name) {
        "lib" -> "Echo Kotlin Multiplatform extension SDK models, DSL, and protocol contracts."
        "test" -> "Echo Kotlin Multiplatform test harness utilities for Echo extensions."
        "host" -> "Echo Kotlin Multiplatform extension host runtime and Wasmtime bridge."
        else -> "Echo Kotlin Multiplatform SDK module ($name)."
    }
    configureEchoMavenPublishing(echoMavenRepository, "Echo SDK $name", moduleDescription)
}

private fun Project.configureEchoMavenPublishing(
    echoMavenRepository: String,
    pomName: String,
    pomDescription: String,
) {
    pluginManager.withPlugin("maven-publish") {
        val javadocJar = tasks.register<Jar>("javadocJar") {
            description = "Packages a stub Javadoc JAR from README.md for Maven Central publication."
            archiveClassifier.set("javadoc")
            from(rootProject.file("README.md"))
        }

        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "Echo"
                url = file(echoMavenRepository).toURI()
            }
            publications.withType<MavenPublication>().configureEach {
                artifact(javadocJar)
                configureEchoPom(pomName, pomDescription)
            }
        }
    }
}

private fun MavenPublication.configureEchoPom(pomName: String, pomDescription: String) {
    pom {
        name.set(pomName)
        description.set(pomDescription)
        url.set(ECHO_REPO_URL)
        inceptionYear.set("2026")
        licenses {
            license {
                name.set(ECHO_LICENSE_NAME)
                url.set(ECHO_LICENSE_URL)
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("brahmkshatriya")
                name.set("Shivam Brahmkshatriya")
                url.set("https://github.com/brahmkshatriya")
            }
        }
        scm {
            url.set(ECHO_REPO_URL)
            connection.set("scm:git:$ECHO_REPO_URL.git")
            developerConnection.set("scm:git:ssh://git@github.com/brahmkshatriya/echo.git")
        }
    }
}

private fun Project.registerPublishTasks() {
    tasks.register("publishEchoSdkLinuxCommonToEchoRepository") {
        group = "publishing"
        description = "Publishes KMP root metadata, JVM, Android, WasmJs, WasmWasi, Linux, and Gradle plugin artifacts."
        for (mod in SDK_MODULES) {
            dependsOn(
                "$mod:publishKotlinMultiplatformPublicationToEchoRepository",
                "$mod:publishJvmPublicationToEchoRepository",
                "$mod:publishAndroidPublicationToEchoRepository",
                "$mod:publishWasmJsPublicationToEchoRepository",
                "$mod:publishLinuxX64PublicationToEchoRepository",
                "$mod:publishLinuxArm64PublicationToEchoRepository",
            )
        }
        for (mod in WASI_SDK_MODULES) {
            dependsOn("$mod:publishWasmWasiPublicationToEchoRepository")
        }
        dependsOn(gradle.includedBuild("gradle-plugin").task(":validatePlugins"))
        dependsOn(gradle.includedBuild("gradle-plugin").task(":publishPublicPluginsToEchoRepository"))
    }

    tasks.register("publishEchoSdkWindowsToEchoRepository") {
        group = "publishing"
        description = "Publishes Windows x64 (mingwX64) SDK artifacts."
        for (mod in SDK_MODULES) {
            dependsOn("$mod:publishMingwX64PublicationToEchoRepository")
        }
    }

    tasks.register("publishEchoSdkAppleToEchoRepository") {
        group = "publishing"
        description = "Publishes Apple (macosArm64, iosArm64, iosSimulatorArm64) SDK artifacts."
        for (mod in SDK_MODULES) {
            dependsOn(
                "$mod:publishMacosArm64PublicationToEchoRepository",
                "$mod:publishIosArm64PublicationToEchoRepository",
                "$mod:publishIosSimulatorArm64PublicationToEchoRepository",
            )
        }
    }

    tasks.register("publishEchoClientNonAppleToEchoRepository") {
        group = "publishing"
        description = "Publishes Echo :client KMP root, Android, WasmJs, Linux x64/arm64, and Windows x64 artifacts."
        dependsOn(
            ":client:publishKotlinMultiplatformPublicationToEchoRepository",
            ":client:publishAndroidPublicationToEchoRepository",
            ":client:publishWasmJsPublicationToEchoRepository",
            ":client:publishLinuxX64PublicationToEchoRepository",
            ":client:publishLinuxArm64PublicationToEchoRepository",
            ":client:publishMingwX64PublicationToEchoRepository",
        )
    }

    tasks.register("publishEchoClientAppleToEchoRepository") {
        group = "publishing"
        description = "Publishes Echo :client Apple (macosArm64, iosArm64) artifacts."
        dependsOn(
            ":client:publishMacosArm64PublicationToEchoRepository",
            ":client:publishIosArm64PublicationToEchoRepository",
        )
    }
}

private fun Project.configureClientGeneratedVersions(echoSdkVersion: String) {
    val outputDir = layout.buildDirectory.dir("generated/echo/commonMain/kotlin")
    val generateEchoVersions = tasks.register("generateEchoAppVersion") {
        val appVersion = providers.provider { project.version.toString() }
        inputs.property("appVersion", appVersion)
        inputs.property("sdkVersion", echoSdkVersion)
        outputs.dir(outputDir)
        doLast {
            val targetFile = outputDir.get()
                .file("dev/brahmkshatriya/echo/app/platform/EchoAppVersion.kt")
                .asFile
            targetFile.parentFile.mkdirs()
            targetFile.writeText(
                """
                package dev.brahmkshatriya.echo.app.platform

                internal const val ECHO_APP_VERSION: String = "${appVersion.get()}"
                internal const val ECHO_SDK_VERSION: String = "$echoSdkVersion"
                """.trimIndent() + "\n",
            )
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.named("commonMain") {
                kotlin.srcDir(outputDir)
            }
        }
    }
    tasks.matching {
        it.name.startsWith("compile") || it.name.endsWith("SourcesJar") || it.name == "sourcesJar"
    }.configureEach {
        dependsOn(generateEchoVersions)
    }
}

private fun Project.configureFlattenedSourcesJars() {
    tasks.withType<Jar>().configureEach {
        if (name != "sourcesJar" && !name.endsWith("SourcesJar")) return@configureEach
        includeEmptyDirs = false
        eachFile {
            if (!name.endsWith(".kt")) return@eachFile
            val pkg = file.useLines { lines ->
                lines.map(String::trim).firstNotNullOfOrNull { PACKAGE_REGEX.find(it)?.groupValues?.get(1) }
            }
            if (pkg.isNullOrBlank()) return@eachFile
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
