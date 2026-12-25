package com.screentrace.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineGapTest {

    @Test
    fun `长熄屏始终显示 短熄屏只在电量变化时显示`() {
        assertTrue(TimelineGap.shouldShow(60_000L, null))
        assertTrue(TimelineGap.shouldShow(20_000L, -3))
        assertTrue(TimelineGap.shouldShow(20_000L, 10))
        assertFalse(TimelineGap.shouldShow(59_999L, null))
        assertFalse(TimelineGap.shouldShow(59_999L, 0))
        assertFalse(TimelineGap.shouldShow(0L, 10))
    }
}
