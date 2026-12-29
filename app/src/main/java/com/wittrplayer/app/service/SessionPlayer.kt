package com.wittrplayer.app.service

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The player as the MediaSession sees it: headset, Bluetooth, the notification and the app's own controls.
 *
 * [player] only ever holds one episode, because the queue lives in the database (rule 1). On its own it would
 * therefore not offer "next" at all, and Media3 drops a button press for a command the player does not offer
 * before any session callback sees it. "Previous" would only go back to the start of the episode.
 * This wrapper always offers both and sends them to the queue.
 *
 * "Play" goes to [onPlay], which may have to ask before it uses mobile data, and "pause" to [onPause].
 * A new speed goes to [onSpeed], which also stores it.
 * Rewind and fast-forward of a headset, a car or a watch skip by [skipBackMs] and [skipForwardMs], the amounts set in the app,
 * not by the 5 and 15 seconds of the player.
 * What a car asks to play goes to [onLoad]. A place in the episode goes to [onSeek].
 * Everything else goes to [player].
 *
 * Between two episodes [player] has ended, or is empty, and on its own it would show "Play": a tap on the button then asked for more
 * instead of for a pause. So while [isMovingOn], this says that it is loading, which is what it is, and every button is a pause button.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(
    private val player: Player,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onPlay: () -> ListenableFuture<*>,
    private val onPause: () -> Unit,
    private val onSpeed: (Float) -> Unit,
    private val skipBackMs: () -> Long = { C.DEFAULT_SEEK_BACK_INCREMENT_MS },
    private val skipForwardMs: () -> Long = { C.DEFAULT_SEEK_FORWARD_INCREMENT_MS },
    private val onLoad: (List<MediaItem>) -> Boolean = { false },
    private val onSeek: (Long) -> Unit = { player.seekTo(it) },
    private val isMovingOn: () -> Boolean = { false }
) : ForwardingSimpleBasePlayer(player) {

    /** [onLoad] has just taken what a car asked for, and plays it. The "play" that Media3 sends after it has nothing left to do. */
    private var isLoadingForCar = false

    /** The last episode, for a Cast device that is empty between two episodes. A player without an episode cannot be loading one. */
    private var lastItem: MediaItem? = null

    /** Call when the answer of [isMovingOn] changes. */
    fun movingOnChanged() = invalidateState()

    private fun State.movingOn(): State {
        player.currentMediaItem?.let { lastItem = it }
        val item = lastItem
        val hasStopped = playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE
        if (!hasStopped || item == null || !isMovingOn()) return this
        val state = buildUpon()
        if (player.currentTimeline.isEmpty) state.setPlaylist(listOf(MediaItemData.Builder(item.mediaId).setMediaItem(item).build())).setCurrentMediaItemIndex(0)
        return state.setPlayerError(null).setPlaybackState(Player.STATE_BUFFERING)
            .setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
    }

    /**
     * Only a car can ask for this, see CarAccess. What it names is no address that a player could open: [onLoad] finds the episode
     * and starts it the way a tap in the app does. Nothing ever goes to [player] from here.
     */
    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        isLoadingForCar = onLoad(mediaItems)
        return Futures.immediateVoidFuture()
    }

    override fun getState(): State {
        val state = super.getState().movingOn()
        val commands = state.availableCommands.buildUpon().addAll(
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        )
        // An episode that is in the player and not opened yet (the app was started again, or its file is gone) can be seeked in
        // all the same: the player keeps the place for when it plays. On its own it offers no seeking before it has opened it
        if (player.playbackState == Player.STATE_IDLE && player.currentMediaItem != null) {
            commands.addAll(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD)
        }
        return state.buildUpon()
            .setSeekBackIncrementMs(skipBackMs())
            .setSeekForwardIncrementMs(skipForwardMs())
            .setAvailableCommands(commands.build())
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val wasLoadingForCar = isLoadingForCar
        isLoadingForCar = false
        if (playWhenReady && wasLoadingForCar) return Futures.immediateVoidFuture()
        if (playWhenReady) return onPlay()
        onPause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        onSpeed(playbackParameters.speed)
        return Futures.immediateVoidFuture()
    }

    /** Media3 prepares a stopped player before it plays. [onPlay] does that itself, once it may use the network. */
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, @Player.Command seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> onNext()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> onPrevious()
            // By the amounts of the app. Passed on as they are, the player would use its own 5 and 15 seconds.
            Player.COMMAND_SEEK_BACK -> onSeek((player.currentPosition - skipBackMs()).coerceAtLeast(0))
            Player.COMMAND_SEEK_FORWARD -> {
                val end = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
                onSeek((player.currentPosition + skipForwardMs()).coerceAtMost(end))
            }
            // Without an item there is nothing to seek in
            else -> if (mediaItemIndex != C.INDEX_UNSET) {
                // To a place in the episode: [onSeek] knows what to do when its file is gone
                if (positionMs != C.TIME_UNSET && mediaItemIndex == player.currentMediaItemIndex) onSeek(positionMs)
                else return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
            }
        }
        return Futures.immediateVoidFuture()
    }
}
