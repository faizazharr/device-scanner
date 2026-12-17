<p align="center">
  <img src="docs/logo.png" width="96" alt="Device Scanner Logo">
</p>

# Device Scanner 🔍

<p align="center">
  <strong>Read-Only, Privacy-First Android & Samsung Diagnostics Desktop App (No Root)</strong><br>
  <em>Built with Kotlin, Compose Desktop &amp; ADB — inspect hardware originality, battery health, financial block / Knox Guard &amp; bypass signs, and spyware indicators over USB.</em>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-macOS%20(DMG)%20%7C%20JVM%2017%2B-black?style=flat-square&logo=apple" alt="Platform">
  <img src="https://img.shields.io/badge/Language-Kotlin%202.4%20%2F%20Compose%20Desktop-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Android-No%20Root%20(ADB%20Read--Only)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android ADB">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="MIT License"></a>
  <img src="https://img.shields.io/badge/UI-EN%20%7C%20ID-0A66C2?style=flat-square" alt="UI Languages: English and Indonesian">
  <img src="https://img.shields.io/badge/Privacy-100%25%20Local%20(Zero%20Telemetry)-success?style=flat-square" alt="Zero Telemetry">
  <a href="https://github.com/faizazharr/device-scanner/actions/workflows/ci.yml"><img src="https://github.com/faizazharr/device-scanner/actions/workflows/ci.yml/badge.svg?style=flat-square" alt="CI"></a>
  <a href="https://saweria.co/izarakuro"><img src="https://img.shields.io/badge/Support-Saweria-orange?style=flat-square&logo=coffeescript&logoColor=white" alt="Support on Saweria"></a>
  <a href="https://ko-fi.com/izarakuro"><img src="https://img.shields.io/badge/Support-Ko--fi-FF5E5B?style=flat-square&logo=kofi&logoColor=white" alt="Support on Ko-fi"></a>
</p>

> **Languages:** Supports **English (default)** and **Bahasa Indonesia** with an instant **`EN | ID`** toggle in the sidebar (saved automatically across launches, including exported HTML reports). Installation guide (EN & ID): [**`DOWNLOAD.md`**](DOWNLOAD.md).

---

## 🔒 Privacy & Zero-Data Collection Guarantee

> [!IMPORTANT]
> ### 🛡️ Official Developer Privacy Mandate
> **The maintainer and contributors DO NOT COLLECT, HARVEST, TRACK, TRANSMIT, OR STORE ANY PRIVATE INFORMATION OR TELEMETRY** from users who install this application.
> - **100% Local Processing**: All 50 ADB probes (52 scan steps) run strictly over your local USB connection (`localhost:5037`) in local memory.
> - **Strictly Read-Only & No Root**: Device Scanner never installs APKs, changes settings, removes apps, or modifies anything on the inspected phone.
> - **On-Device PII Redaction**: Account names/emails (`dumpsys account`) and user display names (`dumpsys user`) are redacted directly on the phone before leaving ADB.
> - **Zero Telemetry & No Cloud Backend**: No tracking SDKs, no remote servers. Reports are exported only when you click **Save report** / **Simpan laporan** (`~/Documents/Device Scanner/`), and per-device scan history is stored locally (`~/Library/Application Support/Device Scanner/history/`).

See [**`SECURITY.md`**](SECURITY.md) for the full privacy and vulnerability-disclosure policy.

---

## ✨ Key Features

Every check is color-coded (green = normal, amber = attention, red = problem, gray = not checked / unavailable), explained in plain language with expandable technical details, and tagged with a confidence level: **Certain** (*Pasti*), **Strong indication** (*Indikasi kuat*), or **Weak indication** (*Indikasi lemah*).

