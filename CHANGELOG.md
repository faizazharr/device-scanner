# Changelog

All notable changes to **Device Scanner** are documented in this file.

The format follows [Semantic Versioning](https://semver.org/).

---

## [Unreleased]

### Added
- Dedicated `FinancialLock` verification module ([`src/main/kotlin/FinancialLock.kt`](src/main/kotlin/FinancialLock.kt)) with expanded, read-only ADB checks:
  - Full Samsung Knox Guard state mapping (`Completed`, `Locked`, `Active`, `Blink`/`Blinking`/`Reminder`, `Pending`/`Activating`, `Broken`/`Error`, `Completing`, `Prenormal`, `Checking`, `Normal`) plus `ro.boot.kg.bit` inspection.
  - `dumpsys knoxguard_service` history parsing and cross-checking against `knox.kg.state` to catch mismatches or prior `Locked`/`Active` transitions.
  - Samsung anti-bypass integrity checks detecting disabled or user-uninstalled core agents (`com.samsung.android.kgclient`, `com.sec.enterprise.knox.cloudmdm.smdms`) and secondary Knox/OTA packages, plus system integrity (Knox void, verified boot, unlocked bootloader, incomplete setup wizard).
  - `Device Owner Type` detection (`DEVICE_OWNER_TYPE_FINANCED = 1`), `cmd device_policy list-owners` fallback, `Profile Owner` (COPE vs. Work Profile, excluding Secure Folder), multi-user device admins, and Android 14+ roles (`FINANCED_DEVICE_KIOSK`, `DEVICE_POLICY_MANAGEMENT_ROLE_HOLDER`, `SYSTEM_SUPERVISION` / `dumpsys supervision`).
  - System restriction parsing across `dumpsys user` (User 0 and global policy restrictions only), Samsung `dumpsys restriction_policy`, and `ProKioskManager`.
  - Expanded financing-lock, MDM, and bypass-tool catalog (Samsung Finance+, PayJoy, Trustonic Telecoms excluding TEE modules, NuovoPay, enabled-only AOSP/Google Device Lock Controller & CloudDPC, Workspace ONE, Intune, SOTI, Hexnode, SureMDM, Scalefusion, ManageEngine, Alliance Shield X, Package Disabler).
  - Retail demo / Samsung Live Demo Unit (`SM-*X`) detection.
  - Network readiness & filter detection (airplane mode, validated internet, strict `hostname` Private DNS, HTTP proxy, VPN / always-on VPN lockdown).
  - Explicit informational disclosures for server-side KME / Zero-Touch / leasing enrollment and Kemenperin IMEI checks.
- On-device redaction of account names/emails (`name=REDACTED`) and user display names in ADB probes.
- Bilingual UI & HTML report support (**English default** + **Bahasa Indonesia**) via [`src/main/kotlin/I18n.kt`](src/main/kotlin/I18n.kt) with an instant `EN | ID` sidebar toggle persisted through `java.util.prefs`.
- Bilingual (English & Bahasa Indonesia) installation guide in [`DOWNLOAD.md`](DOWNLOAD.md).
- Comprehensive unit tests in [`src/test/kotlin/FinancialLockTest.kt`](src/test/kotlin/FinancialLockTest.kt) and [`src/test/kotlin/I18nTest.kt`](src/test/kotlin/I18nTest.kt).
- Open-source repository documentation, `.aiignore`, expanded `.gitignore`, GitHub issue/PR templates, `FUNDING.yml`, and GitHub Actions CI/Release workflows.

### Changed
- Fixed false negatives where empty/unreadable `device_policy` or all-`UNKNOWN` lock checks collapsed to `OK` with `Pasti` confidence.
- Reclassified `knox.kg.state = Prenormal` from `OK` to `WARN` until server verification completes.
- Fixed inverted confidence aggregation for `OK` lock verdicts and capped clean results below `Pasti` (server-side enrollment cannot be confirmed over USB alone).
- Updated `ScreeningReport` and `Main` verdicts so financial warnings/unknowns never render as a clean green banner; added actionable guidance (`Tindakan`) to exported HTML lock tables and Samsung Download Mode + online factory-reset items to the manual checklist.
- Removed unredacted device screenshots containing real serial numbers and personal app lists from `docs/` and git history.

---

## [1.0.0] — Initial Screening Engine & Desktop App

### Added
- Kotlin + Compose Desktop (Material 3) + `dadb` application for read-only Android/Samsung inspection over USB debugging without root.
- **Screening Report & HTML Export**: technician-style verdict, inspection coverage percentage, per-part originality table, usage history, recommendations, manual checklist, and printable HTML export to `~/Documents/Device Scanner/`.
- **Hardware & Battery Diagnostics**:
  - Samsung `ASOC`/`BSOH`, max temperature, and `LLB CAL` vs. `ril.rfcal_date` battery replacement check.
  - Android 14+ official `service call batteryproperties` reader and Android 16+ `tradeinmode getstatus` support.
  - Guided under-display fingerprint test watching `dumpsys fingerprint` accept/reject counters.
  - Display refresh rate comparison against official model specs (`ModelSpecs.kt`), public camera/focal-length role parsing, sensor verification, storage/RAM, cellular/SIM, Wi-Fi/Bluetooth, and Knox/verified boot/bootloader/CSC inventory.
  - Local per-device scan history in `~/Library/Application Support/Device Scanner/history/`.
- **Security & Hijack Indicators**: 503 bundled [AssoEchap `stalkerware-indicators`](https://github.com/AssoEchap/stalkerware-indicators) (CC-BY 4.0), third-party accessibility and notification listeners, hidden sideloaded apps, overlay/install-unknown-apps permissions, proxy/VPN, root, wireless debugging, and Play Protect.
- **Packaging**: automatic ADB lookup for Finder launches, custom vector Canvas logo (`./gradlew exportIcon`), and macOS `.app` / `.dmg` packaging via Compose Desktop.
