# Contributing to Device Scanner

Thank you for your interest in contributing to **Device Scanner**! 🎉

Device Scanner is an open-source, privacy-first, read-only desktop utility (Kotlin + Compose Desktop + ADB) for inspecting Android devices—focused on Samsung—without root. To keep it trustworthy for buyers, sellers, and repair technicians, all contributors must follow the rules below.

---

## 🛡️ 1. Strictly Read-Only & Diagnostic-Only Rules (Crucial)

1. **Never Modify the Inspected Device**:
   - ❌ **NEVER** run `pm uninstall`, `pm disable-user`, `pm clear`, `pm grant`, `settings put`, `dpm remove-active-admin`, `reboot`, `wipe`, `install`, or any command that changes phone state.
   - ✅ **ONLY** execute strictly read-only shell commands (`getprop`, `dumpsys`, `pm list`, `settings get`, `cmd role get-role-holders`, `cmd device_policy list-owners`, `service call` getter transactions, `cat /proc/...`, etc.).
2. **No Lock-Bypass / Unlock Features**:
   - ❌ **NEVER** add features, scripts, or guides that bypass, disable, or remove Knox Guard, MDM, Device Owner, carrier locks, or FRP.
   - ✅ Detecting bypass indicators (so buyers aren't tricked into purchasing a temporarily bypassed financed phone) is encouraged.
3. **Never Crash or Guess on Missing Data**:
   - Non-Samsung phones, older/newer Android versions, and stripped ROMs may omit fields or services.
   - Missing or unreadable data must degrade gracefully to `Severity.UNKNOWN` or `"-"` — **never** silently report `Severity.OK` / `Pasti` when a core probe fails.

---

## 🔒 2. Privacy & Zero-Telemetry Agreement

All contributors must strictly uphold the project's privacy guarantee:

1. **Zero Telemetry**: Never add analytics, crash-reporting SDKs, update pings, or remote HTTP calls without explicit maintainer approval.
2. **Redact PII on the Device**: Whenever a new ADB probe reads a service that can contain emails, user names, phone numbers, IMEIs, MAC addresses, or account tokens (e.g. `dumpsys account`, `dumpsys user`), strip/redact them inside the shell pipeline before the string even reaches JVM memory or logs.
3. **Never Commit Personal Data**:
   - Never commit real device serial numbers, IMEIs, raw `adb`/`dumpsys`/`getprop` dumps, exported `Report-*.html` / `Laporan-*.html` files, scan history TSVs, or unredacted screenshots (see [`.gitignore`](.gitignore) and [`.aiignore`](.aiignore)).
   - Use **emulator** output or **redacted/synthetic** fixtures in tests, docs, and issues.

---

## 🧪 3. Parser Honesty & False-Positive Discipline

- **Verify on real output before shipping**: Whenever adding a new `dumpsys` / `getprop` check, verify the exact output shape on a clean stock device (or emulator) so default/benign flags do not false-positive (for example, `com.android.devicelockcontroller` is preinstalled disabled on clean Android 14+, `Guest restrictions` in `dumpsys user` contain `no_sms`, and `private_dns_specifier` retains stale values when `private_dns_mode=opportunistic`).
- **Keep confidence labels honest**:
  - `Confidence.PASTI` — confirmed hardware fuse/flag or authoritative OS policy flag.
  - `Confidence.KUAT` — corroborated sensor/chip/system-service reading.
  - `Confidence.LEMAH` — hint, self-reported value, or partial signal requiring manual verification.
- **Avoid undocumented magic constants as `BAD`**: If a vendor hex code (such as `ro.boot.kg`) isn't officially documented, show it in technical details or warn cautiously rather than making a hard `BAD` verdict.
- **Keep checks deterministic and unit-tested**: Every new parser or rule belongs in a pure Kotlin function taking raw strings / `ScanResult`, backed by tests in `src/test/kotlin/`.

---

## 🚀 4. Development & Build Workflow

### Prerequisites
- **JDK 17+**
- **ADB** (`brew install android-platform-tools` or Android SDK Platform-Tools) — only needed for live device testing; unit tests run without a device.
- **macOS** for `.app` / `.dmg` packaging (Compose Desktop `./gradlew run` works cross-platform).

### Common Commands
```bash
# Run all unit tests
./gradlew test

# Run tests without cache
./gradlew test --rerun-tasks

# Launch the desktop app from source
./gradlew run

# Regenerate src/main/resources/icon.png and packaging/icon.icns after editing Logo.kt
./gradlew exportIcon

# Build macOS .app bundle
./gradlew createDistributable

# Build macOS .dmg installer
./gradlew packageDmg
```

### Adding a New Phone Model to `ModelSpecs.kt`
Adding a model only requires one verified entry in [`src/main/kotlin/ModelSpecs.kt`](src/main/kotlin/ModelSpecs.kt), keyed by model prefix (e.g. `"SM-S938"` matches `SM-S938B`, `SM-S938U`, etc.). Mark unverified hardware flags cautiously (see `unverified` in `ModelSpecs.kt`) and add a unit test in [`src/test/kotlin/ModelSpecsTest.kt`](src/test/kotlin/ModelSpecsTest.kt).

---

## 📝 5. Pull Request Guidelines

Before opening a PR:
1. Run `./gradlew test --rerun-tasks` and confirm all tests pass.
2. Confirm `./gradlew createDistributable` succeeds if you touched UI, packaging, or JDK dependencies (remember `build.gradle.kts` uses a minimal jlink module list).
3. Double-check `git diff` for any leaked serial numbers, emails, raw dumps, or unredacted screenshots.
4. Fill out the [PR template](.github/pull_request_template.md) clearly, and include redacted/emulator screenshots if changing the UI.

By participating in this project, you agree to abide by the [Code of Conduct](CODE_OF_CONDUCT.md).

---

## ☕ Support the Project

- 🇮🇩 **Local Indonesia (Saweria)**: [**https://saweria.co/izarakuro**](https://saweria.co/izarakuro)
- 🌍 **International (Ko-fi)**: [**https://ko-fi.com/izarakuro**](https://ko-fi.com/izarakuro)
