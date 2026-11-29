package dev.brahmkshatriya.echo.app.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes.Companion.Circle
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.shapes
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.brahmkshatriya.echo.app.ui.Media
import dev.brahmkshatriya.echo.app.ui.components.BetterImage
import dev.brahmkshatriya.echo.app.ui.components.CircleCutoutShape
import dev.brahmkshatriya.echo.app.ui.components.FastScrollbar
import dev.brahmkshatriya.echo.app.ui.components.LocalMainBackStack
import dev.brahmkshatriya.echo.app.ui.components.isCompactListWindow
import dev.brahmkshatriya.echo.app.ui.components.listHeader
import dev.brahmkshatriya.echo.app.ui.components.materialGroup
import dev.brahmkshatriya.echo.app.ui.components.rememberCompactListHeaders
import dev.brahmkshatriya.echo.app.ui.components.rememberScrollbarThumbMover
import dev.brahmkshatriya.echo.app.ui.components.scrollbarState
import dev.brahmkshatriya.echo.app.ui.components.stickyHeaderEdgeMask
import dev.brahmkshatriya.echo.app.ui.theme.LocalSurfaceColor
import echo.client.generated.resources.Res
import echo.client.generated.resources.ic_back
import org.jetbrains.compose.resources.painterResource

private const val HomeHeaderContentType = "home-header"
private const val HomeGroupCount = 5
private const val HomeItemsPerGroup = 11
private const val HomeListItemsPerGroup = HomeItemsPerGroup + 1
private const val HomeScrollableItems = HomeGroupCount * HomeItemsPerGroup

private fun homeScrollbarItemIndex(rawIndex: Int): Int {
    val group = rawIndex / HomeListItemsPerGroup
    val indexInGroup = rawIndex % HomeListItemsPerGroup
    return group * HomeItemsPerGroup + indexInGroup - 1
}

private fun homeLazyListItemIndex(scrollbarIndex: Int): Int {
    val index = scrollbarIndex.coerceIn(0, HomeScrollableItems - 1)
    val group = index / HomeItemsPerGroup
    val indexInGroup = index % HomeItemsPerGroup
    return if (indexInGroup == 0) group * HomeListItemsPerGroup
    else group * HomeListItemsPerGroup + indexInGroup + 1
}

@Composable
fun Header(i: String) {
    val list = remember(i) { listOf("Header $i", "Apple", "Banana", "Cinnamon") }
    val selected = remember { mutableIntStateOf(0) }

    val extraSmall = shapes.extraSmall
    MaterialExpressiveTheme(
        shapes = shapes.copy(extraSmall = shapes.large),
    ) {
        ButtonGroup(
            {
                ButtonGroupDefaults.OverflowIndicator(
                    it,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colorScheme.secondary.copy(alpha = 0.25f),
                        contentColor = colorScheme.onSurface,
                    )
                )
            },
            expandedRatio = 0.08f,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(10.dp, 4.dp),
        ) {
            list.forEachIndexed { i, item ->
                customItem({
                    val interactionSource = remember { MutableInteractionSource() }
                    ToggleButton(
                        modifier = Modifier.animateWidth(interactionSource),
                        interactionSource = interactionSource,
                        checked = i == selected.intValue,
                        onCheckedChange = {
                            if (it) selected.intValue = i
                        },
                        contentPadding = PaddingValues(vertical = 8.dp),
                        colors = FilledTonalToggleButtonDefaults.colors(
                            containerColor = colorScheme.secondary.copy(alpha = 0.25f),
                            contentColor = colorScheme.onSurface,
                            checkedContainerColor = colorScheme.secondary,
                            checkedContentColor = colorScheme.onSecondary,
                        ),
                    ) {
                        Row {
                            Spacer(Modifier.width(16.dp))
                            Text(item, softWrap = false)
                            Spacer(Modifier.width(16.dp))
                        }
                    }
                }, {
                    MaterialExpressiveTheme(
                        shapes = shapes.copy(extraSmall = extraSmall),
                    ) {
                        SelectableDropdownMenuItem(
                            selected = i == selected.intValue,
                            onClick = {
                                selected.intValue = i
                                it.dismiss()
                            },
                            text = { Text(item) },
                            shapes = MenuDefaults.itemShape(i, list.size),
                        )
                    }
                })
            }
        }
    }
}

