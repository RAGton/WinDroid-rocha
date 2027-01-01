package run.w10m.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationBadgeProtocolTest {
    @Test
    fun usesUnusedPrefixNotCollidingWithBattery() {
        assertEquals('U', Link.BADGE_PREFIX)
        assertNotEquals('B', Link.BADGE_PREFIX)
    }

    @Test
    fun formatsAndClampsValidBadgeLines() {
        assertEquals("U A1b2c3d4e5f6 5", Link.formatBadgeLine("A1b2c3d4e5f6", 5))
        assertEquals("U A1b2c3d4e5f6 0", Link.formatBadgeLine("A1b2c3d4e5f6", -3))
        assertEquals("U A1b2c3d4e5f6 999", Link.formatBadgeLine("A1b2c3d4e5f6", 5000))
    }

    @Test
    fun rejectsInvalidAppIds() {
        assertNull(Link.formatBadgeLine("", 1))
        assertNull(Link.formatBadgeLine("bad id", 1))
        assertNull(Link.formatBadgeLine("bad\nid", 1))
        assertNull(Link.formatBadgeLine("pkg/name", 1))
        assertNull(Link.formatBadgeLine("A".repeat(33), 1))
    }
}
