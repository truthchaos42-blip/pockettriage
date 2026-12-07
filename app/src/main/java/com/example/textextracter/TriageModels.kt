package com.example.textextracter

import java.util.UUID

enum class UrgencyTier(val label: String, val sortOrder: Int) {
    URGENT("URGENT", 0),
    ACTION("ACTION", 1),
    FYI("FYI", 2),
}

enum class TierFilter(val label: String, val tier: UrgencyTier?) {
    ALL("All", null),
    URGENT("Urgent", UrgencyTier.URGENT),
    ACTION("Action", UrgencyTier.ACTION),
    FYI("FYI", UrgencyTier.FYI),
}

data class TriageItem(
    val id: String = UUID.randomUUID().toString(),
    val tier: UrgencyTier,
    val sender: String,
    val summary: String,
    val timeHint: String = "",
    val isDone: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

enum class ScanWindow(val label: String) {
    SINCE_LAST("Since Last"),
    LAST_4H("Last 4h"),
    LAST_24H("Last 24h"),
}

enum class RetentionWindow(val label: String, val millis: Long) {
    HOURS_12("12h", 12L * 3600L * 1000L),
    HOURS_24("24h", 24L * 3600L * 1000L),
    HOURS_48("48h", 48L * 3600L * 1000L),
}

enum class TriageRolePreset(
    val label: String,
    val description: String,
    val promptGuidance: String,
) {
    CLINICAL(
        label = "Clinical Shift",
        description = "Prioritizes staffing call-outs, shift swaps, coverage, equipment alerts & urgent patient-flow logistics.",
        promptGuidance = "Use URGENT for same-day staffing changes, call-outs, shift coverage requests, urgent clinical logistics, or immediate deadlines.",
    ),
    EXECUTIVE(
        label = "Executive",
        description = "Prioritizes leadership escalations, sign-offs, compliance deadlines & same-day schedule shifts.",
        promptGuidance = "Use URGENT for leadership escalations, contract/policy sign-offs, compliance deadlines, stakeholder requests, or same-day schedule shifts.",
    ),
    GENERAL(
        label = "General",
        description = "Balanced triage for chats, emails, appointments, deadlines, and deliveries.",
        promptGuidance = "Use URGENT for same-day schedule changes, time-sensitive requests, or immediate deadlines.",
    ),
}

data class MonitoredApp(
    val packageName: String,
    val displayName: String,
    val sourceTag: String,
)

object MonitoredAppsCatalog {
    val supportedApps = listOf(
        MonitoredApp("com.google.android.apps.messaging", "Google Messages (RCS)", "RCS"),
        MonitoredApp("com.google.android.gm", "Gmail", "Gmail"),
        MonitoredApp("com.microsoft.office.outlook", "Outlook", "Outlook"),
        MonitoredApp("com.microsoft.teams", "Microsoft Teams", "Teams"),
        MonitoredApp("com.whatsapp", "WhatsApp", "WhatsApp"),
        MonitoredApp("com.Slack", "Slack", "Slack"),
    )

    val defaultPackages: Set<String> = setOf(
        "com.google.android.apps.messaging",
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.microsoft.teams",
        "com.whatsapp",
        "com.Slack",
    )

    fun sourceTagFor(packageName: String): String {
        return supportedApps.firstOrNull { it.packageName == packageName }?.sourceTag ?: "Notif"
    }
}
