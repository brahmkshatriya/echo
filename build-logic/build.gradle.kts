plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlinx.serialization.json)
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
}

gradlePlugin {
    plugins {
        create("echoWorkspace") {
            id = "dev.brahmkshatriya.echo.workspace"
            implementationClass = "dev.brahmkshatriya.echo.buildlogic.EchoWorkspacePlugin"
            displayName = "Echo Workspace Convention Plugin"
            description = "Configures shared KMP, Android, and SDK defaults for the Echo repository."
        }
        create("echoBundledExtensions") {
            id = "dev.brahmkshatriya.echo.bundled-extensions"
            implementationClass = "dev.brahmkshatriya.echo.buildlogic.EchoBundledExtensionsPlugin"
            displayName = "Echo Bundled Extensions Plugin"
            description = "Bundles platform-specific built-in .ewasm extensions into a KMP Compose host module."
        }
    }
}
