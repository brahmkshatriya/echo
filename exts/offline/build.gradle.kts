plugins {
    id("dev.brahmkshatriya.echo.wasm")
}

group = property("GROUP").toString() + ".extensions"
version = property("VERSION").toString()

echoExtensionRepo {
    packageId = "dev.brahmkshatriya.echo.builtin.offline"
    version = "0.1.0"
    versionCode = 1
    minEchoVersion = "0.0.1"
    author("Echo Team")
    license = "GPL-3.0"

    extension("echo-offline") {
        name = "Offline"
        description = "Local music, tags, lyrics & playlists."
        icon = "icon.png"
        tags("Offline", "Local", "Audio", "Lyrics")
        permissions {
            http("api.deezer.com", "*.dzcdn.net", "itunes.apple.com", "*.mzstatic.com")
            files()
        }
    }
}
