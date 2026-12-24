package tech.opena.sanscroll.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ZoomSwipeTest {
    @Test
    fun slidingZoomsFromWhereItWas() {
        val swipe = ZoomSwipe(double = 100f, slop = 10f)
        assertNull(swipe.move(500f, 2f))
        assertNull(swipe.move(495f, 2f), "a resting finger changes nothing")
        assertEquals(2f, swipe.move(480f, 2f)!!, "no jump when it starts")
        assertEquals(4f, swipe.move(380f, 2f)!!, 0.001f)
        assertEquals(1f, swipe.move(580f, 4f)!!, 0.001f)
    }
}
