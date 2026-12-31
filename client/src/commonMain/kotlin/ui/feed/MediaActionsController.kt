package dev.brahmkshatriya.echo.app.ui.feed

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.brahmkshatriya.echo.app.extensions.EchoExtensionHandle
import dev.brahmkshatriya.echo.app.extensions.ExtensionComponent
import dev.brahmkshatriya.echo.app.extensions.ExtensionPlaybackBridge
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ItemAction
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

@Immutable
internal data class MediaActionStates(
    val isLiked: Boolean? = null,
    val isSaved: Boolean? = null,
    val isFollowing: Boolean? = null,
    val followerCount: Long? = null,
    val isHidden: Boolean? = null,
    val pendingActions: Set<ItemAction> = emptySet(),
)

internal suspend fun hydrateMediaItemFromHandle(
    handle: EchoExtensionHandle,
    item: MediaItem,
): MediaItem {
    val caps = handle.capabilities
    return when (item) {
        is Track -> if (Capability.TrackLoad in caps) {
            handle.loadTrack(item).let { loaded ->
                if (loaded.playedDurationMs == null && item.playedDurationMs != null) {
                    loaded.copy(playedDurationMs = item.playedDurationMs)
                } else {
                    loaded
                }
            }
        } else {
            item
        }
        is Album -> if (Capability.AlbumLoad in caps) handle.loadAlbum(item) else item
        is Artist -> if (Capability.ArtistLoad in caps) handle.loadArtist(item) else item
        is Playlist -> if (Capability.PlaylistLoad in caps) handle.loadPlaylist(item) else item
        is Radio -> item
    }
}

/**
 * Shared controller for concurrent action-state loading and `pendingActions`-guarded mutations
 * (like, save, follow, hide, radio, share) with account-switch generation fencing.
 * Reused by [ItemMoreSheetController] and `MediaViewModel`.
 */
