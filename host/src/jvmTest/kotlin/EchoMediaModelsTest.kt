package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.ActionTarget
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.AiGenerated
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.FeedButtons
import dev.brahmkshatriya.echo.models.FeedFilter
import dev.brahmkshatriya.echo.models.FeedFilterGroup
import dev.brahmkshatriya.echo.models.FeedFilterOption
import dev.brahmkshatriya.echo.models.FeedQuery
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.FeedSearch
import dev.brahmkshatriya.echo.models.FeedSort
import dev.brahmkshatriya.echo.models.FeedSortOption
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.album
import dev.brahmkshatriya.echo.models.artist
import dev.brahmkshatriya.echo.models.playlist
import dev.brahmkshatriya.echo.models.radio
import dev.brahmkshatriya.echo.models.toImageSource
import dev.brahmkshatriya.echo.models.track
import dev.brahmkshatriya.echo.protocol.EchoCbor
import dev.brahmkshatriya.echo.protocol.EchoWireRequest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
@Suppress("UnnecessaryOptInAnnotation")
class EchoMediaModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun buildersDefaultAndSetAiGeneratedAcrossAllMediaItemTypes() {
        val defaultItems: List<MediaItem> = listOf(
            track("t1", "Human Track"),
            album("a1", "Human Album"),
            artist("r1", "Human Artist"),
            playlist("p1", "Human Playlist"),
            radio("d1", "Human Radio"),
        )
        defaultItems.forEach { item ->
            assertEquals(AiGenerated.No, item.aiGenerated)
        }

        val mixedItems: List<MediaItem> = listOf(
            track("t2", "Partial Track") { aiGenerated = AiGenerated.Partially },
            album("a2", "AI Album") { aiGenerated = AiGenerated.Yes },
            artist("r2", "AI Artist") { aiGenerated = AiGenerated.Yes },
            playlist("p2", "Partial Playlist") { aiGenerated = AiGenerated.Partially },
            radio("d2", "AI Radio") { aiGenerated = AiGenerated.Yes },
        )
        assertEquals(AiGenerated.Partially, (mixedItems[0] as Track).aiGenerated)
        assertEquals(AiGenerated.Yes, (mixedItems[1] as Album).aiGenerated)
        assertEquals(AiGenerated.Yes, (mixedItems[2] as Artist).aiGenerated)
        assertEquals(AiGenerated.Partially, (mixedItems[3] as Playlist).aiGenerated)
        assertEquals(AiGenerated.Yes, (mixedItems[4] as Radio).aiGenerated)

