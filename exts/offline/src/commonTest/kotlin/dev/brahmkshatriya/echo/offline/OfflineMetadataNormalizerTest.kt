package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.offline.artwork.OfflineArtistImageService
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.kmpstorage.InMemoryKmpStorage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineMetadataNormalizerTest {

    private val defaultSettings = OfflineSettings()
    private val defaultDelimiters = OfflineMetadataNormalizer.parseDelimiters(defaultSettings.artistDelimiters)
    private val defaultExclusions = OfflineMetadataNormalizer.parseExclusions(defaultSettings.artistExclusions)

    @Test
    fun splitsCommaSemicolonAmpersandSlashFeatAndCollabDelimiters() {
        fun split(raw: String, exclusionsRaw: String = ""): List<String> =
            OfflineMetadataNormalizer.resolveArtistRefs(
                rawValues = listOf(raw),
                delimiters = defaultDelimiters,
                exclusionsLower = OfflineMetadataNormalizer.parseExclusions(exclusionsRaw),
            ).map { it.name }

        assertEquals(
            listOf("Shreya Ghoshal", "Ankit Tiwari", "Sandeep Nath"),
            split("Shreya Ghoshal, Ankit Tiwari, Sandeep Nath"),
        )
        assertEquals(
            listOf("Skrillex", "Fred again..", "Flowdan"),
            split("Skrillex; Fred again.. / Flowdan"),
        )
        assertEquals(
            listOf("Daft Punk", "The Weeknd"),
            split("Daft Punk & The Weeknd"),
        )
        assertEquals(
            listOf("Sleeping with Sirens"),
            split("Sleeping with Sirens"),
        )
        assertEquals(
            listOf("Dance with the Dead"),
            split("Dance with the Dead"),
        )
        assertEquals(
            listOf("Malcolm X Orchestra"),
            split("Malcolm X Orchestra"),
        )
        assertEquals(
            listOf("BTS", "Sia"),
            split("BTS/Sia"),
        )
        assertEquals(
            listOf("Nas", "DMX"),
            split("Nas/DMX"),
        )
        assertEquals(
            listOf("Slushii", "Marshmello"),
            OfflineMetadataNormalizer.resolveArtistRefs(
                rawValues = listOf("Slushii x Marshmello"),
                delimiters = defaultDelimiters + "x",
                exclusionsLower = defaultExclusions,
            ).map { it.name },
        )
        assertEquals(
            listOf("Illenium", "Excision"),
            split("Illenium × Excision"),
        )
        assertEquals(
            listOf("Daeya", "Lunnari", "Zeff"),
            split("Daeya (feat. Lunnari & Zeff)"),
        )
        assertEquals(
            listOf("Artist A", "Artist B"),
            split("Artist A w/ Artist B"),
        )
    }

    @Test
    fun protectsBuiltInAndUserExcludedArtistNamesEvenInsideCollaborations() {
        fun split(raw: String, exclusionsRaw: String = ""): List<String> =
            OfflineMetadataNormalizer.resolveArtistRefs(
                rawValues = listOf(raw),
                delimiters = defaultDelimiters,
                exclusionsLower = OfflineMetadataNormalizer.parseExclusions(exclusionsRaw),
            ).map { it.name }

        assertEquals(listOf("Earth, Wind & Fire"), split("Earth, Wind & Fire"))
        assertEquals(listOf("AC/DC"), split("AC/DC"))
        assertEquals(listOf("K/DA"), split("K/DA"))
        assertEquals(listOf("Bob Marley & the Wailers"), split("Bob Marley & the Wailers"))
        assertEquals(
            listOf("Tyler, the Creator", "Kali Uchis"),
            split("Tyler, the Creator, Kali Uchis"),
        )
        assertEquals(
            listOf("Above & Beyond", "Seven Lions"),
            split("Above & Beyond, Seven Lions"),
        )
        assertEquals(
            listOf("Custom, Duo", "Guest"),
            split("Custom, Duo, Guest", exclusionsRaw = "Custom, Duo; Another & Band"),
        )
        assertEquals(
            listOf("Sammy Davis, Jr.", "Frank Sinatra"),
            split("Sammy Davis, Jr., Frank Sinatra"),
        )
    }

    @Test
    fun legacyDelimiterDefaultUpgradesToIncludeCommasAndAmpersands() {
        val parsed = OfflineMetadataNormalizer.parseDelimiters(OfflineMetadataNormalizer.LEGACY_DEFAULT_ARTIST_DELIMITERS)
        assertTrue("," in parsed)
        assertTrue("&" in parsed)
        assertTrue(";" in parsed)
        assertTrue("feat." in parsed)
    }

    @Test
    fun cleansMessyTitlesExtractsFeaturesAndParsesFilenameArtistTitle() {
        fun normalize(
            rawTitle: String?,
            fileName: String,
            artists: List<String> = emptyList(),
        ) = OfflineMetadataNormalizer.normalizeTrack(
            rawTitle = rawTitle,
            fileName = fileName,
            rawArtists = artists,
            rawAlbumArtists = emptyList(),
            settings = defaultSettings,
            delimiters = defaultDelimiters,
            exclusionsLower = defaultExclusions,
        )

        val xuma = normalize(null, "XUMA - ANGEL BITE_.wav")
        assertEquals("ANGEL BITE", xuma.title)
        assertEquals(listOf("XUMA"), xuma.artists.map { it.name })

        val r4rrrr = normalize("r4rrrr - dumbstruck w- zeff", "r4rrrr - dumbstruck w- zeff.wav")
        assertEquals("dumbstruck", r4rrrr.title)
        assertEquals(listOf("r4rrrr", "zeff"), r4rrrr.artists.map { it.name })

        val altair = normalize("altair - ENCODER W_ VEKSYU", "altair - ENCODER W_ VEKSYU.wav")
        assertEquals("ENCODER", altair.title)
        assertEquals(listOf("altair", "VEKSYU"), altair.artists.map { it.name })

        val interval = normalize("Interval Audio - MAKENIX - RAGGARAVE", "Interval Audio - MAKENIX - RAGGARAVE.mp3")
        assertEquals("RAGGARAVE", interval.title)
        assertEquals(listOf("MAKENIX"), interval.artists.map { it.name })

        val noiseAndFeat = normalize(
            "Skrillex - Rumble (feat. Fred again.. & Flowdan) [Official Audio]",
            "01 - Rumble.mp3",
            artists = listOf("Skrillex"),
        )
        assertEquals("Rumble", noiseAndFeat.title)
        assertEquals(listOf("Skrillex", "Fred again..", "Flowdan"), noiseAndFeat.artists.map { it.name })

        val keepEditions = normalize(
            "Sunn Raha Hai (Female Version) [320kbps]",
            "sunn.mp3",
            artists = listOf("Shreya Ghoshal, Ankit Tiwari, Sandeep Nath"),
        )
        assertEquals("Sunn Raha Hai (Female Version)", keepEditions.title)
        assertEquals(
            listOf("Shreya Ghoshal", "Ankit Tiwari", "Sandeep Nath"),
            keepEditions.artists.map { it.name },
        )

        val singleVersion = normalize(
            "Black or White - Single Version",
            "black.mp3",
            artists = listOf("Michael Jackson"),
        )
        assertEquals("Black or White - Single Version", singleVersion.title)
        assertEquals(listOf("Michael Jackson"), singleVersion.artists.map { it.name })

        val numberedFile = normalize(null, "03 - Kretoal - Holographic (VIP) [Free Download].flac")
        assertEquals("Holographic (VIP)", numberedFile.title)
        assertEquals(listOf("Kretoal"), numberedFile.artists.map { it.name })

        val plainNoDash = normalize("5 prime to 3 prime", "5 prime to 3 prime.mp3")
        assertEquals("5 prime to 3 prime", plainNoDash.title)
        assertEquals(emptyList(), plainNoDash.artists)

        val keepWithInEnglishTitle = normalize("Dance With Me", "dance.mp3", artists = listOf("Artist"))
        assertEquals("Dance With Me", keepWithInEnglishTitle.title)
        assertEquals(listOf("Artist"), keepWithInEnglishTitle.artists.map { it.name })

        val keepParenWith = normalize("Stay (With Me)", "stay.mp3", artists = listOf("Artist"))
        assertEquals("Stay (With Me)", keepParenWith.title)
        assertEquals(listOf("Artist"), keepParenWith.artists.map { it.name })

        val inlineFeatWithRemix = normalize(
            "Midnight feat. Guest - Remix",
            "midnight.mp3",
            artists = listOf("Artist"),
        )
        assertEquals("Midnight - Remix", inlineFeatWithRemix.title)
        assertEquals(listOf("Artist", "Guest"), inlineFeatWithRemix.artists.map { it.name })
    }

    @Test
    fun deezerArtistImageSelectorRejectsPlaceholdersAndFuzzyMismatches() {
        assertFalse(
            OfflineArtistImageService.isValidDeezerArtistImageUrl(
                "https://cdn-images.dzcdn.net/images/artist//500x500-000000-80-0-0.jpg",
            ),
        )
        assertFalse(
            OfflineArtistImageService.isValidDeezerArtistImageUrl(
                "https://cdn-images.dzcdn.net/images/artist/d41d8cd98f00b204e9800998ecf8427e/500x500-000000-80-0-0.jpg",
            ),
        )
        assertTrue(
            OfflineArtistImageService.isValidDeezerArtistImageUrl(
                "https://cdn-images.dzcdn.net/images/artist/638e69b9caaf9f9f3f8826febea7b543/500x500-000000-80-0-0.jpg",
            ),
        )

        val hits = listOf(
            OfflineArtistImageService.DeezerArtistHit(
                id = 1,
                name = "r4rrrr",
                pictureBig = "https://cdn-images.dzcdn.net/images/artist//500x500-000000-80-0-0.jpg",
                fans = 0,
            ),
            OfflineArtistImageService.DeezerArtistHit(
                id = 2,
                name = "Rrrrrrrr",
                pictureBig = "https://cdn-images.dzcdn.net/images/artist/11111111111111111111111111111111/500x500-000000-80-0-0.jpg",
                fans = 500,
            ),
        )
        // Must NOT assign Rrrrrrrr's portrait to r4rrrr.
        assertNull(OfflineArtistImageService.selectBestDeezerArtistImage("r4rrrr", hits))

        val goodHits = listOf(
            OfflineArtistImageService.DeezerArtistHit(
                id = 10,
                name = "Xuma",
                pictureBig = "https://cdn-images.dzcdn.net/images/artist/0f6482f8934010c6b46d6889a1247b64/500x500-000000-80-0-0.jpg",
                fans = 22,
            ),
        )
        assertEquals(
            "https://cdn-images.dzcdn.net/images/artist/0f6482f8934010c6b46d6889a1247b64/500x500-000000-80-0-0.jpg",
            OfflineArtistImageService.selectBestDeezerArtistImage("XUMA", goodHits),
        )
    }

    @Test
    fun artistImageCacheTablePersistsAcrossDatabaseReadsAndClears() = runTest {
        val db = OfflineDatabase(InMemoryKmpStorage("test-artist-images"))
        val entry = CachedArtistImage(
            artistId = "ar_test",
            artistName = "Daft Punk",
            imageUrl = "https://cdn-images.dzcdn.net/images/artist/638e69b9caaf9f9f3f8826febea7b543/500x500-000000-80-0-0.jpg",
            coverKey = "artist_1234.jpg",
            fetchedAtMs = 42_000L,
        )
        db.upsertArtistImage(entry)
        assertEquals(entry, db.getArtistImage("ar_test"))
        assertEquals(mapOf("ar_test" to entry), db.loadAllArtistImages())

        db.clearArtistImages()
        assertNull(db.getArtistImage("ar_test"))
        db.close()
    }
}
