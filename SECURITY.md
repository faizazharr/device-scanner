# Security & Privacy Policy 🔒

## 🛡️ Absolute Privacy & Zero-Data Collection Guarantee

**The maintainer and all contributors DO NOT COLLECT, HARVEST, TRACK, OR STORE ANY PRIVATE INFORMATION** from users who run Device Scanner or contribute to this repository.

- **100% On-Device / Local Processing**: Every ADB probe is executed strictly over your local USB connection (`localhost:5037`) and analyzed in local memory on your computer.
- **Zero Telemetry & No Remote Servers**: Device Scanner never connects to any cloud backend, contains zero analytics or tracking SDKs, and never transmits serial numbers, account names, installed package lists, or diagnostic results over the network.
- **Strictly Read-Only Without Root**: Device Scanner never modifies system settings, installs APKs, removes packages, or changes device state on the inspected phone.
- **On-Device PII Redaction**:
  - Account names/emails from `dumpsys account` are redacted directly on the phone (`name=REDACTED`) so only account counts and types (`com.google`, `com.osp.app.signin`) are returned.
  - User display names from `dumpsys user` are redacted directly on the phone (`USER` / `REDACTED`).
- **Local Storage Only**:
  - Exported HTML reports are written only when you click **Save report** / **Simpan laporan** to `~/Documents/Device Scanner/`.
  - Per-device scan history (timestamp, battery date, battery health, verdict — no personal data) is stored locally at `~/Library/Application Support/Device Scanner/history/`.

---

## ⚠️ Scope & Ethical Use

Device Scanner is strictly a **diagnostic and buyer-verification tool** to help users and repair technicians inspect secondhand Android devices (hardware originality, battery wear, financial lock status, and security posture).

- Do **not** submit PRs, scripts, or instructions that bypass, remove, disable, or tamper with Knox Guard, MDM, Device Owner, carrier locks, or FRP.
- Always obtain explicit consent from the device owner before connecting and scanning a phone via USB debugging.

---

## 🚨 Reporting a Vulnerability

If you discover a security vulnerability, privacy leak (such as unredacted PII in a probe or log), or safety issue in Device Scanner, please report it responsibly:

1. Open a private **GitHub Security Advisory** via the **Security** tab of this repository, **or**
2. Contact the maintainer directly at `faizazharr@gmail.com`.

Please do **not** open a public issue containing unredacted device logs, real serial numbers, IMEIs, or emails.