        val decodedCbor = mixedItems.map { item ->
            val encoded = EchoCbor.encodeToByteArray(item)
            EchoCbor.decodeFromByteArray<MediaItem>(encoded)
        }
        assertEquals(mixedItems, decodedCbor)
    }

    @Test
    fun jsonSerializationAndBackwardsCompatDefault() {
        val partial = track("t-ai", "AI Remix") {
            aiGenerated = AiGenerated.Partially
        }
        val encoded = json.encodeToString(partial)
        val decoded = json.decodeFromString<Track>(encoded)
        assertEquals(AiGenerated.Partially, decoded.aiGenerated)

        val legacyTrack = json.decodeFromString<Track>("""{"id":"legacy","title":"Old Track"}""")
        assertEquals(AiGenerated.No, legacyTrack.aiGenerated)
    }

    @Test
    fun feedButtonsQueryAndPagedTracksRoundTripOverCborAndJson() {
        val query = FeedQuery(
            search = "midnight",
            sortId = "plays",
            isReversed = true,
            filters = mapOf(
                "duration" to listOf("short"),
                "genre" to listOf("electronic", "ambient"),
                "hide_explicit" to listOf(FeedQuery.TOGGLE_TRUE),
            ),
            excludedFilters = mapOf(
                "genre" to listOf("metal"),
            ),
        )
        assertEquals("short", query.filter("duration"))
        assertEquals(listOf("electronic", "ambient"), query.filters("genre"))
        assertEquals(listOf("metal"), query.excludedFilters("genre"))
        assertTrue(query.isToggled("hide_explicit"))

        val ref = FeedRef(
            id = "custom:catalog",
            title = "Catalog",
            extras = mapOf("scope" to "all"),
            query = query,
        )
        val buttons = FeedButtons(
            search = FeedSearch.Custom(placeholder = "Search catalog", submitOnly = true),
            sort = FeedSort.Custom(
                options = listOf(
                    FeedSortOption("plays", "Most played", supportsReverse = true),
                    FeedSortOption("newest", "Newest"),
                ),
                selectedId = "plays",
                isReversed = true,
                supportsReverse = true,
            ),
            filter = FeedFilter.Custom(
                groups = listOf(
                    FeedFilterGroup.Single(
                        id = "duration",
                        title = "Duration",
                        options = listOf(FeedFilterOption("short", "Under 4m", selected = true, count = 12)),
                        inline = true,
                    ),
                    FeedFilterGroup.Multi(
                        id = "genre",
                        title = "Genres",
                        options = listOf(
                            FeedFilterOption("electronic", "Electronic", selected = true),
                            FeedFilterOption("metal", "Metal", excluded = true),
                        ),
                        supportsExclude = true,
                    ),
                    FeedFilterGroup.Toggle(
                        id = "hide_explicit",
                        title = "Hide explicit",
                        selected = true,
                        inline = true,
                    ),
                ),
            ),
            customFeed = ref,
            showPlayAndShuffle = true,
            customTracks = FeedRef("custom:play-queue", extras = mapOf("mix" to "1")),
        )

        val decodedRefCbor = EchoCbor.decodeFromByteArray<FeedRef>(EchoCbor.encodeToByteArray(ref))
        assertEquals(ref, decodedRefCbor)

        val decodedButtonsCbor = EchoCbor.decodeFromByteArray<FeedButtons>(EchoCbor.encodeToByteArray(buttons))
        assertEquals(buttons, decodedButtonsCbor)

        val decodedButtonsJson = json.decodeFromString<FeedButtons>(json.encodeToString(buttons))
        assertEquals(buttons, decodedButtonsJson)

        val legacyRef = json.decodeFromString<FeedRef>("""{"id":"old-ref"}""")
        assertNull(legacyRef.query)
    }

    @Test
    fun actionableCategoryFeedRefAndWireRequestsRoundTrip() {
        val feedRef = FeedRef(
            id = "genre:electronic",
            title = "Electronic",
            subtitle = "Curated charts",
            cover = "https://cdn.example.com/electronic.jpg".toImageSource(),
            actions = setOf(ItemAction.Play, ItemAction.Radio, ItemAction.Save, ItemAction.Share),
            extras = mapOf("permalink_url" to "https://example.com/genres/electronic"),
        )
        val category = StandardFeedItem.Category(
            id = "cat:electronic",
            title = "Electronic",
            subtitle = "Top tracks & mixes",
            image = "https://cdn.example.com/electronic.jpg".toImageSource(),
            backgroundColor = "#3B82F6",
            feed = feedRef,
            actions = setOf(ItemAction.Play, ItemAction.Follow, ItemAction.Share),
            extras = mapOf("slug" to "electronic"),
        )
        val song = track("tr-act", "Pulse") {
            actions(ItemAction.Play, ItemAction.Like, ItemAction.Share)
        }

        val actionables: List<Actionable> = listOf(song, category, feedRef)
        val decodedActionables = actionables.map { entity ->
            val bytes = EchoCbor.encodeToByteArray<Actionable>(entity)
            EchoCbor.decodeFromByteArray<Actionable>(bytes)
        }
        assertEquals(actionables, decodedActionables)

        val wireRequests: List<EchoWireRequest> = listOf(
            EchoWireRequest.ActionShare(category),
            EchoWireRequest.ActionIsLiked(feedRef),
            EchoWireRequest.ActionSetSaved(feedRef, saved = true),
            EchoWireRequest.ActionIsFollowing(category),
            EchoWireRequest.RadioFrom(category, context = feedRef),
            EchoWireRequest.ActionCustom(
                id = "pin",
                context = ActionContext(
                    target = ActionTarget.Category,
                    category = category,
                    feedRef = feedRef,
                ),
            ),
        )
        val decodedRequests = wireRequests.map { req ->
            val bytes = EchoCbor.encodeToByteArray<EchoWireRequest>(req)
            EchoCbor.decodeFromByteArray<EchoWireRequest>(bytes)
        }
        assertEquals(wireRequests, decodedRequests)

        val categoryCtx = ActionContext(
            target = ActionTarget.Category,
            category = category,
            feedRef = feedRef,
        )
        assertEquals(category, categoryCtx.actionable)

        val spec = CustomActionSpec(
            id = "pin",
            label = "Pin category",
            targets = setOf(ActionTarget.Category, ActionTarget.Feed),
            subtitle = "Keep near the top of Home",
        )
        val decodedSpec = EchoCbor.decodeFromByteArray<CustomActionSpec>(EchoCbor.encodeToByteArray(spec))
        assertEquals(spec, decodedSpec)
    }
}
