## 📋 Pull Request Summary

<!-- Briefly describe the problem, motivation, or new feature. -->

---

## 🛠️ Changes Made

-
-
-

---

## 🛡️ Safety, Privacy & Quality Checklist

Please verify each item before requesting review:

- [ ] **Strictly Read-Only**: No ADB command modifies device state, installs/removes packages, or changes settings.
- [ ] **No Bypass Functionality**: Does not bypass, disable, or remove Knox Guard, MDM, Device Owner, carrier locks, or FRP.
- [ ] **Zero Telemetry & PII Redaction**: No external network calls/tracking added; any probe output containing emails, user names, or tokens is redacted on-device before reaching logs or memory.
- [ ] **No Private Data Committed**: No real serial numbers, IMEIs, raw `dumpsys`/`getprop` dumps, `Laporan-*.html` files, or unredacted screenshots included.
- [ ] **Graceful Degradation**: Missing/unreadable probe data evaluates to `UNKNOWN` or `"-"` (never falsely reported as `OK` / `Pasti`).
- [ ] **Tests Added / Passing**: `./gradlew test --rerun-tasks` passes cleanly.
- [ ] **Packaging Checked** *(if touching UI, packaging, or JDK dependencies)*: `./gradlew createDistributable` succeeds under the bundled jlink module set.

---

## 📸 Screenshots (If Applicable)

<!-- Attach only emulator or redacted screenshots when changing the UI. -->
