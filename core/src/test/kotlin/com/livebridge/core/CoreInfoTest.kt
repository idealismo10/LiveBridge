package com.livebridge.core

import kotlin.test.Test
import kotlin.test.assertEquals

class CoreInfoTest {
    @Test
    fun versionIsSet() {
        assertEquals("0.1", CoreInfo.VERSION)
    }

    @Test
    fun versionCompareHandlesDottedVersions() {
        assertEquals(1, VersionCompare.compare("v2.0.1", "2.0"))
        assertEquals(1, VersionCompare.compare("2.0.2", "2.0.1"))
        assertEquals(1, VersionCompare.compare("2.0.10", "2.0.2"))
        assertEquals(1, VersionCompare.compare("2.1", "2.0.9"))
        assertEquals(0, VersionCompare.compare("v2.0", "2.0.0"))
        assertEquals(-1, VersionCompare.compare("2.0", "2.0.1"))
    }
}
