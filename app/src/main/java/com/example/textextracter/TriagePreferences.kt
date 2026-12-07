package com.example.textextracter

import android.content.Context
import androidx.core.content.edit

object TriagePreferences {
    private const val PREFS_NAME = "text_triage_prefs"
    private const val KEY_LAST_SCAN_MS = "last_scan_ms"
    private const val KEY_SCAN_WINDOW = "scan_window"
    private const val KEY_MONITORED_PACKAGES = "monitored_packages"
    private const val KEY_STRICT_COMPLIANCE = "strict_compliance_mode"
    private const val KEY_RETENTION_WINDOW = "retention_window"
    private const val KEY_ROLE_PRESET = "role_preset"
    private const val KEY_EMAIL_DEFAULTS_MIGRATED = "email_defaults_v1_migrated"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLastScanMillis(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_SCAN_MS, 0L)
    }

    fun setLastScanMillis(context: Context, timestampMillis: Long) {
        prefs(context).edit { putLong(KEY_LAST_SCAN_MS, timestampMillis) }
    }

    fun getScanWindow(context: Context): ScanWindow {
        val raw = prefs(context).getString(KEY_SCAN_WINDOW, null)
        return runCatching { ScanWindow.valueOf(raw ?: "") }
            .getOrElse {
                if (getLastScanMillis(context) > 0L) ScanWindow.SINCE_LAST else ScanWindow.LAST_24H
            }
    }

    fun setScanWindow(context: Context, window: ScanWindow) {
        prefs(context).edit { putString(KEY_SCAN_WINDOW, window.name) }
    }

    fun getMonitoredPackages(context: Context): Set<String> {
        val p = prefs(context)
        val saved = p.getStringSet(KEY_MONITORED_PACKAGES, null)?.toSet()
        if (saved == null) {
            return MonitoredAppsCatalog.defaultPackages
        }
        if (!p.getBoolean(KEY_EMAIL_DEFAULTS_MIGRATED, false)) {
            val migrated = saved + setOf(
                "com.google.android.gm",
                "com.microsoft.office.outlook",
            )
            p.edit {
                putStringSet(KEY_MONITORED_PACKAGES, migrated)
                putBoolean(KEY_EMAIL_DEFAULTS_MIGRATED, true)
            }
            return migrated
        }
        return saved
    }

    fun setMonitoredPackages(context: Context, packages: Set<String>) {
        prefs(context).edit {
            putStringSet(KEY_MONITORED_PACKAGES, packages.toSet())
            putBoolean(KEY_EMAIL_DEFAULTS_MIGRATED, true)
        }
    }

    fun isStrictComplianceMode(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_STRICT_COMPLIANCE, true)
    }

    fun setStrictComplianceMode(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_STRICT_COMPLIANCE, enabled) }
    }

    fun getRetentionWindow(context: Context): RetentionWindow {
        val raw = prefs(context).getString(KEY_RETENTION_WINDOW, null)
        return runCatching { RetentionWindow.valueOf(raw ?: "") }
            .getOrDefault(RetentionWindow.HOURS_48)
    }

    fun setRetentionWindow(context: Context, window: RetentionWindow) {
        prefs(context).edit { putString(KEY_RETENTION_WINDOW, window.name) }
    }

    fun getRolePreset(context: Context): TriageRolePreset {
        val raw = prefs(context).getString(KEY_ROLE_PRESET, null)
        return runCatching { TriageRolePreset.valueOf(raw ?: "") }
            .getOrDefault(TriageRolePreset.CLINICAL)
    }

    fun setRolePreset(context: Context, preset: TriageRolePreset) {
        prefs(context).edit { putString(KEY_ROLE_PRESET, preset.name) }
    }
}
