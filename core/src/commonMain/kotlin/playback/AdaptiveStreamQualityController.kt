package dev.brahmkshatriya.echo.app.playback

import androidx.compose.runtime.Immutable
import dev.brahmkshatriya.knetworkquality.NetworkQualitySnapshot
import dev.brahmkshatriya.knetworkquality.NetworkTransport
import kotlin.math.roundToLong

private const val SAFETY_HEADROOM_FACTOR = 0.35
private const val METERED_DEFAULT_CAP_BPS = 320_000L
private const val METERED_SLOW_CAP_BPS = 128_000L
private const val DOWNGRADE_HEADROOM_RATIO = 1.4
private const val UPGRADE_HEADROOM_RATIO = 3.5
internal const val AUTO_STALL_TRIGGER_MS = 2_500L
internal const val AUTO_DOWNGRADE_COOLDOWN_MS = 12_000L
internal const val AUTO_UPGRADE_COOLDOWN_MS = 20_000L
internal const val AUTO_UPGRADE_STABLE_PLAYBACK_MS = 15_000L

@Immutable
data class AdaptiveQualityCandidate(
    val id: String,
    val bitrateBps: Int,
)

/**
 * Pure adaptive stream-quality selector driven by [NetworkQualitySnapshot] from `knetworkquality`.
 */
internal object AdaptiveStreamQualitySelector {
    /**
     * Maximum recommended audio bitrate (bps) for [snapshot], or `null` when unrestricted.
     */
    fun targetMaxAudioBitrateBps(snapshot: NetworkQualitySnapshot): Int? {
        if (!snapshot.isConnected || snapshot.transport == NetworkTransport.Offline) return 0
        var budget = snapshot.recommendedBitrateBps(SAFETY_HEADROOM_FACTOR) ?: return null
        if (snapshot.isMetered && snapshot.measuredThroughputBps == null) {
            val linkBps = snapshot.linkDownstreamBandwidthBps
            val cap = if (linkBps != null && linkBps < 2_000_000L) {
                METERED_SLOW_CAP_BPS
            } else {
                METERED_DEFAULT_CAP_BPS
            }
            budget = minOf(budget, cap)
        }
        return budget.coerceIn(32_000L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Orders [candidates] with the optimal network-matched quality first, followed by lower
     * fallbacks descending and higher fallbacks ascending.
     */
    fun orderCandidates(
        snapshot: NetworkQualitySnapshot,
        candidates: List<AdaptiveQualityCandidate>,
    ): List<AdaptiveQualityCandidate> {
        if (candidates.size <= 1) return candidates
        val asc = candidates.sortedBy { it.bitrateBps }
        val chosen = pickBestCandidate(snapshot, asc)
        val belowDesc = asc.filter { it.id != chosen.id && it.bitrateBps <= chosen.bitrateBps }.reversed()
        val aboveAsc = asc.filter { it.id != chosen.id && it.bitrateBps > chosen.bitrateBps }
        return listOf(chosen) + belowDesc + aboveAsc
    }

    /**
     * Evaluates whether an actively playing remote track should switch to a lower or higher
     * quality in Auto mode. Returns the target candidate ID, or `null` to stay on [currentId].
     */
    fun evaluateMidPlaybackSwitch(
        snapshot: NetworkQualitySnapshot,
        candidates: List<AdaptiveQualityCandidate>,
        currentId: String,
        isStallingNow: Boolean,
        elapsedSinceLastSwitchMs: Long,
        stablePlaybackMs: Long,
    ): String? {
        if (candidates.size <= 1) return null
        val asc = candidates.sortedBy { it.bitrateBps }
        val currentIndex = asc.indexOfFirst { it.id == currentId }
        if (currentIndex < 0) return null
        val current = asc[currentIndex]

        // 1. Protective downgrade on active stall or severe bandwidth drop.
        if (elapsedSinceLastSwitchMs >= AUTO_DOWNGRADE_COOLDOWN_MS && currentIndex > 0) {
            if (isStallingNow) {
                val target = pickBestCandidate(snapshot, asc.subList(0, currentIndex))
                if (target.bitrateBps < current.bitrateBps) return target.id
                return null
            }
            val effectiveBps = snapshot.effectiveBandwidthBps
            if (effectiveBps != null && effectiveBps > 0L &&
                effectiveBps < (current.bitrateBps * DOWNGRADE_HEADROOM_RATIO).roundToLong()
            ) {
                val target = pickBestCandidate(snapshot, asc.subList(0, currentIndex))
                if (target.bitrateBps < current.bitrateBps) return target.id
            }
        }

        // 2. Steady upgrade when network has been consistently strong and stall-free.
        if (
            !isStallingNow &&
            snapshot.stallLevel == 0 &&
            currentIndex < asc.lastIndex &&
            elapsedSinceLastSwitchMs >= AUTO_UPGRADE_COOLDOWN_MS &&
            stablePlaybackMs >= AUTO_UPGRADE_STABLE_PLAYBACK_MS
        ) {
            val effectiveBps = snapshot.effectiveBandwidthBps
            val upgradeTarget = if (effectiveBps == null) {
                val isFastUnmetered = !snapshot.isMetered &&
                    !snapshot.isSaveDataEnabled &&
                    (snapshot.transport == NetworkTransport.Wifi || snapshot.transport == NetworkTransport.Ethernet)
                if (isFastUnmetered) asc.last() else null
            } else {
                val upgradeBudget = (effectiveBps / UPGRADE_HEADROOM_RATIO).roundToLong()
                val cappedBudget = if (snapshot.isMetered && snapshot.measuredThroughputBps == null) {
                    minOf(upgradeBudget, METERED_DEFAULT_CAP_BPS)
                } else {
                    upgradeBudget
                }
                asc.lastOrNull { it.bitrateBps > current.bitrateBps && it.bitrateBps <= cappedBudget }
            }
            if (upgradeTarget != null && upgradeTarget.id != currentId) {
                return upgradeTarget.id
            }
        }

        return null
    }

    private fun pickBestCandidate(
        snapshot: NetworkQualitySnapshot,
        sortedAsc: List<AdaptiveQualityCandidate>,
    ): AdaptiveQualityCandidate {
        val maxBps = targetMaxAudioBitrateBps(snapshot) ?: return sortedAsc.last()
        return sortedAsc.lastOrNull { it.bitrateBps <= maxBps } ?: sortedAsc.first()
    }
}
