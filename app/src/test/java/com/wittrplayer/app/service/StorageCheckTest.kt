package com.wittrplayer.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCheckTest {

    @Test
    fun `a phone with nothing or next to nothing free is full`() {
        assertTrue(StorageCheck.isFull(0))
        assertTrue(StorageCheck.isFull(4096))
        assertTrue(StorageCheck.isFull(StorageCheck.LEAST_FREE_BYTES - 1))
    }

    @Test
    fun `a phone with room for the database to write is not, and nor is one that cannot tell`() {
        assertFalse(StorageCheck.isFull(StorageCheck.LEAST_FREE_BYTES))
        assertFalse("the 30 MB at which downloads stop", StorageCheck.isFull(30L * 1024 * 1024))
        assertFalse(StorageCheck.isFull(Long.MAX_VALUE))
        assertFalse(StorageCheck.isFull(-1))
    }

    @Test
    fun `the message says what is wrong and what to do`() {
        assertTrue(StorageCheck.MESSAGE.startsWith("Your phone's storage is full."))
        assertTrue("open WittrPlayer again" in StorageCheck.MESSAGE)
    }
}
