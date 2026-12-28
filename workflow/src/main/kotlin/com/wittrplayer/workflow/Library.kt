package com.wittrplayer.workflow

import com.google.gson.JsonObject

/**
 * What the user would miss if it were gone, taken from the state of the app at one moment: podcasts with their own settings, episodes
 * with their places, categories, playlists and settings. Two of them can be compared. IDs are left out where a name can stand for them.
 *
 * @param withFiles also which episodes are on the phone, for an update of the app. A backup has no audio in it
 */
class Library(state: AppState, private val withFiles: Boolean = false) {
    private val what = LinkedHashMap<String, String>()
    private val myEpisodes: List<String>
    private val titles: Set<String>
    val podcasts: Int
    val episodes: Int

    init {
        fun JsonObject.of(name: String) = get(name)?.takeIf { !it.isJsonNull }?.asString ?: "-"
        // The app takes the new address of a podcast that moved at its next update, and it is the same podcast
        fun address(url: String) = url.replace("/new/", "/").takeLast(24)
        val categories = state.table("categories").associate { it.of("id") to it.of("name") }
        val feeds = state.table("feeds").associateBy { it.of("id") }
        for (feed in feeds.values) what["podcast \"${feed.of("title")}\" (${address(feed.of("url"))})"] =
            "in ${categories[feed.of("primaryCategoryId")] ?: "no category"} and ${categories[feed.of("secondaryCategoryId")] ?: "no other"}, " +
                OWN.joinToString { "$it ${feed.of(it)}" }
        fun name(id: Long) = state.byId[id]?.let { "\"${it.title}\"" } ?: "?"
        for (row in state.table("episodes")) what["episode ${feeds[row.of("feedId")]?.let { address(it.of("url")) }} \"${row.of("title")}\""] =
            KEPT.joinToString { "$it ${row.of(it)}" } + if (withFiles) ", ${row.of("downloadState").let { if (it == "DOWNLOADED") it else "not on the phone" }}" else ""
        for (category in state.table("categories")) what["category \"${category.of("name")}\""] = "place ${category.of("sortOrder")}"
        for (list in state.table("smart_playlists")) what["playlist \"${list.of("name")}\""] =
            listOf("ruleMode", "rulesJson", "maxItems", "episodeSortOrder", "autoPlay", "playbackSpeedOverride", "continueOnComplete").joinToString { "$it ${list.of(it)}" }
        myEpisodes = state.myEpisodes.map(::name)
        titles = state.episodes.map { "\"${it.title}\"" }.toSet()
        what["Up next"] = state.waiting.joinToString(transform = ::name)
        for ((key, value) in state.settings.entrySet()) if (NOT_KEPT.none { key.startsWith(it) }) what["setting $key"] = value.toString().trim('"')
        podcasts = feeds.size
        episodes = state.episodes.size
    }

    /**
     * What is different in [now], in words. An episode that came out in between is no difference: the app looks for new ones at once.
     *
     * @param onlyLost leave out what is new: an update of the app may bring a setting or an episode
     */
    fun differences(now: Library, onlyLost: Boolean = false): List<String> {
        val changed = what.mapNotNull { (key, was) ->
            val value = now.what[key]
            if (value == null) "$key is gone (it was: ${was.take(120)})" else if (value != was) "$key was ${difference(was, value)}" else null
        }
        // New episodes go into My Episodes by themselves. Without those the list is the same, in the same order
        val mine = now.myEpisodes.filter { it in titles }
        val list = if (mine == myEpisodes) emptyList() else listOf("My Episodes was $myEpisodes and is now $mine")
        return changed + list + if (onlyLost) emptyList() else (now.what.keys - what.keys).filter { !it.startsWith("episode ") }.map { "$it is new" }
    }

    private fun difference(was: String, now: String): String {
        val (a, b) = was.split(", ") to now.split(", ")
        return if (a.size == b.size && a.size > 1) a.indices.filter { a[it] != b[it] }.joinToString { "${a[it]} and is now ${b[it]}" } else "${was.take(200)} and is now ${now.take(200)}"
    }

    companion object {
        /** A podcast's own settings. */
        private val OWN = listOf(
            "autoUpdate", "downloadStrategy", "downloadCount", "maxEpisodesToKeep", "maxTrackAgeDays", "downloadOnlyOnWifi", "autoAddToMyEpisodes",
            "autoDeletePlayed", "newerEpisodeNext", "playbackSpeed", "skipIntroSeconds", "skipOutroSeconds", "playbackVolumeBoost", "episodeSortOrder"
        )
        private val KEPT = listOf("playState", "playPosition", "isStarred", "isProtected", "isInMyEpisodes", "playCount")
        /** Settings that are about this phone and this installation, which a backup leaves out on purpose (SettingsBackup.THIS_DEVICE_ONLY). */
        private val NOT_KEPT = listOf(
            "auto_backup_folder", "auto_backup_last", "auto_backup_error", "auto_backup_daily", "auto_backup_weekly", "auto_backup_monthly", "backup_access_",
            "download_access_", "update_backup_problem", "import_notice", "onboarding_", "starter_feed_done", "closed_categories"
        )
    }
}
