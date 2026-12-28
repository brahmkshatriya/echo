package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.brahmkshatriya.echo.app.ui.components.ExpandableMarkdownText
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.MediaList
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.Track
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_chevron_right
import org.jetbrains.compose.resources.painterResource

@Immutable
internal data class SheetMetadataEntry(
    val label: String,
    val value: String,
)

private val SheetDetailsGroupKeys: Set<Any> = setOf(
    "sheet-details-playability",
    "sheet-details-related",
    "sheet-details-metadata",
    "sheet-details-description",
)

@Composable
internal fun ItemMoreDetailsSection(
    controller: ItemMoreSheetController,
    extensionPackageId: String?,
    onNavigateMedia: (MediaItem) -> Unit,
    onLinkClick: (String) -> Unit,
    scrollable: Boolean = false,
    horizontalPadding: PaddingValues = PaddingValues(horizontal = SheetHorizontalPadding),
    verticalPadding: PaddingValues = PaddingValues(top = 2.dp, bottom = 6.dp),
    modifier: Modifier = Modifier,
) {
    val target = controller.currentTarget
    val mediaItem = (target as? MoreSheetTarget.Media)?.item
    val relatedMediaItems = remember(mediaItem) { buildRelatedMediaItems(mediaItem) }
    val entries = remember(target, controller.followerCount, controller.extension?.name) {
        buildSheetMetadataEntries(
            target = target,
            followerCount = controller.followerCount,
            extensionName = controller.extension?.name,
        )
    }
    val playabilityNote = if (mediaItem is Track && mediaItem.playability != Playability.Playable) {
        playabilityReason(mediaItem.playability)
    } else {
        null
    }
    val description = mediaItem?.description?.trim()?.takeIf { it.isNotEmpty() }
    val descriptionTitle = if (mediaItem is Artist) "About" else "Description"

    if (scrollable) {
        ItemMoreScrollableDetailsList(
            playabilityNote = playabilityNote,
            relatedMediaItems = relatedMediaItems,
            entries = entries,
            descriptionTitle = descriptionTitle,
            description = description,
            resetKey = controller.accentSeedKey,
            extensionPackageId = extensionPackageId,
            horizontalPadding = horizontalPadding,
            verticalPadding = verticalPadding,
            onNavigateMedia = onNavigateMedia,
            onLinkClick = onLinkClick,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(verticalPadding)
            .padding(horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (playabilityNote != null) {
            SheetPlayabilityBanner(reason = playabilityNote)
        }
        if (relatedMediaItems.isNotEmpty()) {
            SheetDetailsSurfaceCard {
                SheetRelatedMediaContent(
                    items = relatedMediaItems,
                    extensionPackageId = extensionPackageId,
                    onNavigateMedia = onNavigateMedia,
                )
            }
        }
        if (entries.isNotEmpty()) {
            SheetDetailsSurfaceCard {
                SheetMetadataContent(entries = entries)
            }
        }
        if (description != null) {
            SheetDetailsSurfaceCard {
                SheetDescriptionContent(
                    title = descriptionTitle,
                    markdown = description,
                    resetKey = controller.accentSeedKey,
                    onLinkClick = onLinkClick,
                )
            }
        }
    }
}

@Composable
private fun ItemMoreScrollableDetailsList(
    playabilityNote: String?,
    relatedMediaItems: List<SheetRelatedMediaRowSpec>,
    entries: List<SheetMetadataEntry>,
    descriptionTitle: String,
    description: String?,
    resetKey: String,
    extensionPackageId: String?,
    horizontalPadding: PaddingValues,
    verticalPadding: PaddingValues,
    onNavigateMedia: (MediaItem) -> Unit,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val cardColors = CardDefaults.cardColors(
        containerColor = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurface,
    )
    val playabilityColors = CardDefaults.cardColors(
        containerColor = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
    )
    val cardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = Modifier.padding(horizontalPadding)

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = verticalPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (playabilityNote != null) {
            sheetDetailsCardGroup(
                listState = listState,
                key = "sheet-details-playability",
                radius = 16.dp,
                colors = playabilityColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                Text(
                    text = playabilityNote,
                    style = typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
        if (relatedMediaItems.isNotEmpty()) {
            sheetDetailsCardGroup(
                listState = listState,
                key = "sheet-details-related",
                radius = SheetGroupOuterRadius,
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SheetRelatedMediaContent(
                    items = relatedMediaItems,
                    extensionPackageId = extensionPackageId,
                    onNavigateMedia = onNavigateMedia,
                )
            }
        }
        if (entries.isNotEmpty()) {
            sheetDetailsCardGroup(
                listState = listState,
                key = "sheet-details-metadata",
                radius = SheetGroupOuterRadius,
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SheetMetadataContent(entries = entries)
            }
        }
        if (description != null) {
            sheetDetailsCardGroup(
                listState = listState,
                key = "sheet-details-description",
                radius = SheetGroupOuterRadius,
                colors = cardColors,
                elevation = cardElevation,
                modifier = cardModifier,
            ) {
                SheetDescriptionContent(
                    title = descriptionTitle,
                    markdown = description,
                    resetKey = resetKey,
                    onLinkClick = onLinkClick,
                )
            }
        }
    }
}

private fun LazyListScope.sheetDetailsCardGroup(
    listState: LazyListState,
    key: String,
    radius: Dp,
    colors: CardColors,
    elevation: CardElevation,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    materialGroup(
        lazyListState = listState,
        roundedCornerRadius = radius,
        ignoredStickyHeaderKeys = SheetDetailsGroupKeys,
    ) {
        card(
            key = key,
            contentType = key,
            colors = colors,
            elevation = elevation,
            modifier = modifier,
            content = content,
        )
    }
}

@Composable
private fun SheetDetailsSurfaceCard(
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(SheetGroupOuterRadius),
        color = colorScheme.surfaceContainerHigh,
        contentColor = colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Immutable
private data class SheetRelatedMediaRowSpec(
    val id: String,
    val item: MediaItem,
    val title: String,
    val subtitle: String,
)

private fun artistRelatedRowSpec(idx: Int, artist: Artist): SheetRelatedMediaRowSpec =
    SheetRelatedMediaRowSpec(
        id = "artist:${artist.id}:$idx",
        item = artist,
        title = artist.name,
        subtitle = artist.subtitle?.takeIf { it.isNotBlank() } ?: "Artist",
    )

private fun buildRelatedMediaItems(item: MediaItem?): List<SheetRelatedMediaRowSpec> = when (item) {
    is Track -> buildList {
        item.artists.forEachIndexed { idx, artist -> add(artistRelatedRowSpec(idx, artist)) }
        item.album?.let { album ->
            val albumMeta = buildList {
                add("Album")
                album.trackCount?.let { count -> add("$count ${trackCountUnitLabel(album, count)}") }
                formatPartialDate(album.releaseDate)?.let(::add)
            }.joinToString(" • ")
            add(
                SheetRelatedMediaRowSpec(
                    id = "album:${album.id}",
                    item = album,
                    title = album.title,
                    subtitle = albumMeta,
                ),
            )
        }
    }
    is MediaList -> item.artists.mapIndexed(::artistRelatedRowSpec)
    else -> emptyList()
}

@Composable
private fun SheetRelatedMediaContent(
    items: List<SheetRelatedMediaRowSpec>,
    extensionPackageId: String?,
    onNavigateMedia: (MediaItem) -> Unit,
) {
    items.forEach { row ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onNavigateMedia(row.item) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaCover(
                item = row.item,
                extensionPackageId = extensionPackageId,
                showListStack = row.item is MediaList,
                compact = true,
                modifier = Modifier.width(40.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = row.title,
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = row.subtitle,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SheetMetadataContent(entries: List<SheetMetadataEntry>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        entries.forEach { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.label,
                    style = typography.labelLarge,
                    color = colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = entry.value,
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SheetDescriptionContent(
    title: String,
    markdown: String,
    resetKey: String,
    onLinkClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colorScheme.onSurfaceVariant,
        )
        ExpandableMarkdownText(
            markdown = markdown,
            onLinkClick = onLinkClick,
            resetKey = resetKey,
        )
    }
}

private fun buildSheetMetadataEntries(
    target: MoreSheetTarget,
    followerCount: Long?,
    extensionName: String?,
): List<SheetMetadataEntry> = buildList {
    when (target) {
        is MoreSheetTarget.Media -> appendMediaMetadata(target.item, followerCount)
        is MoreSheetTarget.Category -> appendCategoryMetadata(target.category)
        is MoreSheetTarget.Feed -> appendFeedMetadata(target.ref)
    }
    if (!extensionName.isNullOrBlank()) {
        add(SheetMetadataEntry("Source", extensionName))
    }
}

private fun MutableList<SheetMetadataEntry>.appendMediaMetadata(
    item: MediaItem,
    followerCount: Long?,
) {
    add(SheetMetadataEntry("Type", mediaTypeLabel(item)))
    when (item) {
        is Track -> {
            formatDurationMs(item.durationMs)?.let { add(SheetMetadataEntry("Duration", it)) }
            item.plays?.let { add(SheetMetadataEntry("Plays", formatCompactCount(it))) }
            formatPartialDate(item.releaseDate)?.let { add(SheetMetadataEntry("Released", it)) }
            if (item.genres.isNotEmpty()) {
                add(SheetMetadataEntry("Genres", item.genres.joinToString(", ")))
            }
            item.album?.label?.takeIf { it.isNotBlank() }?.let { add(SheetMetadataEntry("Label", it)) }
            item.isrc?.takeIf { it.isNotBlank() }?.let { add(SheetMetadataEntry("ISRC", it)) }
            if (item.streamables.isNotEmpty()) {
                val labels = item.streamables.mapNotNull { it.label }.distinct()
                if (labels.isNotEmpty()) {
                    add(SheetMetadataEntry("Streams", labels.joinToString(", ")))
                }
            }
        }
        is MediaList -> {
            item.trackCount?.let { count ->
                add(SheetMetadataEntry("Length", "$count ${trackCountUnitLabel(item, count)}"))
            }
            formatDurationMs(item.durationMs)?.let { add(SheetMetadataEntry("Duration", it)) }
            formatPartialDate(item.date)?.let { add(SheetMetadataEntry("Date", it)) }
            item.label?.takeIf { it.isNotBlank() }?.let { add(SheetMetadataEntry("Label", it)) }
        }
        is Artist -> {
            followerCount?.let { add(SheetMetadataEntry("Followers", formatCompactCount(it))) }
            item.subtitle
                ?.takeIf { it.isNotBlank() && (followerCount == null || !isFollowerCountSubtitle(it)) }
                ?.let { add(SheetMetadataEntry("Info", it)) }
        }
    }
}

private fun MutableList<SheetMetadataEntry>.appendCategoryMetadata(
    category: StandardFeedItem.Category,
) {
    add(SheetMetadataEntry("Type", "Category"))
    category.subtitle?.takeIf { it.isNotBlank() }?.let { add(SheetMetadataEntry("Details", it)) }
    category.feed?.let { feed ->
        feed.title?.takeIf { it.isNotBlank() && it != category.title }?.let {
            add(SheetMetadataEntry("Feed", it))
        }
        appendFeedQueryMetadata(feed)
    }
}

private fun MutableList<SheetMetadataEntry>.appendFeedMetadata(ref: FeedRef) {
    add(SheetMetadataEntry("Type", "Feed"))
    ref.subtitle?.takeIf { it.isNotBlank() }?.let { add(SheetMetadataEntry("Details", it)) }
    appendFeedQueryMetadata(ref)
}

private fun MutableList<SheetMetadataEntry>.appendFeedQueryMetadata(ref: FeedRef) {
    val query = ref.query ?: return
    query.search?.takeIf { it.isNotBlank() }?.let { add(SheetMetadataEntry("Search", it)) }
    query.sortId?.takeIf { it.isNotBlank() }?.let { sort ->
        val order = if (query.isReversed) "$sort (reversed)" else sort
        add(SheetMetadataEntry("Sort", order))
    }
    val activeFilters = query.filters.values.flatten().filter { it.isNotBlank() }
    if (activeFilters.isNotEmpty()) {
        add(SheetMetadataEntry("Filters", activeFilters.joinToString(", ")))
    }
}
