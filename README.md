# Device Scanner

Aplikasi desktop (Kotlin + Compose Desktop + [dadb](https://github.com/mobile-dev-inc/dadb)) untuk memeriksa HP Android, fokus Samsung, lewat kabel USB dan ADB tanpa root. Tujuan akhir: deteksi sparepart non-ori/KW. Tahap sekarang: deteksi HP tercolok, status otorisasi USB debugging, dan scan identitas + baterai.

## Aktifkan USB debugging di HP Samsung

1. **Settings > About phone > Software information**, ketuk **Build number** 7 kali sampai muncul "Developer mode has been enabled".
2. Kembali ke **Settings > Developer options**, nyalakan **USB debugging**.
3. Colok HP ke Mac pakai kabel data (bukan kabel charge saja).
4. Di HP muncul dialog **"Allow USB debugging?"**: centang *Always allow from this computer*, ketuk **Allow**.
5. Kalau dialog tidak muncul: cabut-colok kabel, atau di Developer options ketuk **Revoke USB debugging authorizations** lalu colok lagi.

Cek dari Terminal: `adb devices` harus menampilkan serial dengan status `device` (bukan `unauthorized`).

## Menjalankan

Butuh JDK 17+ dan `adb` (Android SDK platform-tools atau `brew install android-platform-tools`).

```bash
./gradlew run
```

Daftar perangkat diperbarui tiap 2 detik. Klik **Scan identitas & baterai**. Log debug tampil di panel kiri bawah dan di terminal.

Tes parser: `./gradlew test`

## Yang dibaca

- `getprop`: merek, model, versi Android, build, patch keamanan, CSC, Knox warranty bit, bootloader.
- `dumpsys battery`: level, status, health, suhu, tegangan, charge counter, dan `mSavedBatteryAsoc` (kesehatan baterai versi Samsung, di One UI baru).
- Estimasi kapasitas penuh = charge counter / level. Kasar, bandingkan dengan kapasitas desain model.
