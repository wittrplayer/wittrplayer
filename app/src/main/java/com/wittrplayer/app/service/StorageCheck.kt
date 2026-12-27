package com.wittrplayer.app.service

import android.content.Context

/**
 * Whether the phone has room left for the app to work. With its storage full to the last byte the database cannot be opened for
 * writing, and nor can the settings: the app then crashed while it started, and said nothing. Now it starts, does none of its work and
 * says what is wrong ([MESSAGE]). Nothing is written, so nothing that was saved can be damaged.
 */
object StorageCheck {

    /** Less than this is free: the database and the settings need room for what they write before they replace the old. */
    const val LEAST_FREE_BYTES = 2L * 1024 * 1024

    const val MESSAGE = "Your phone's storage is full. Free some space, then open WittrPlayer again."

    fun isFull(freeBytes: Long): Boolean = freeBytes in 0 until LEAST_FREE_BYTES

    /** The storage that holds the database. A phone that cannot tell how much is free counts as not full. */
    fun isFull(context: Context): Boolean = isFull(runCatching { context.dataDir.usableSpace }.getOrDefault(Long.MAX_VALUE))
}
