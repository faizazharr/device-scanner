# Mengunduh & Memasang Device Scanner (.dmg Installer)

Panduan instalasi **Device Scanner** pada perangkat macOS tanpa perlu memasang JDK atau build dari source.

> **Catatan:** Saat ini bahasa antarmuka aplikasi adalah **Bahasa Indonesia** dan installer resmi dikemas untuk **macOS** (Apple Silicon). Untuk menjalankan di macOS Intel, Linux, atau Windows, gunakan build dari source (`./gradlew run`, lihat [`README.md`](README.md)).

---

## 1. Pasang ADB (Android Platform Tools)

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

---

## 2. Unduh File Installer `.dmg`

1. Kunjungi halaman [Releases](../../releases) pada repository ini.
2. Unduh file **`Device Scanner-<versi>.dmg`** terbaru di bawah bagian **Assets**.

---

## 3. Instalasi (Drag-and-Drop)

1. Buka file **`.dmg`** yang telah diunduh.
2. **Seret (drag)** ikon **Device Scanner.app** ke dalam folder **Applications**.
3. *Eject* disk image **Device Scanner** dari Finder.

---

## 4. Pembukaan Pertama Kali (Gatekeeper macOS)

Karena rilis saat ini belum ditandatangani dengan sertifikat Apple Developer ID (belum dinotarisasi), macOS Gatekeeper dapat menampilkan peringatan saat pertama kali dibuka:

1. **Klik kanan** (atau *Control-click*) pada `Device Scanner.app` di folder **Applications** → pilih **Open** → klik **Open**.
2. Jika masih diblokir (macOS Sequoia+), buka **System Settings** ▸ **Privacy & Security** ▸ gulir ke bawah ke pesan `Device Scanner` ▸ klik **Open Anyway**, **atau** jalankan di Terminal:
   ```bash
   xattr -dr com.apple.quarantine "/Applications/Device Scanner.app"
   ```
   *(Langkah ini hanya perlu dilakukan sekali setiap instalasi/update.)*

---

## 5. Aktifkan USB Debugging di HP Android / Samsung

1. Buka **Settings > About phone > Software information**, ketuk **Build number** 7 kali hingga muncul *"Developer mode has been enabled"*.
2. Kembali ke **Settings > Developer options**, nyalakan **USB debugging**.
3. Colok HP ke Mac menggunakan **kabel data** (bukan kabel charge saja).
4. Buka kunci layar HP. Saat muncul dialog **"Allow USB debugging?"**, centang *Always allow from this computer* lalu ketuk **Allow**.
5. Buka **Device Scanner**, tunggu perangkat muncul dengan status hijau (**Siap**), lalu klik **Scan sekarang**.

> **Tip:** Setelah selesai memeriksa HP, matikan kembali **USB debugging** di **Developer options** demi keamanan.
