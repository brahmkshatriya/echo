#!/bin/sh
set -eu

cd "$(dirname "$0")/../.."

# An IDE-supplied framework still needs its transitive Compose resources in the app bundle.
if [ "${OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED:-NO}" = "YES" ]; then
    ./gradlew :apps:ios:syncComposeResourcesForIos
elif [ "${CI:-}" = "true" ]; then
    GRADLE_OPTS="-Xmx512M -Dfile.encoding=UTF-8" ./gradlew --no-daemon --console=plain \
        "-Dorg.gradle.jvmargs=-Xmx1536M -Dfile.encoding=UTF-8" \
        "-Pkotlin.daemon.jvmargs=-Xmx1024M" \
        "-Pkotlin.native.disableCompilerDaemon=true" \
        "-Pkotlin.native.jvmArgs=-Xmx3500M" \
        "-Pkotlin.internal.native.enableReleaseBinaryCache=true" \
        "-Pecho.backendThreads=2" \
        :apps:ios:embedAndSignAppleFrameworkForXcode
else
    ./gradlew :apps:ios:embedAndSignAppleFrameworkForXcode
fi

font="$BUILT_PRODUCTS_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH/compose-resources/composeResources/echo.client.generated.resources/font/GoogleSansFlex.ttf"
if [ ! -s "$font" ]; then
    printf 'error: Compose resources were not bundled: missing %s\n' "$font" >&2
    exit 1
fi
