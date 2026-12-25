package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Stable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

operator fun PaddingValues.plus(other: PaddingValues): PaddingValues =
    AddedPaddingValues(this, other)

fun PaddingValues.minus(
    other: PaddingValues,
    minimum: PaddingValues = PaddingValues.Zero,
): PaddingValues = SubtractedPaddingValues(this, other, minimum)

@Stable
private data class AddedPaddingValues(
    private val first: PaddingValues,
    private val second: PaddingValues,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
        first.calculateLeftPadding(layoutDirection) + second.calculateLeftPadding(layoutDirection)

    override fun calculateTopPadding(): Dp =
        first.calculateTopPadding() + second.calculateTopPadding()

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
        first.calculateRightPadding(layoutDirection) + second.calculateRightPadding(layoutDirection)

    override fun calculateBottomPadding(): Dp =
        first.calculateBottomPadding() + second.calculateBottomPadding()
}

@Stable
private data class SubtractedPaddingValues(
    private val first: PaddingValues,
    private val second: PaddingValues,
    private val minimum: PaddingValues,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
        maxOf(
            first.calculateLeftPadding(layoutDirection) - second.calculateLeftPadding(layoutDirection),
            minimum.calculateLeftPadding(layoutDirection),
        )

    override fun calculateTopPadding(): Dp =
        maxOf(
            first.calculateTopPadding() - second.calculateTopPadding(),
            minimum.calculateTopPadding(),
        )

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
        maxOf(
            first.calculateRightPadding(layoutDirection) - second.calculateRightPadding(layoutDirection),
            minimum.calculateRightPadding(layoutDirection),
        )

    override fun calculateBottomPadding(): Dp =
        maxOf(
            first.calculateBottomPadding() - second.calculateBottomPadding(),
            minimum.calculateBottomPadding(),
        )
}
