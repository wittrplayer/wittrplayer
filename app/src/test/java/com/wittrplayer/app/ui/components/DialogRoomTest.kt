package com.wittrplayer.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogRoomTest {

    @Test
    fun `the text gets what the window leaves it between the title and the buttons`() {
        assertEquals(700, DialogRoom.forText(window = 1000, padding = 48, around = 252))
    }

    @Test
    fun `where the title and the buttons leave too little, the text keeps its least and the dialog becomes taller than its window`() {
        assertEquals(108, DialogRoom.leastForText(window = 320, padding = 48))
        val room = DialogRoom.forText(window = 320, padding = 48, around = 260)
        assertEquals(108, room)
        assertTrue("the dialog scrolls as a whole", 48 + 260 + room > 320)
    }
}
