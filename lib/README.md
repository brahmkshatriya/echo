# Module lib

Core Kotlin Multiplatform SDK for authoring sandboxed Echo `.ewasm` extensions.

## Overview

- **DSL (`dev.brahmkshatriya.echo.dsl`)**: Declarative builder APIs for defining extension capabilities, feeds, media loaders, search, auth, settings, lyrics, trackers, CLI commands, and custom UI screens.
- **Models (`dev.brahmkshatriya.echo.models`)**: Serializable domain models for tracks, albums, artists, playlists, videos, feeds, streams, lyrics, and declarative UI blocks.
- **Annotations & Manifest (`dev.brahmkshatriya.echo`, `dev.brahmkshatriya.echo.manifest`)**: Extension entrypoint annotations and manifest metadata contracts.
- **Sandbox & Protocol (`dev.brahmkshatriya.echo.sandbox`, `dev.brahmkshatriya.echo.protocol`)**: Permission declarations, scoped storage contracts, and the host/guest wire protocol.

## Getting Started

Apply the Echo Wasm Gradle plugin (`dev.brahmkshatriya.echo.wasm`) from Maven Central to compile and package `.ewasm` extensions targeting `wasmWasi`.
