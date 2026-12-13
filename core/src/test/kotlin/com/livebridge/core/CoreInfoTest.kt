package com.livebridge.core

import kotlin.test.Test
import kotlin.test.assertEquals

class CoreInfoTest {
    @Test
    fun versionIsSet() {
        assertEquals("0.1", CoreInfo.VERSION)
    }
}
