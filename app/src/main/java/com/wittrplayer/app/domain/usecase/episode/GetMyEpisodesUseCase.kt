package com.wittrplayer.app.domain.usecase.episode

import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.repository.MyEpisodes
import com.wittrplayer.app.data.repository.EpisodeRepository
import javax.inject.Inject

/**
 * Returns a live Flow of My Episodes in the order of "Sort by".
 *
 * Source of truth: EpisodeEntity.isInMyEpisodes == true. This is NOT rule-driven — it reflects
 * the user's own list (§7.5 rule #1).
 *
 * Do NOT call [PlaylistRepository.evaluateSmartPlaylist] for My Episodes.
 */
class GetMyEpisodesUseCase @Inject constructor(
    private val episodeRepository: EpisodeRepository
) {
    operator fun invoke(): Flow<MyEpisodes> = episodeRepository.getMyEpisodes()
}
