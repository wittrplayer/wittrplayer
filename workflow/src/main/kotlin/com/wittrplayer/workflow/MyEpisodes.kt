package com.wittrplayer.workflow

/** What the specification says about the order of My Episodes, once more: the rig does not take the app's word for it. */
object MyEpisodes {

    /** @param stored in the user's own order */
    fun sorted(sort: String, stored: List<Ep>, podcast: (Ep) -> String): List<Ep> {
        val newestFirst = compareByDescending<Ep> { it.pubDate }.thenBy { it.id }
        return when (sort) {
            "NEWEST_FIRST" -> stored.sortedWith(newestFirst)
            "OLDEST_FIRST" -> stored.sortedWith(newestFirst.reversed())
            "BY_PODCAST"   -> stored.sortedWith(compareBy<Ep> { podcast(it).trim().lowercase() }.thenBy { it.feedId }.then(newestFirst))
            else           -> stored
        }
    }

    /** The first two of [seen], from top to bottom, that are the wrong way round in [expected]. Null when all is well. */
    fun outOfPlace(seen: List<Long>, expected: List<Long>): Pair<Long, Long>? {
        val place = expected.withIndex().associate { it.value to it.index }
        return seen.filter { it in place }.zipWithNext().firstOrNull { (above, below) -> place.getValue(above) > place.getValue(below) }
    }

    /**
     * In "My order" what [came] stands above everything that [stayed], or below it, as "Where they go in My Episodes" says. Returns one
     * that does not.
     */
    fun wrongEnd(now: List<Long>, stayed: Set<Long>, came: Set<Long>, onTop: Boolean): Long? {
        val places = now.withIndex().filter { it.value in stayed }.map { it.index }
        if (places.isEmpty()) return null
        return now.withIndex().firstOrNull { it.value in came && if (onTop) it.index > places.min() else it.index < places.max() }?.value
    }
}
