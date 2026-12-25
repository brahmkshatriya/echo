import org.gradle.jvm.tasks.Jar

plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
    `maven-publish`
}

group = "dev.brahmkshatriya.echo"
version = providers.gradleProperty("ECHO_SDK_VERSION").orElse("0.1.0").get()

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.serialization.plugin)
    implementation(libs.wasmtime.gradle.plugin)
    implementation(libs.runtime.loader.gradle.plugin)
    implementation(libs.kotlinx.serialization.json)
}

java {
    withSourcesJar()
    withJavadocJar()
}

gradlePlugin {
    plugins {
        create("echoWasm") {
            id = "dev.brahmkshatriya.echo.wasm"
            implementationClass = "dev.brahmkshatriya.echo.gradle.EchoWasmExtensionPlugin"
            displayName = "Echo Wasm Extension Plugin"
            description = "Builds and packages sandboxed Kotlin/Wasm-WASI Echo extensions (.ewasm)."
        }
        create("echoNative") {
            id = "dev.brahmkshatriya.echo.native"
            implementationClass = "dev.brahmkshatriya.echo.gradle.EchoNativeExtensionPlugin"
            displayName = "Echo Native Extension Plugin"
            description = "Builds and packages native Echo extensions (.edll/.eso/.edylib/.edex/.eapk/.emjs)."
        }
    }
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
