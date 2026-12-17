# Downloading & Installing Device Scanner (.dmg Installer)

<p>
  <a href="#-english"><strong>English</strong></a> &nbsp;|&nbsp; <a href="#-bahasa-indonesia"><strong>Bahasa Indonesia</strong></a>
</p>

---

## 🇬🇧 English

Guide for installing **Device Scanner** on macOS without needing a JDK or building from source.

> **Note:** Device Scanner defaults to **English** and includes an instant **`EN | ID`** language toggle in the sidebar (also used for exported HTML reports). The packaged installer targets **macOS** (Apple Silicon). On macOS Intel, Linux, or Windows, run from source via `./gradlew run` (see [`README.md`](README.md)).

### 1. Install ADB (Android Platform Tools)

Device Scanner requires `adb` to communicate with Android phones over USB.

The fastest way via Homebrew:
```bash
brew install android-platform-tools
```
Or install Google's official **Android SDK Platform-Tools** (Android Studio places it at `~/Library/Android/sdk/platform-tools/adb` automatically).

Verify installation:
```bash
adb version
```

### 2. Download the `.dmg` Installer

1. Visit the [**Releases**](../../releases) page of this repository.
2. Download the latest **`Device Scanner-<version>.dmg`** under **Assets**.

### 3. Install (Drag-and-Drop)

1. Open the downloaded **`.dmg`** file.
2. **Drag** the **Device Scanner.app** icon into your **Applications** folder.
3. *Eject* the **Device Scanner** disk image from Finder.

### 4. First Launch (macOS Gatekeeper)

Because release builds are currently unsigned (not notarized with an Apple Developer ID), macOS Gatekeeper may show a warning on first launch:

1. **Right-click** (or *Control-click*) `Device Scanner.app` in **Applications** → choose **Open** → click **Open**.
2. If still blocked (macOS Sequoia+), open **System Settings** ▸ **Privacy & Security** ▸ scroll down to `Device Scanner` ▸ click **Open Anyway**, **or** run in Terminal:
   ```bash
   xattr -dr com.apple.quarantine "/Applications/Device Scanner.app"
   ```
   *(Only needed once per install/update.)*

### 5. Enable USB Debugging on the Android / Samsung Phone

1. Open **Settings > About phone > Software information**, tap **Build number** 7 times until *"Developer mode has been enabled"* appears.
2. Go back to **Settings > Developer options** and turn on **USB debugging**.
3. Connect the phone to your Mac with a **data-capable USB cable** (not a charge-only cable).
4. Unlock the phone screen. When *"Allow USB debugging?"* appears, check *Always allow from this computer* and tap **Allow**.
5. Open **Device Scanner**, wait for the device to show green (**Ready**), and click **Scan now**.

> **Tip:** Turn **USB debugging** back off in **Developer options** once you finish inspecting the phone.

---

## 🇮🇩 Bahasa Indonesia

Panduan instalasi **Device Scanner** pada perangkat macOS tanpa perlu memasang JDK atau build dari source.

> **Catatan:** **Device Scanner** menggunakan **Bahasa Inggris** secara default dan menyediakan tombol ganti bahasa instan **`EN | ID`** di sidebar (termasuk untuk laporan HTML yang diekspor). Installer resmi dikemas untuk **macOS** (Apple Silicon). Untuk menjalankan di macOS Intel, Linux, atau Windows, gunakan build dari source (`./gradlew run`, lihat [`README.md`](README.md)).

### 1. Pasang ADB (Android Platform Tools)

**Device Scanner** membutuhkan `adb` untuk berkomunikasi dengan HP Android lewat kabel USB.

Cara tercepat lewat Homebrew:
```bash
brew install android-platform-tools
```
Atau pasang **Android SDK Platform-Tools** resmi dari Google (Android Studio secara otomatis menyimpannya di `~/Library/Android/sdk/platform-tools/adb`).

Pastikan terpasang:
```bash
adb version
```

### 2. Unduh File Installer `.dmg`

1. Kunjungi halaman [**Releases**](../../releases) pada repository ini.
2. Unduh file **`Device Scanner-<versi>.dmg`** terbaru di bawah bagian **Assets**.

### 3. Instalasi (Drag-and-Drop)

1. Buka file **`.dmg`** yang telah diunduh.
2. **Seret (drag)** ikon **Device Scanner.app** ke dalam folder **Applications**.
3. *Eject* disk image **Device Scanner** dari Finder.

### 4. Pembukaan Pertama Kali (Gatekeeper macOS)

Karena rilis saat ini belum ditandatangani dengan sertifikat Apple Developer ID (belum dinotarisasi), macOS Gatekeeper dapat menampilkan peringatan saat pertama kali dibuka:

1. **Klik kanan** (atau *Control-click*) pada `Device Scanner.app` di folder **Applications** → pilih **Open** → klik **Open**.
2. Jika masih diblokir (macOS Sequoia+), buka **System Settings** ▸ **Privacy & Security** ▸ gulir ke bawah ke pesan `Device Scanner` ▸ klik **Open Anyway**, **atau** jalankan di Terminal:
   ```bash
   xattr -dr com.apple.quarantine "/Applications/Device Scanner.app"
   ```
   *(Langkah ini hanya perlu dilakukan sekali setiap instalasi/update.)*

### 5. Aktifkan USB Debugging di HP Android / Samsung

1. Buka **Settings > About phone > Software information**, ketuk **Build number** 7 kali hingga muncul *"Developer mode has been enabled"*.
2. Kembali ke **Settings > Developer options**, nyalakan **USB debugging**.
3. Colok HP ke Mac menggunakan **kabel data** (bukan kabel charge saja).
4. Buka kunci layar HP. Saat muncul dialog **"Allow USB debugging?"**, centang *Always allow from this computer* lalu ketuk **Allow**.
5. Buka **Device Scanner**, tunggu perangkat muncul dengan status hijau (**Siap** / **Ready**), lalu klik **Scan sekarang** / **Scan now**.

> **Tip:** Setelah selesai memeriksa HP, matikan kembali **USB debugging** di **Developer options** demi keamanan.