@Composable
fun Home() {
    val compactWindow = isCompactListWindow()
    val showAccountInTopBar = useBottomNavigationBar()
    val appBarState = rememberTopAppBarState()
    val scrollBehavior = if (compactWindow) {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(appBarState)
    } else {
        TopAppBarDefaults.enterAlwaysScrollBehavior(appBarState)
    }
    Scaffold(
        modifier = Modifier.fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = Color.Unspecified,
        contentColor = LocalContentColor.current,
        topBar = {
            TopAppBar(
                expandedHeight = 56.dp,
                colors = TopAppBarColors(
                    containerColor = Color.Unspecified,
                    scrolledContainerColor = Color.Unspecified,
                    navigationIconContentColor = LocalContentColor.current,
                    titleContentColor = LocalContentColor.current,
                    actionIconContentColor = LocalContentColor.current,
                    subtitleContentColor = LocalContentColor.current
                ),
                title = {
                    Text(
                        buildAnnotatedString {
                            append("Good Afternoon, ")
                            withStyle(
                                style = SpanStyle(
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.primary
                                )
                            ) {
                                append("Shivam")
                            }
                        },
                        fontSize = 20.sp,
                        modifier = Modifier.offset(x = (-6).dp).padding(top = 8.dp)
                    )
                },
                navigationIcon = {
                    val backStack = LocalMainBackStack.current
                    val visible = backStack != null && backStack.size > 1
                    AnimatedVisibility(visible) {
                        IconButton({
                            backStack?.removeLastOrNull()
                        }, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(Res.drawable.ic_back), "Back")
                        }
                    }
                },
                actions = {
                    if (showAccountInTopBar) AccountSwitcher(Modifier.padding(top = 8.dp))
                },
                scrollBehavior = scrollBehavior,
                contentPadding = TopAppBarDefaults.ContentPadding
            )
        },
        floatingActionButton = {

        }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(bottom = 8.dp)) {
            val listState = rememberLazyListState()
            val headerPinning = rememberCompactListHeaders(listState, compactWindow)
            val headerOffset = if (headerPinning != null) headerPinning::offset else null
            val scrollbarState = listState.scrollbarState(
                itemsAvailable = HomeScrollableItems,
                itemIndex = { homeScrollbarItemIndex(it.index) },
                isScrollbarItem = { it.contentType != HomeHeaderContentType },
            )

            val backStack = LocalMainBackStack.current
            val cardColors = CardDefaults.cardColors(
                containerColor = LocalSurfaceColor.current,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
                    .padding(innerPadding)
                    .then(headerPinning?.scrollModifier ?: Modifier),
            ) {
                val pinHeaders = headerPinning?.pinned ?: true
                (0..4).forEach { i ->
                    val headerKey = "Header $i"
                    listHeader(headerKey, HomeHeaderContentType, pinHeaders) {
                        Box(
                            (headerPinning?.measureModifier ?: Modifier)
                                .stickyHeaderEdgeMask(
                                    listState,
                                    headerKey,
                                    headerOffset = headerOffset
                                )
                        ) {
                            Header(i.toString())
                        }
                    }
                    materialGroup(
                        listState,
                        stickyHeaderOffset = headerOffset,
                        minimumViewportTopPadding = if (compactWindow) 8.dp else null,
                    ) {
                        (0..10).forEach {
                            card(
                                modifier = Modifier.padding(horizontal = 8.dp),
                                key = "$i$it",
                                contentType = i,
                                colors = cardColors
                            ) {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            backStack?.add(Media(it.toString()))
                                        }.padding(16.dp, 24.dp)
                                ) { Text("Item $it") }
                            }
                        }
                    }
                }
            }
            FastScrollbar(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(innerPadding)
                    .align(Alignment.TopEnd),
                state = scrollbarState,
                scrollInProgress = listState.isScrollInProgress,
                onThumbMoved = rememberScrollbarThumbMover(
                    itemsAvailable = HomeScrollableItems,
                    itemSize = {
                        listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.contentType != HomeHeaderContentType }
                            ?.size ?: 0
                    },
                ) { index, scrollOffset ->
                    listState.requestScrollToItem(homeLazyListItemIndex(index), scrollOffset)
                }
            )
        }
    }
}

@Composable
internal fun AccountSwitcher(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.BottomEnd) {
        IconButton(
            onClick = { },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.semantics { contentDescription = "Switch account" },
        ) {
            BetterImage(
                model = { "https://avatars.githubusercontent.com/u/69040506" },
                contentDescription = "Shivam",
                modifier = Modifier.clip(CircleCutoutShape(16.dp, 2.dp, 2.dp))
                    .padding(4.dp).clip(Circle.toShape()),
            )
        }
        BetterImage(
            model = { "https://play-lh.googleusercontent.com/7ynvVIRdhJNAngCg_GI7i8TtH8BqkJYmffeUHsG-mJOdzt1XLvGmbsKuc5Q1SInBjDKN" },
            contentDescription = "Spotify",
            modifier = Modifier.padding(8.dp).size(12.dp).clip(Circle.toShape()),
        )
    }
}
