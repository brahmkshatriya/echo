import dev.brahmkshatriya.echo.buildlogic.configureEchoIosReleaseFramework

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

group = property("GROUP").toString()
version = property("VERSION").toString()

kotlin {
    iosArm64().binaries.framework {
        baseName = "EchoApp"
        isStatic = true
        configureEchoIosReleaseFramework(this)
    }

    sourceSets {
        iosArm64Main.dependencies {
            implementation(projects.client)
            implementation(projects.exts.kmplayerDriver)
            implementation(libs.ui)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "echo.ios.generated.resources"
    generateResClass = always
}
