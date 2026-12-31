# Echo

Kotlin Multiplatform music player with sandboxed `.ewasm` extensions.

## Project structure
- `lib`: Echo extension SDK models, DSL, and bridge contracts.
- `test`: Extension test harness utilities.
- `host`: Extension host runtime and NanoWasm bridge.
- `gradle-plugin`: Public `dev.brahmkshatriya.echo.wasm` Gradle plugin for building `.ewasm` extensions.
- `core`: Shared playback, extension lifecycle, storage, and headless desktop daemon logic.
- `client`: Shared Compose UI, resources, CLI/TUI, and platform implementations.
- `exts`: Built-in extensions (`offline`, `kmplayer-wasm`, `kmplayer-driver`).
- `apps/android`: Android app.
- `apps/desktop` & `apps/echo-core`: Native Desktop GUI/CLI and headless background daemon (Linux, Windows, macOS).
- `apps/web`: Browser WasmJS app.
- `apps/ios`: iOS app.

## Running
- Android: `./gradlew :apps:android:installDebug`
- Desktop (Linux x64): `./gradlew :apps:desktop:runDesktopDebugLinuxX64` (or `runDesktopLinuxX64` for release)
- Desktop (Windows x64): `gradlew.bat :apps:desktop:runDesktopMingwX64`
- Desktop (macOS ARM64): `./gradlew :apps:desktop:runDesktopMacosArm64`
- Web: `./gradlew :apps:web:wasmJsBrowserDevelopmentRun`
- iOS: Open `apps/ios/iosApp.xcodeproj` in Xcode
