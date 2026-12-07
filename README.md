# PocketTriage — On-Device Privacy-First Shift & Executive Triage (Gemini Nano)

[![PocketTriage Android CI](https://github.com/truthchaos42-blip/pockettriage/actions/workflows/android-ci.yml/badge.svg)](https://github.com/truthchaos42-blip/pockettriage/actions/workflows/android-ci.yml)

**PocketTriage** (`traos.pockettriage`) is a privacy-first Android application that captures, extracts, and prioritizes clinical, executive, and shift-critical communications **100% on-device** using **Google Gemini Nano** via the **ML Kit GenAI Prompt API**. Sensitive communications never leave the device.

## Key Capabilities

- **100% On-Device AI (Gemini Nano):** Zero cloud uploads; works even in offline/dead-zone environments.
- **Multi-Source Notification Capture:** Ingests alerts from Gmail, Outlook, RCS, Slack, Teams, WhatsApp, and SMS (via `NotificationTextExtractor` + on-demand `syncActiveNotificationsNow()`).
- **Visual Triage (Multi-Modal):** Zero-permission Photo Picker & Camera OCR converts paper rosters, whiteboard handoffs, and screenshots into structured `URGENT` / `ACTION` / `FYI` checklists.
- **Tri-Tier Role Presets:** Tailored triage instructions for **Clinical Shift**, **Executive**, and **General** workflows with untrusted-message prompt-injection framing.
- **Defense-in-Depth Security:**
  - `FLAG_SECURE` screen-capture protection + `BiometricPrompt` lock (auto-locks on background)
  - Android Keystore **AES-256-GCM** encrypted local storage (`KeystoreCrypto`) with atomic writes and 12h / 24h / 48h auto-purge retention
  - **Strict Compliance Mode** disabling clipboard, share, and export leakage

## Dual-Flavor Distribution

| Attribute | Enterprise (`enterpriseRelease`) | Google Play (`playStoreRelease`) |
| --- | --- | --- |
| Target | Direct sideload / Private MDM | Public Google Play Store |
| SMS / Contacts | Included (`READ_SMS`, `READ_CONTACTS`) | Stripped via `tools:node="remove"` |
| Feature Flag | `BuildConfig.ENABLE_SMS_ACCESS = true` | `BuildConfig.ENABLE_SMS_ACCESS = false` |
| Notification & Visual Triage | Full | Full |

## Build & Verify

```powershell
# Run unit tests across both flavors and Android Lint
.\gradlew.bat testEnterpriseDebugUnitTest testPlayStoreDebugUnitTest lintEnterpriseDebug

# Build release artifacts
.\gradlew.bat assembleEnterpriseRelease bundlePlayStoreRelease
```
