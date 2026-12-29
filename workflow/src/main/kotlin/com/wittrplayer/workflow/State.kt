package com.wittrplayer.workflow

import com.google.gson.JsonElement
import com.google.gson.JsonObject

private fun JsonObject.long(name: String): Long = get(name)?.asLong ?: 0L
private fun JsonObject.text(name: String): String? = get(name)?.takeIf { !it.isJsonNull }?.asString

/** An episode as the database of the app has it. */
class Ep(private val o: JsonObject) {
    val id get() = o.long("id")
    val feedId get() = o.long("feedId")
    val guid get() = o.text("guid").orEmpty()
    val title get() = o.text("title").orEmpty()
    val url get() = o.text("url").orEmpty()
    val pubDate get() = o.long("pubDate")
    val duration get() = o.long("duration")
    val playState get() = o.text("playState").orEmpty()
    val position get() = o.long("playPosition")
    val isProtected get() = o.long("isProtected") == 1L
    val isArchived get() = o.long("isArchived") == 1L
    val download get() = o.text("downloadState").orEmpty()
    val isDownloaded get() = download == "DOWNLOADED"
    val file get() = o.text("localFilePath")
    val isManual get() = o.long("isManualDownload") == 1L
    val replayPending get() = o.long("replayPending") == 1L
    val mobileAllowed get() = o.long("downloadMobileAllowed") == 1L
    val isInMyEpisodes get() = o.long("isInMyEpisodes") == 1L
    val error get() = o.text("downloadError")
    val playbackError get() = o.text("playbackError")
    fun own(column: String): JsonElement? = o.get(column)?.takeIf { !it.isJsonNull }
    val isStarred get() = o.long("isStarred") == 1L
    /** Its place in a folder, such as "CD1/02.wav". */
    val filePath get() = o.text("filePath")
    override fun toString() = "\"${title.take(40)}\" (episode $id)"
}

/** A podcast as the database of the app has it. Its own settings are null where it follows the general ones. */
class Fd(private val o: JsonObject) {
    val id get() = o.long("id")
    val title get() = o.text("title").orEmpty()
    val url get() = o.text("url").orEmpty()
    val problem get() = o.text("problem")
    val lastUpdated get() = o.long("lastUpdated")
    val hasFailed get() = o.long("lastUpdateFailed") == 1L
    val autoUpdate get() = o.get("autoUpdate")?.asLong != 0L
    /** A folder on the phone, or a book in it. Its episodes are the user's own files. */
    val isFolder get() = o.long("isVirtualFeed") == 1L
    val folder get() = o.get("inFolder")?.takeIf { !it.isJsonNull }?.asLong
    val lastPlayed get() = o.long("lastPlayedEpisodeId")
    val category get() = o.long("primaryCategoryId")
    fun own(column: String): JsonElement? = o.get(column)?.takeIf { !it.isJsonNull }
}

/** What the hook answered: the database, the settings, the files and the screen at one moment. */
class AppState(val json: JsonObject) {
    private val tables = json.getAsJsonObject("tables")
    private fun rows(name: String): List<JsonObject> = tables.getAsJsonArray(name)?.map { it.asJsonObject }.orEmpty()

    /** Every row of a table of the app, for what has no property here. */
    fun table(name: String): List<JsonObject> = rows(name)

    val episodes: List<Ep> = rows("episodes").map(::Ep)
    val byId: Map<Long, Ep> = episodes.associateBy { it.id }
    val feeds: List<Fd> = rows("feeds").map(::Fd)
    val settings: JsonObject = json.getAsJsonObject("settings")
    /** Each file of the app with its size, as "ext/podcasts/3/name.wav". */
    val files: Map<String, Long> = json.getAsJsonArray("files").associate { it.asJsonObject.let { f -> f.get("path").asString to f.get("size").asLong } }
    val free: Long = json.get("free").asLong
    val now: Long = json.get("now").asLong
    val screen = Screen(json.getAsJsonObject("ui"))

    /** My Episodes as it is stored, which is the user's own order, and the rows of its list (which must be the same episodes). [shown] is what the screen has. */
    val myEpisodes: List<Long>
    /** The episode in the player, and those that wait behind it. */
    val current: Long?
    val waiting: List<Long>

    init {
        val mine = rows("smart_playlists").firstOrNull { it.long("isDefault") == 1L }?.long("id")
        myEpisodes = rows("manual_playlist_episodes").filter { it.long("playlistId") == mine }.sortedBy { it.long("position") }.map { it.long("episodeId") }
        val snapshot = rows("queue_snapshots").firstOrNull { it.long("isActive") == 1L }
        val items = rows("queue_snapshot_items").filter { it.long("snapshotId") == snapshot?.long("id") }.sortedBy { it.long("position") }
        val at = snapshot?.long("currentItemIndex") ?: -1
        current = items.firstOrNull { it.long("position") == at }?.long("episodeId")
        waiting = items.filter { it.long("position") > at }.map { it.long("episodeId") }
    }

    private val feedsById = feeds.associateBy { it.id }
    fun feed(episode: Ep): Fd? = feedsById[episode.feedId]

    fun setting(key: String): String? = settings.get(key)?.asString

    /** "Sort by" in My Episodes. */
    val sort: String get() = setting("my_episodes_sort") ?: "NEWEST_FIRST"

    /** My Episodes in the order that its screen should have, worked out here and not asked of the app. */
    val shown: List<Long> get() = MyEpisodes.sorted(sort, myEpisodes.mapNotNull(byId::get)) { feed(it)?.title.orEmpty() }.map { it.id }

    /** The size of the file of [episode], or null when there is none. */
    fun fileSize(episode: Ep): Long? {
        val path = episode.file?.replace('\\', '/') ?: return null
        val at = path.indexOf("/podcasts/")
        return if (at < 0) null else files.entries.firstOrNull { it.key.endsWith(path.substring(at)) }?.value
    }
}
