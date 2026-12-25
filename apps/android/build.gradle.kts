plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

group = property("GROUP").toString()
version = property("VERSION").toString()

val gitShortHash = git("rev-parse", "--short=7", "HEAD")
val gitCommitCount = git("rev-list", "--count", "HEAD").toInt()
val compileSdkLevels = libs.versions.compileSdk.get().split('.').map(String::toInt)

android {
    namespace = "dev.brahmkshatriya.echo"
    compileSdk {
        version = release(compileSdkLevels[0]) { minorApiLevel = compileSdkLevels[1] }
    }

    defaultConfig {
        applicationId = group.toString()
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = compileSdk
        versionCode = gitCommitCount
        versionName = "$version-$gitShortHash"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    lint {
        // Upstream ktor-utils-jvm references java.lang.management inside IntellijIdeaDebugDetector.
        disable += "InvalidPackage"
    }
}

dependencies {
    implementation(projects.client)
    implementation(projects.exts.kmplayer)
    implementation(projects.exts.offline)
    implementation(libs.ui.tooling.preview)
    debugImplementation(libs.ui.tooling)
}

private fun git(vararg args: String): String =
    providers.exec { commandLine("git", *args) }.standardOutput.asText.get().trim()
