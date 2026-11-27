package com.locudroids.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentSetTest {
    @Test
    fun repeatedKeyIsBlockedUntilWindowPasses() {
        var now = 0L
        val set = RecentSet(1_000L) { now }
        assertTrue(set.firstTime("a"))
        now = 500
        assertFalse(set.firstTime("a"))
        assertTrue(set.firstTime("b"))
        now = 1_600
        assertTrue(set.firstTime("a"))
    }
}
