package top.iwesley.lyn.music.mobile.ui

import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import top.iwesley.lyn.music.formatRecentPlayedAt

class RecentPlayedAtTest {
    @Test
    fun followsDeviceTimeZoneAcrossMidnight() {
        val timestamp = Instant.parse("2026-12-17T17:05:59Z").toEpochMilliseconds()
        withDeviceTimeZone("UTC") {
            assertEquals("2026-12-17 17:05", formatRecentPlayedAt(timestamp))
        }
        withDeviceTimeZone("Asia/Shanghai") {
            assertEquals("2026-12-18 01:05", formatRecentPlayedAt(timestamp))
        }
    }

    @Test
    fun usesDaylightSavingOffsetAtPlaybackTime() {
        withDeviceTimeZone("America/New_York") {
            val before = Instant.parse("2025-03-09T06:59:00Z").toEpochMilliseconds()
            val after = Instant.parse("2025-03-09T07:00:00Z").toEpochMilliseconds()
            assertEquals("2025-03-09 01:59", formatRecentPlayedAt(before))
            assertEquals("2025-03-09 03:00", formatRecentPlayedAt(after))
        }
    }

    private fun withDeviceTimeZone(id: String, check: () -> Unit) {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(id))
            check()
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
