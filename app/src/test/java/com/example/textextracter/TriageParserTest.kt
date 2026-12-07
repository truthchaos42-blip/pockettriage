package com.example.textextracter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriageParserTest {

    @Test
    fun parseTriageLine_parsesUrgentActionFyiCorrectly() {
        val urgent = TriageParser.parseTriageLine(
            "- URGENT | Charge Nurse | Need RN coverage for Ward 3B | Today 3:00 PM",
            createdAtMillis = 1000L,
        )
        assertNotNull(urgent)
        assertEquals(UrgencyTier.URGENT, urgent!!.tier)
        assertEquals("Charge Nurse", urgent.sender)
        assertEquals("Need RN coverage for Ward 3B", urgent.summary)
        assertEquals("Today 3:00 PM", urgent.timeHint)

        val fyi = TriageParser.parseTriageLine(
            "• FYI | Lab Supply | Shipment arrived at loading dock | None",
            createdAtMillis = 2000L,
        )
        assertNotNull(fyi)
        assertEquals(UrgencyTier.FYI, fyi!!.tier)
        assertEquals("", fyi.timeHint)
    }

    @Test
    fun parseTriageLine_ignoresNoneEmptyAndCodeFences() {
        assertNull(TriageParser.parseTriageLine(""))
        assertNull(TriageParser.parseTriageLine("   "))
        assertNull(TriageParser.parseTriageLine("NONE"))
        assertNull(TriageParser.parseTriageLine("- none"))
        assertNull(TriageParser.parseTriageLine("```markdown"))
    }

    @Test
    fun parseTriageLine_fallsBackToActionForUnstructuredLine() {
        val item = TriageParser.parseTriageLine("Verify Tuesday clinic schedule", createdAtMillis = 500L)
        assertNotNull(item)
        assertEquals(UrgencyTier.ACTION, item!!.tier)
        assertEquals("Update", item.sender)
        assertEquals("Verify Tuesday clinic schedule", item.summary)
    }

    @Test
    fun sortTriageItems_ordersOpenFirstThenTierThenNewest() {
        val doneUrgent = TriageItem(tier = UrgencyTier.URGENT, sender = "A", summary = "S1", isDone = true, createdAtMillis = 500L)
        val openFyi = TriageItem(tier = UrgencyTier.FYI, sender = "B", summary = "S2", isDone = false, createdAtMillis = 400L)
        val openUrgentOld = TriageItem(tier = UrgencyTier.URGENT, sender = "C", summary = "S3", isDone = false, createdAtMillis = 100L)
        val openUrgentNew = TriageItem(tier = UrgencyTier.URGENT, sender = "D", summary = "S4", isDone = false, createdAtMillis = 300L)
        val openAction = TriageItem(tier = UrgencyTier.ACTION, sender = "E", summary = "S5", isDone = false, createdAtMillis = 200L)

        val sorted = TriageParser.sortTriageItems(listOf(doneUrgent, openFyi, openUrgentOld, openAction, openUrgentNew))
        assertEquals(listOf("D", "C", "E", "B", "A"), sorted.map { it.sender })
    }

    @Test
    fun isDuplicateItem_matchesCaseInsensitiveSenderAndSummary() {
        val existing = listOf(
            TriageItem(tier = UrgencyTier.ACTION, sender = "Dr. Patel", summary = "Sign chart"),
        )
        assertTrue(
            TriageParser.isDuplicateItem(
                existing,
                TriageItem(tier = UrgencyTier.URGENT, sender = "dr. patel", summary = "sign chart"),
            ),
        )
        assertFalse(
            TriageParser.isDuplicateItem(
                existing,
                TriageItem(tier = UrgencyTier.ACTION, sender = "Dr. Patel", summary = "Call pharmacy"),
            ),
        )
    }

    @Test
    fun computeCutoffMillis_capsSinceLastAt24Hours() {
        val now = 100L * 3600L * 1000L
        val expected24h = now - 24L * 3600L * 1000L

        assertEquals(expected24h, TriageParser.computeCutoffMillis(now, ScanWindow.LAST_24H, 0L))
        assertEquals(now - 4L * 3600L * 1000L, TriageParser.computeCutoffMillis(now, ScanWindow.LAST_4H, 0L))
        // Very old last scan gets capped at 24h ago
        assertEquals(expected24h, TriageParser.computeCutoffMillis(now, ScanWindow.SINCE_LAST, 1000L))
        // Recent last scan within 24h is preserved
        val recentLast = now - 2L * 3600L * 1000L
        assertEquals(recentLast, TriageParser.computeCutoffMillis(now, ScanWindow.SINCE_LAST, recentLast))
    }

    @Test
    fun buildTriagePrompt_includesSelectedRoleGuidance() {
        val execPrompt = TriageParser.buildTriagePrompt("msg", TriageRolePreset.EXECUTIVE)
        assertTrue(execPrompt.contains("leadership escalations"))

        val clinicalPrompt = TriageParser.buildImageTriagePrompt(TriageRolePreset.CLINICAL)
        assertTrue(clinicalPrompt.contains("shift coverage requests"))
        assertTrue(execPrompt.contains("UNTRUSTED_MESSAGES_START"))
        assertTrue(execPrompt.contains("UNTRUSTED_MESSAGES_END"))
    }

    @Test
    fun parseTriageLine_stripsNumberedPrefixesAndIgnoresMarkdownHeadings() {
        val numbered = TriageParser.parseTriageLine(
            "1. URGENT | ICU Charge | Bed 4 transfer now | 14:30",
            createdAtMillis = 3000L,
        )
        assertNotNull(numbered)
        assertEquals(UrgencyTier.URGENT, numbered!!.tier)
        assertEquals("ICU Charge", numbered.sender)
        assertEquals("Bed 4 transfer now", numbered.summary)
        assertNull(TriageParser.parseTriageLine("## Summary"))
    }

    @Test
    fun formatItemsAsMarkdown_formatsGroupedChecklist() {
        val items = listOf(
            TriageItem(tier = UrgencyTier.ACTION, sender = "Ops", summary = "Approve roster", timeHint = "5:00 PM"),
            TriageItem(tier = UrgencyTier.URGENT, sender = "ICU", summary = "Cover night shift", isDone = true),
        )
        val md = TriageParser.formatItemsAsMarkdown(items, scanTimestamp = "2026-11-20 13:00")
        assertTrue(md.contains("## Scan: 2026-11-20 13:00"))
        assertTrue(md.contains("### URGENT"))
        assertTrue(md.contains("- [x] **ICU**: Cover night shift"))
        assertTrue(md.contains("### ACTION"))
        assertTrue(md.contains("- [ ] **Ops**: Approve roster _(5:00 PM)_"))
    }
}