@Stable
internal class MediaActionsController(
    private val extensionComponent: ExtensionComponent,
    private val extensionId: String,
    private val launchAction: (suspend CoroutineScope.() -> Unit) -> Unit,
) {
    var state by mutableStateOf(MediaActionStates())
        private set

    var generation: Long = 0L
        private set

    fun nextGeneration(): Long = ++generation

    fun clearStates(clearPending: Boolean = false) {
        state = state.copy(
            isLiked = null,
            isSaved = null,
            isFollowing = null,
            followerCount = null,
            isHidden = null,
            pendingActions = if (clearPending) emptySet() else state.pendingActions,
        )
    }

    fun invalidateForAccountSwitch(): Long {
        val gen = ++generation
        clearStates(clearPending = true)
        return gen
    }

    fun seedLikedIfKnown(liked: Boolean) {
        state = state.copy(isLiked = liked)
    }

    suspend fun loadActionStates(
        handle: EchoExtensionHandle,
        supportsLike: Boolean,
        supportsSave: Boolean,
        supportsFollow: Boolean,
        supportsHide: Boolean,
        actionableFor: (ItemAction) -> Actionable?,
        followCountTarget: Actionable? = if (supportsFollow) actionableFor(ItemAction.Follow) else null,
        gen: Long = generation,
        overwriteWithNull: Boolean = false,
        session: PlayerSession? = null,
        syncTrackId: String? = null,
    ) = coroutineScope {
        val likedDeferred = async {
            if (!supportsLike) null
            else actionableFor(ItemAction.Like)?.let { runCatchingNonCancellation { handle.isLiked(it) }.getOrNull() }
        }
        val savedDeferred = async {
            if (!supportsSave) null
            else actionableFor(ItemAction.Save)?.let { runCatchingNonCancellation { handle.isSaved(it) }.getOrNull() }
        }
        val followDeferred = async {
            if (!supportsFollow) null
            else actionableFor(ItemAction.Follow)?.let { runCatchingNonCancellation { handle.isFollowing(it) }.getOrNull() }
        }
        val countDeferred = async {
            if (followCountTarget == null || Capability.Follow !in handle.capabilities) null
            else runCatchingNonCancellation { handle.followCount(followCountTarget) }.getOrNull()
        }
        val hiddenDeferred = async {
            if (!supportsHide) null
            else actionableFor(ItemAction.Hide)?.let { runCatchingNonCancellation { handle.isHidden(it) }.getOrNull() }
        }

        val liked = likedDeferred.await()
        val saved = savedDeferred.await()
        val following = followDeferred.await()
        val count = countDeferred.await()
        val hidden = hiddenDeferred.await()
        if (gen != generation) return@coroutineScope

        applyLoadedStates(liked, saved, following, count, hidden, overwriteWithNull)
        if (session != null && syncTrackId != null && liked != null) {
            session.setFavouriteLocal("$extensionId:$syncTrackId", liked)
        }
    }

    private fun applyLoadedStates(
        liked: Boolean?,
        saved: Boolean?,
        following: Boolean?,
        count: Long?,
        hidden: Boolean?,
        overwriteWithNull: Boolean,
    ) {
        state = if (overwriteWithNull) {
            state.copy(
                isLiked = liked,
                isSaved = saved,
                isFollowing = following,
                followerCount = count,
                isHidden = hidden,
            )
        } else {
            state.copy(
                isLiked = liked ?: state.isLiked,
                isSaved = saved ?: state.isSaved,
                isFollowing = following ?: state.isFollowing,
                followerCount = count ?: state.followerCount,
                isHidden = hidden ?: state.isHidden,
            )
        }
    }

    fun toggleLike(
        target: Actionable,
        displayTitle: String,
        session: PlayerSession,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val activeHandle = extensionComponent.get(extensionId)?.handle ?: return
        if (ItemAction.Like in state.pendingActions) return
        val gen = generation
        val next = !(state.isLiked ?: false)
        state = state.copy(pendingActions = state.pendingActions + ItemAction.Like)
        launchAction {
            try {
                persistLike(activeHandle, target, next, session, gen)
                if (gen == generation) {
                    state = state.copy(isLiked = next)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen == generation) {
                    onError(
                        t,
                        if (next) "Could not like '$displayTitle'" else "Could not unlike '$displayTitle'",
                    ) { toggleLike(target, displayTitle, session, onError) }
                }
            } finally {
                if (gen == generation) {
                    state = state.copy(pendingActions = state.pendingActions - ItemAction.Like)
                }
            }
        }
    }

    private suspend fun persistLike(
        activeHandle: EchoExtensionHandle,
        target: Actionable,
        liked: Boolean,
        session: PlayerSession,
        gen: Long,
    ) = extensionComponent.runDetached {
        activeHandle.setLiked(target, liked)
        if (target is Track) {
            extensionComponent.launchOnUiScope {
                if (gen == generation) {
                    session.setFavouriteLocal("$extensionId:${target.id}", liked)
                }
            }
        }
    }

    fun toggleSave(
        target: Actionable,
        displayTitle: String,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val activeHandle = extensionComponent.get(extensionId)?.handle ?: return
        if (ItemAction.Save in state.pendingActions) return
        val gen = generation
        val next = !(state.isSaved ?: false)
        state = state.copy(pendingActions = state.pendingActions + ItemAction.Save)
        launchAction {
            try {
                extensionComponent.runDetached { activeHandle.setSaved(target, next) }
                if (gen == generation) {
                    state = state.copy(isSaved = next)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen == generation) {
                    onError(
                        t,
                        if (next) "Could not save '$displayTitle'" else "Could not remove '$displayTitle'",
                    ) { toggleSave(target, displayTitle, onError) }
                }
            } finally {
                if (gen == generation) {
                    state = state.copy(pendingActions = state.pendingActions - ItemAction.Save)
                }
            }
        }
    }

    fun toggleFollow(
        target: Actionable,
        displayTitle: String,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val activeHandle = extensionComponent.get(extensionId)?.handle ?: return
        if (ItemAction.Follow in state.pendingActions) return
        val gen = generation
        val next = !(state.isFollowing ?: false)
        state = state.copy(pendingActions = state.pendingActions + ItemAction.Follow)
        launchAction {
            try {
                extensionComponent.runDetached { activeHandle.setFollowing(target, next) }
                if (gen != generation) return@launchAction
                state = state.copy(isFollowing = next)
                val updatedCount = runCatchingNonCancellation { activeHandle.followCount(target) }.getOrNull()
                if (gen == generation && updatedCount != null) {
                    state = state.copy(followerCount = updatedCount)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen == generation) {
                    onError(
                        t,
                        if (next) "Could not follow '$displayTitle'" else "Could not unfollow '$displayTitle'",
                    ) { toggleFollow(target, displayTitle, onError) }
                }
            } finally {
                if (gen == generation) {
                    state = state.copy(pendingActions = state.pendingActions - ItemAction.Follow)
                }
            }
        }
    }

    fun toggleHide(
        target: Actionable,
        displayTitle: String,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val activeHandle = extensionComponent.get(extensionId)?.handle ?: return
        if (ItemAction.Hide in state.pendingActions) return
        val gen = generation
        val next = !(state.isHidden ?: false)
        state = state.copy(pendingActions = state.pendingActions + ItemAction.Hide)
        launchAction {
            try {
                extensionComponent.runDetached { activeHandle.setHidden(target, next) }
                if (gen == generation) {
                    state = state.copy(isHidden = next)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen == generation) {
                    onError(
                        t,
                        if (next) "Could not hide '$displayTitle'" else "Could not unhide '$displayTitle'",
                    ) { toggleHide(target, displayTitle, onError) }
                }
            } finally {
                if (gen == generation) {
                    state = state.copy(pendingActions = state.pendingActions - ItemAction.Hide)
                }
            }
        }
    }

    fun startRadio(
        playbackBridge: ExtensionPlaybackBridge,
        target: Actionable,
        errorMessage: String,
        context: Actionable? = null,
        onSuccess: () -> Unit = {},
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        if (ItemAction.Radio in state.pendingActions) return
        val gen = generation
        state = state.copy(pendingActions = state.pendingActions + ItemAction.Radio)
        val retry = {
            startRadio(
                playbackBridge = playbackBridge,
                target = target,
                errorMessage = errorMessage,
                context = context,
                onSuccess = {},
                onError = onError,
            )
        }
        launchAction {
            try {
                playbackBridge.startRadio(extensionId, target, context = context)
                    .onSuccess { onSuccess() }
                    .onFailure { err -> onError(err, errorMessage, retry) }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (gen == generation) {
                    state = state.copy(pendingActions = state.pendingActions - ItemAction.Radio)
                }
            }
        }
    }

    fun fetchShareUrl(
        target: Actionable,
        displayTitle: String,
        onBeforeUrl: () -> Unit = {},
        onUrl: (String) -> Unit,
        onMessage: (String) -> Unit,
        onError: (Throwable, String, (() -> Unit)?) -> Unit,
    ) {
        val activeHandle = extensionComponent.get(extensionId)?.handle ?: return
        if (ItemAction.Share in state.pendingActions) return
        val gen = generation
        state = state.copy(pendingActions = state.pendingActions + ItemAction.Share)
        launchAction {
            try {
                val url = activeHandle.shareUrl(target)
                if (url.isNotBlank()) {
                    onBeforeUrl()
                    onUrl(url)
                } else {
                    onMessage("No share link available")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onError(t, "Could not share '$displayTitle'") {
                    fetchShareUrl(
                        target = target,
                        displayTitle = displayTitle,
                        onBeforeUrl = {},
                        onUrl = onUrl,
                        onMessage = onMessage,
                        onError = onError,
                    )
                }
            } finally {
                if (gen == generation) {
                    state = state.copy(pendingActions = state.pendingActions - ItemAction.Share)
                }
            }
        }
    }
}
