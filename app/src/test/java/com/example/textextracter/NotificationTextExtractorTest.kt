package com.example.textextracter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTextExtractorTest {

    @Test
    fun extractStandardOrEmailMessages_parsesBundledInboxStyleLines() {
        val result = NotificationTextExtractor.extractStandardOrEmailMessages(
            sourceTag = "Gmail",
            title = "2 new messages",
            subText = "director@clinic.org",
            text = "2 new messages",
            bigText = "",
            textLines = listOf(
                "Alice Chen  Shift Swap Friday - Can you approve?",
                "Payroll  Timesheets due at 5 PM today",
                "Syncing messages...",
            ),
            timestampMillis = 12345L,
        )

        assertEquals(2, result.size)
        assertEquals("Gmail (director@clinic.org)", result[0].sender)
        assertEquals("Gmail", result[0].source)
        assertEquals("Alice Chen  Shift Swap Friday - Can you approve?", result[0].body)
        assertEquals("Payroll  Timesheets due at 5 PM today", result[1].body)
    }

    @Test
    fun extractStandardOrEmailMessages_combinesDistinctOutlookSubjectAndBigText() {
        val result = NotificationTextExtractor.extractStandardOrEmailMessages(
            sourceTag = "Outlook",
            title = "Alex Rivera",
            subText = "work@hospital.org",
            text = "Urgent Budget Sign-off",
            bigText = "Please review the Q4 staffing addendum before 4 PM.",
            textLines = emptyList(),
            timestampMillis = 999L,
        )

        assertEquals(1, result.size)
        assertEquals("Alex Rivera", result[0].sender)
        assertEquals("Outlook", result[0].source)
        assertEquals(
            "Urgent Budget Sign-off — Please review the Q4 staffing addendum before 4 PM.",
            result[0].body,
        )
    }

    @Test
    fun extractStandardOrEmailMessages_doesNotDuplicateSubjectWhenBigTextStartsWithText() {
        val result = NotificationTextExtractor.extractStandardOrEmailMessages(
            sourceTag = "Gmail",
            title = "HR Team",
            subText = "",
            text = "Compliance Training",
            bigText = "Compliance Training starts tomorrow at 9 AM.",
            textLines = emptyList(),
            timestampMillis = 555L,
        )

        assertEquals(1, result.size)
        assertEquals("Compliance Training starts tomorrow at 9 AM.", result[0].body)
    }

    @Test
    fun extractStandardOrEmailMessages_filtersPlaceholderOnlyNotifications() {
        val result = NotificationTextExtractor.extractStandardOrEmailMessages(
            sourceTag = "Outlook",
            title = "Outlook",
            subText = "",
            text = "Downloading attachments...",
            bigText = "",
            textLines = emptyList(),
            timestampMillis = 100L,
        )
        assertTrue(result.isEmpty())
    }
}
