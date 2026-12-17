# Device Scanner Project Roadmap 🗺️

This document outlines the planned technical milestones and feature enhancements for **Device Scanner**. Community feedback and pull requests are warmly welcome!

---

## 📍 Current Baseline (v1.0.0 + `main`)

- [x] **Read-Only ADB Scanner**: 50 probes (52 total steps) over USB via `dadb`, zero root and zero APKs installed on the phone.
- [x] **Hardened Financial Block & Anti-Bypass Checks**: Samsung Knox Guard + `knoxguard_service` log history, `ro.boot.kg.bit`, bypass detection (`kgclient`/`smdms` disabled or uninstalled), `DEVICE_OWNER_TYPE_FINANCED`, `FINANCED_DEVICE_KIOSK`, COPE/Work Profile, UserManager & Knox restrictions, `ProKioskManager`, financing/MDM app catalog, LDU/demo detection, and DNS/VPN/proxy/offline readiness checks.
- [x] **Battery & Hardware Originality**: `LLB CAL` vs. `ril.rfcal_date`, Android 14+ `batteryproperties`, Android 16+ `tradeinmode`, guided under-display fingerprint test, refresh-rate check, camera/sensor/feature inspection.
- [x] **Security & Hijack Indicators**: Bundled AssoEchap stalkerware database (503 packages, CC-BY 4.0), accessibility/notification listeners, hidden sideloaded apps, proxy/VPN, root, Play Protect.
- [x] **Screening Report & History**: Printable self-contained HTML export and local per-device TSV scan history.
- [x] **Bilingual UI & Reports (EN / ID)**: English default with instant `EN | ID` sidebar toggle and localized HTML report export.
- [x] **macOS Distribution**: Double-clickable `.app` bundle and `.dmg` installer with automatic ADB path discovery.

---

## 🔮 Upcoming Milestones

### 📌 Milestone 1: Packaging, Signing & Multi-Language UI (v1.1.0)
- [x] **English / Indonesian UI Toggle**: English is the default with an instant `EN | ID` switcher persisted via `java.util.prefs` (covering the UI and exported HTML reports).
- [ ] **Developer ID Signing & Notarization (macOS)**: Sign and notarize release `.dmg` builds so Gatekeeper allows first launch without manual quarantine removal.
- [ ] **Cross-Platform Installers**: Package Windows (`.msi`/`.exe`) and Linux (`.deb`/`.AppImage`) targets alongside macOS `.dmg`, and expand `Adb.findAdb()` lookup paths for Windows/Linux.
- [ ] **Redacted / Emulator Screenshots**: Add clean, privacy-safe screenshots to `docs/` and `README.md`.

### 📌 Milestone 2: Broader OEM & Model Coverage (v1.2.0)
- [ ] **Expanded `ModelSpecs` Database**: Add more Galaxy A, S, Z Fold/Flip, and flagship models, verified against real hardware dumps (including S Pen flag verification).
- [ ] **Non-Samsung OEM Finance Checks**: Add verified, read-only financing lock and integrity checks for Xiaomi, OPPO/Realme/OnePlus, vivo, Motorola, and Transsion (Infinix/Tecno/itel) devices.
- [ ] **Automated Stalkerware List Refresh**: Script or workflow to update `src/main/resources/stalkerware.tsv` cleanly from AssoEchap with attribution checks.

### 📌 Milestone 3: Technician Workflow & Automation (v1.3.0)
- [ ] **Privacy-Safe Debug Bundle Export**: One-click export of an anonymized, PII-redacted text dump to make bug reports easy without leaking serial numbers, IMEIs, or emails.
- [ ] **Headless CLI Mode**: Optional command-line mode (`--scan <serial> --json`) for batch screening and shop automation.
- [ ] **JSON / PDF Export & History Diff View**: Richer visual comparison across multiple scans of the same phone.

---

## 🤝 How to Suggest New Features

1. Open a feature request in [**GitHub Issues**](../../issues).
2. Read [**`CONTRIBUTING.md`**](CONTRIBUTING.md) for privacy, read-only, and accuracy rules.
3. Submit a pull request!
