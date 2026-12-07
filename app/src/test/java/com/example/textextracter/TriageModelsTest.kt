package com.example.textextracter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageModelsTest {

    @Test
    fun defaultPackages_includeGmailAndOutlook() {
        assertTrue("com.google.android.gm" in MonitoredAppsCatalog.defaultPackages)
        assertTrue("com.microsoft.office.outlook" in MonitoredAppsCatalog.defaultPackages)
        assertTrue("com.google.android.apps.messaging" in MonitoredAppsCatalog.defaultPackages)
    }

    @Test
    fun sourceTagFor_mapsKnownAndUnknownPackages() {
        assertEquals("Gmail", MonitoredAppsCatalog.sourceTagFor("com.google.android.gm"))
        assertEquals("Outlook", MonitoredAppsCatalog.sourceTagFor("com.microsoft.office.outlook"))
        assertEquals("Notif", MonitoredAppsCatalog.sourceTagFor("com.unknown.app"))
    }

    @Test
    fun retentionWindow_durationsMatchHours() {
        assertEquals(12L * 3600L * 1000L, RetentionWindow.HOURS_12.millis)
        assertEquals(24L * 3600L * 1000L, RetentionWindow.HOURS_24.millis)
        assertEquals(48L * 3600L * 1000L, RetentionWindow.HOURS_48.millis)
    }
}
