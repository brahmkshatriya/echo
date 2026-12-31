plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

group = property("GROUP").toString()
version = property("VERSION").toString()

val gitCommitCount = git("rev-list", "--count", "HEAD").toInt()
val compileSdkLevels = libs.versions.compileSdk.get().split('.').map(String::toInt)

val releaseStoreFile = providers.gradleProperty("android.signing.storeFile").orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.let { raw ->
        if (raw.startsWith("~/")) {
            file("${System.getProperty("user.home")}/${raw.removePrefix("~/")}")
        } else {
            file(raw)
        }
    }
    ?: file("${System.getProperty("user.home")}/.gradle/echo-release.keystore")
val releaseStorePassword = providers.gradleProperty("android.signing.storePassword").orNull?.trim().orEmpty()
val releaseKeyAlias = providers.gradleProperty("android.signing.keyAlias").orNull?.trim().orEmpty()
val releaseKeyPassword = providers.gradleProperty("android.signing.keyPassword").orNull
    ?.trim()
    ?.ifEmpty { releaseStorePassword }
    ?: releaseStorePassword
val hasReleaseSigning = releaseStoreFile.isFile &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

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
        versionName = version.toString()
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
    implementation(libs.ui.tooling.preview)
    debugImplementation(libs.ui.tooling)
}

private fun git(vararg args: String): String =
    providers.exec { commandLine("git", *args) }.standardOutput.asText.get().trim()
