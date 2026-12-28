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
    id("dev.brahmkshatriya.echo.workspace")
}