### 1. 🔒 Financial Block, MDM & Anti-Bypass Inspection ([`FinancialLock.kt`](src/main/kotlin/FinancialLock.kt))
Designed to help buyers catch financed/leased phones **and** common bypass tricks before paying:
- **Samsung Knox Guard (KG)**: inspects `knox.kg.state` (`Completed`, `Locked`, `Active`, `Blink`/`Blinking`/`Reminder`, `Pending`/`Activating`, `Broken`/`Error`, `Completing`, `Prenormal`, `Checking`, `Normal`), `ro.boot.kg`, `ro.boot.kg.bit`, and parses `dumpsys knoxguard_service` **log history** to detect state mismatches or prior `Locked`/`Active` records.
- **Anti-Bypass Integrity**: detects disabled or user-uninstalled core guard agents (`com.samsung.android.kgclient`, `com.sec.enterprise.knox.cloudmdm.smdms`), tampered secondary Knox/OTA packages (`klmsagent`, `kpecore`, `mdm`, `wssyncmldm`, `soagent`), tripped Knox / unlocked bootloader / non-green verified boot, and incomplete setup wizard (`device_provisioned=0` / `user_setup_complete=0`).
- **Device Owner, Financed Type & MDM**: parses `dumpsys device_policy` (with `cmd device_policy list-owners` fallback), `Device Owner Type = 1` (`DEVICE_OWNER_TYPE_FINANCED`), `Profile Owner` (distinguishing organization-owned COPE, Work Profile, and Samsung Secure Folder), multi-user device admins, and Android 14+ roles (`FINANCED_DEVICE_KIOSK`, `DEVICE_POLICY_MANAGEMENT_ROLE_HOLDER`, `SYSTEM_SUPERVISION` / `dumpsys supervision`).
- **System Restrictions**: reads `dumpsys user` (User 0 & global device-policy restrictions only—ignoring `Guest restrictions`), Samsung `dumpsys restriction_policy` (`factoryresetallowed`, `firmwarerecoveryallowed`, `powerOffAllowed`, `safeModeAllowed`, `OTAUpgradeEnabled`), and `ProKioskManager`.
- **Financing, MDM & Bypass Apps**: detects enabled AOSP/Google Device Lock Controller & CloudDPC (ignoring disabled stock stubs), Samsung Finance+, PayJoy, Trustonic Telecoms (excluding standard TEE modules), NuovoPay, Workspace ONE, Intune, SOTI, Hexnode, SureMDM, Scalefusion, ManageEngine, Alliance Shield X, and Package Disabler.
- **Network Readiness & Filter Detection**: flags airplane mode, offline / unvalidated internet, strict `hostname` Private DNS (ignoring `opportunistic`), HTTP proxy, and active / always-on lockdown VPN.
- **Retail Demo & LDU**: flags active retail demo mode and Samsung Live Demo Unit model codes (`SM-*X`).
- **FRP & SIM Lock**: checks logged-in Google/Samsung account counts (emails redacted), Android 16+ Trade-in Mode FRP when available, and `gsm.sim.state` carrier lock flags.

### 2. 🧩 Hardware Originality & Battery Health
| Area | How it is checked (ADB, no root) |
|---|---|
| **Battery** | `dumpsys battery` (Samsung `ASOC`/`BSOH`, max temperature), `LLB CAL` manufacture date vs. mainboard `ril.rfcal_date` (> 4 months diff = likely replaced), plus Android 14+ official `service call batteryproperties` and Android 16+ `tradeinmode getstatus` when supported. |
| **Display** | Under-display fingerprint health (aftermarket LCD/non-original panels typically break it), max refresh rate vs. official model spec, and HDR luminance from `dumpsys display`. |
| **Guided Fingerprint Test** | Live 30-second test watching `dumpsys fingerprint` accept/reject counters as you unlock with a finger. |
| **Cameras** | Public camera count, resolution (including binned vs. 200 MP `pixelArraySizeMaximumResolution`), aperture, focal length, OIS, flash, and focal-length role (`Utama`, `Ultra-wide`, `Zoom ±Nx`, `Selfie`). |
| **Sensors & Features** | Verifies accelerometer, gyroscope, magnetometer, light, and proximity sensors; compares hardware features against [`ModelSpecs.kt`](src/main/kotlin/ModelSpecs.kt) (Galaxy A52s 5G, S22/S23/S24/S25 Ultra, S24, S24+). |
| **Storage, RAM & Connectivity** | `dumpsys diskstats`, `/proc/meminfo`, `gsm.sim.state`, `dumpsys telephony.registry`, Wi-Fi, Bluetooth, NFC, GPS, and USB mode. |
| **System & Security** | Knox warranty bit, security patch age, verified boot, bootloader lock state, encryption, and CSC region. |
| **Scan History** | Saves per-serial TSV snapshots locally to detect sudden battery replacements or verdict changes across visits. |

