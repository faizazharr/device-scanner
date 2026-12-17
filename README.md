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

## Yang dicek

Hasil ditampilkan per komponen dengan warna (hijau normal, kuning perhatian, merah bermasalah, abu-abu belum bisa dicek), satu kalimat bahasa awam, dan detail teknis yang bisa dibuka. Tiap hasil diberi label seberapa yakin: **Pasti**, **Indikasi kuat**, atau **Indikasi lemah**.

| Komponen | Cara cek (ADB, tanpa root) |
|---|---|
| Baterai | `dumpsys battery`: ASOC/BSOH Samsung, suhu tertinggi, tanggal produksi baterai (`LLB CAL`) dibanding tanggal produksi mesin (`ril.rfcal_date`). Selisih > 4 bulan = baterai pernah diganti. |
| Layar | Sidik jari di dalam layar hanya jalan di panel OLED asli; refresh rate maksimal dan kecerahan HDR dari `dumpsys display`. |
| Sidik jari | `dumpsys fingerprint`: jenis sensor, jumlah terdaftar, error HAL. |
| Kamera | `dumpsys media.camera`: jumlah kamera terdeteksi. |
| Sensor | `dumpsys sensorservice`: sensor gerak, giroskop, kompas, cahaya, jarak harus ada. |
| Penyimpanan & RAM | `dumpsys diskstats`, `/proc/meminfo`. |
| Jaringan seluler | `gsm.sim.state`, `dumpsys telephony.registry`: SIM, operator, sinyal. |
| Wi-Fi & Bluetooth | Status nyala (perlu dinyalakan untuk dicek). |
| Sistem & keamanan | Knox warranty bit, patch keamanan, bootloader, CSC. |

Batasan: baterai menggembung atau bocor tidak bisa dideteksi lewat software, perlu cek fisik.

![Ringkasan](docs/ringkasan.jpg)
![Komponen](docs/komponen.jpg)
