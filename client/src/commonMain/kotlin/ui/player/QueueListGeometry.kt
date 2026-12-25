package dev.brahmkshatriya.echo.app.ui.player

/** Fixed row/header sizes keep scrollbar destinations independent of which rows were measured. */
internal class QueueListGeometry(
    groupSizes: List<Int>,
    val rowHeightPx: Int,
    headerHeightPx: Int,
    rowSpacingPx: Int = 0,
) {
    val headerIndices = IntArray(groupSizes.size)
    private val offsets = IntArray(groupSizes.sum() + groupSizes.size + 1)

    init {
        populateOffsets(groupSizes, headerHeightPx, rowSpacingPx)
    }

    private fun populateOffsets(
        groupSizes: List<Int>,
        headerHeightPx: Int,
        rowSpacingPx: Int,
    ) {
        var index = 0
        groupSizes.forEachIndexed { group, size ->
            headerIndices[group] = index
            offsets[index + 1] = offsets[index] + headerHeightPx
            index++
            repeat(size) { row ->
                val trailingSpace = if (row == size - 1) rowSpacingPx else 0
                offsets[index + 1] = offsets[index] + rowHeightPx - trailingSpace
                index++
            }
        }
    }

    val contentHeightPx: Int get() = offsets.last()
    val itemCount: Int get() = offsets.lastIndex

    fun scrollOffset(index: Int, offset: Int): Int =
        (offsets[index.coerceIn(0, offsets.lastIndex)] + offset).coerceAtLeast(0)

    fun positionAt(offset: Int): Pair<Int, Int> {
        if (itemCount == 0) return 0 to 0
        val target = offset.coerceIn(0, (contentHeightPx - 1).coerceAtLeast(0))
        var low = 0
        var high = itemCount
        while (low + 1 < high) {
            val middle = (low + high) / 2
            if (offsets[middle] <= target) low = middle else high = middle
        }
        return low to target - offsets[low]
    }

    fun thumbSize(viewportHeight: Int): Float =
        if (contentHeightPx <= viewportHeight) 1f
        else PLAYER_SCROLLBAR_THUMB_SIZE_PERCENT

    fun scrollOffsetForThumb(position: Float, viewportHeight: Int): Int {
        val travel = 1f - thumbSize(viewportHeight)
        if (travel <= 0f) return 0
        val maxScroll = (contentHeightPx - viewportHeight).coerceAtLeast(0)
        return ((position / travel).coerceIn(0f, 1f) * maxScroll).toInt()
    }
}
