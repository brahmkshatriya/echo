import org.gradle.api.publish.maven.MavenPublication
import org.gradle.jvm.tasks.Jar
import java.util.Properties

plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
    `maven-publish`
}

val rootGradleProperties = Properties().apply {
    val file = layout.projectDirectory.file("../gradle.properties").asFile
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

group = providers.gradleProperty("GROUP")
    .orElse(rootGradleProperties.getProperty("GROUP") ?: "dev.brahmkshatriya.echo")
    .get()
version = providers.gradleProperty("ECHO_SDK_VERSION")
    .orElse(providers.environmentVariable("ECHO_SDK_VERSION"))
    .orElse(rootGradleProperties.getProperty("ECHO_SDK_VERSION") ?: "1.1.0")
    .get()

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.serialization.plugin)
    implementation(libs.nanowasm.gradle.plugin)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.zstd.jni)
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
    testImplementation(kotlin("test"))
}

java {
    withSourcesJar()
    withJavadocJar()
}

val echoRepoUrl = "https://github.com/brahmkshatriya/echo"
val echoMavenRepository = providers.gradleProperty("echoMavenRepository")
    .orElse(providers.environmentVariable("ECHO_MAVEN_REPOSITORY"))
    .orElse(layout.projectDirectory.dir("../build/maven-release-shard").asFile.absolutePath)

gradlePlugin {
    website.set(echoRepoUrl)
    vcsUrl.set("$echoRepoUrl.git")

    plugins {
        create("echoWasm") {
            id = "dev.brahmkshatriya.echo.wasm"
            implementationClass = "dev.brahmkshatriya.echo.gradle.EchoWasmExtensionPlugin"
            displayName = "Echo Wasm Extension Plugin"
            description = "Builds and packages sandboxed Kotlin/Wasm-WASI Echo extensions (.ewasm)."
        }
    }
}

publishing {
    repositories.maven {
        name = "Echo"
        url = file(echoMavenRepository.get()).toURI()
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Echo Gradle Plugin")
            description.set("Gradle plugins for building, validating, and packaging Echo extensions.")
            url.set(echoRepoUrl)
            inceptionYear.set("2026")
            licenses {
                license {
                    name.set("GNU General Public License v3.0")
                    url.set("https://www.gnu.org/licenses/gpl-3.0.txt")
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
                url.set(echoRepoUrl)
                connection.set("scm:git:$echoRepoUrl.git")
                developerConnection.set("scm:git:ssh://git@github.com/brahmkshatriya/echo.git")
            }
        }
    }
}

tasks.register("publishPublicPluginsToEchoRepository") {
    group = "publishing"
    description = "Publishes gradle-plugin and public Echo extension plugin markers (excluding internal workspace plugin)."
    dependsOn(
        "publishPluginMavenPublicationToEchoRepository",
        "publishEchoWasmPluginMarkerMavenPublicationToEchoRepository",
    )
}

tasks.jar {
    manifest.attributes["Implementation-Version"] = project.version
}

tasks.named<Jar>("sourcesJar") {
    includeEmptyDirs = false
    eachFile {
        if (name.endsWith(".kt")) {
            val regex = Regex("""^package\s+([A-Za-z_][A-Za-z0-9_.]*)""")
            val pkg = file.useLines { lines ->
                lines.map(String::trim).firstNotNullOfOrNull {
                    regex.find(it)?.groupValues?.get(1)
                }
            }
            if (!pkg.isNullOrBlank()) {
                relativePath = RelativePath(true, *pkg.split('.').toTypedArray(), name)
            }
        }
    }
}