### 3. 🦠 Security & Hijack Indicators ([`Security.kt`](src/main/kotlin/Security.kt))
- Exact package match against **503 bundled indicators** from [AssoEchap `stalkerware-indicators`](https://github.com/AssoEchap/stalkerware-indicators) (CC-BY 4.0).
- Third-party accessibility services & notification listeners (OTP/chat access).
- Sideloaded apps installed outside official stores, highlighting hidden apps with no launcher icon.
- `REQUEST_INSTALL_PACKAGES` and `SYSTEM_ALERT_WINDOW` permissions, global HTTP proxy, active VPN, root indicators, wireless debugging, and Google Play Protect consent.

### 4. 📄 Screening Report & Printable HTML Export
- **3 Tabs**: *Laporan screening* (verdict, coverage %, originality table, fingerprint test, scan history, usage history, financial & security cards, recommendations, interactive manual checklist), *Ringkasan kondisi*, and *Detail perangkat* (8 quick spec tiles + expandable 8-section technical inventory).
- **One-Click HTML Export**: generates a self-contained, HTML-escaped report (`Report-*.html` in English, `Laporan-*.html` in Indonesian) with an embedded logo in `~/Documents/Device Scanner/` and opens it in your browser (`Cmd+P` to save as PDF).

---

## ⚠️ Honest Limitations (Important)

Without root or remote server access, **no USB/ADB tool can guarantee**:
1. **Cloud-side enrollment** in Samsung KME, Google Zero-Touch, or a lender's backend database (or unsecured credit-card/paylater installments without a device lock). For full certainty when buying a used phone:
   - Check **`KG STATUS: COMPLETED`** directly in **Samsung Download Mode** (power off, hold `Vol+` + `Vol−`, plug in USB).
   - Connect the phone to **Wi-Fi without VPN or custom Private DNS** for a few minutes.
   - Perform a **factory reset with Wi-Fi enabled** before finalizing payment.
2. **IMEI / Kemenperin blocklist**: dial `*#06#` and verify on `imei.kemenperin.go.id` (match with the box).
3. **Physical defects**: swollen/leaking batteries, screen burn-in/lines, speaker/mic quality, camera focus/dust, or replaced parts that don't expose software counters.
4. **Antivirus scanning**: `Security.kt` checks settings, permissions, and package names—it cannot inspect APK contents without root.

---

## 🚀 Installation & Running

### Option 1: macOS `.dmg` Installer (Recommended)
Follow the bilingual step-by-step guide in [**`DOWNLOAD.md`**](DOWNLOAD.md), or:
1. Install ADB: `brew install android-platform-tools`
2. Download the latest `.dmg` from [**GitHub Releases**](../../releases) and drag **Device Scanner.app** into **Applications**.
3. On first launch (unsigned build), right-click → **Open**, or run:
   ```bash
   xattr -dr com.apple.quarantine "/Applications/Device Scanner.app"
   ```

### Option 2: Run / Build from Source (Developers)
Prerequisites: **JDK 17+** and **`adb`** (`brew install android-platform-tools` or Android SDK Platform-Tools).

```bash
# 1. Clone the repository
git clone https://github.com/faizazharr/device-scanner.git
cd device-scanner

# 2. Run the desktop app
./gradlew run

# 3. Run the unit test suite (no device required)
./gradlew test

# 4. Build macOS .app bundle (build/compose/binaries/main/app/Device Scanner.app)
./gradlew createDistributable

# 5. Build macOS .dmg installer (build/compose/binaries/main/dmg/)
./gradlew packageDmg
```

### Enable USB Debugging on the Phone
1. **Settings > About phone > Software information** → tap **Build number** 7 times.
2. **Settings > Developer options** → enable **USB debugging**.
3. Connect with a **data-capable USB cable**, unlock the screen, and tap **Allow** on *"Allow USB debugging?"*.
4. Click **Scan now** in Device Scanner. *(Turn USB debugging back off once finished.)*

---

## 📚 Documentation & Community

| Document | Purpose |
|---|---|
| [**`DOWNLOAD.md`**](DOWNLOAD.md) | `.dmg` installation & USB debugging guide (English & Bahasa Indonesia) |
| [**`ARCHITECTURE.md`**](ARCHITECTURE.md) | Tech stack, module layout, data flow, ADB discovery & confidence design |
| [**`CONTRIBUTING.md`**](CONTRIBUTING.md) | Read-only rules, privacy agreement, testing & PR workflow |
| [**`SECURITY.md`**](SECURITY.md) | Privacy mandate, ethical-use scope & vulnerability reporting |
| [**`ROADMAP.md`**](ROADMAP.md) | Current baseline & upcoming milestones |
| [**`CHANGELOG.md`**](CHANGELOG.md) | Release history & unreleased changes |
| [**`RELEASING.md`**](RELEASING.md) | SemVer & automated GitHub Actions release process |
| [**`CODE_OF_CONDUCT.md`**](CODE_OF_CONDUCT.md) | Contributor Covenant v2.1 |

> **Privacy reminder for contributors:** Never commit unredacted screenshots showing real serial numbers or personal app lists, exported `Laporan-*.html` files, scan history TSVs, raw `adb`/`dumpsys`/`getprop` dumps, or signing keys. Use an emulator or redact sensitive data first.

---

## ☕ Support & Donations

Device Scanner is 100% free, ad-free, and telemetry-free. If it helps you inspect devices safely or saves you from buying a locked phone, consider supporting ongoing development:

<p align="center">
  <a href="https://saweria.co/izarakuro">
    <img src="https://img.shields.io/badge/Donate%20via-Saweria%20(Indonesia)-orange?style=for-the-badge&logo=coffeescript&logoColor=white" alt="Donate via Saweria" height="40">
  </a>
  &nbsp;&nbsp;
  <a href="https://ko-fi.com/izarakuro">
    <img src="https://img.shields.io/badge/Donate%20via-Ko--fi%20(International)-FF5E5B?style=for-the-badge&logo=kofi&logoColor=white" alt="Donate via Ko-fi" height="40">
  </a>
</p>

- 🇮🇩 **Indonesia (Saweria)**: [**https://saweria.co/izarakuro**](https://saweria.co/izarakuro) *(QRIS, GoPay, OVO, DANA, LinkAja, ShopeePay)*
- 🌍 **International (Ko-fi)**: [**https://ko-fi.com/izarakuro**](https://ko-fi.com/izarakuro) *(PayPal, Credit/Debit Cards, Apple Pay, Google Pay)*

---

## 📄 License & Credits

- **Device Scanner** is licensed under the [**MIT License**](LICENSE). Copyright © 2026 **Faiz Azhar Ristya Nugraha**.
- Bundled stalkerware indicator list ([`src/main/resources/stalkerware.tsv`](src/main/resources/stalkerware.tsv)) is sourced from [**AssoEchap/stalkerware-indicators**](https://github.com/AssoEchap/stalkerware-indicators) under **CC-BY 4.0**.
- ADB client powered by [**mobile-dev-inc/dadb**](https://github.com/mobile-dev-inc/dadb).
