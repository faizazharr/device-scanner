# Device Scanner

<img src="docs/logo.png" width="96" alt="Logo">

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

Daftar perangkat diperbarui tiap 2 detik. Klik **Scan sekarang**. Log debug tampil di panel kiri bawah dan di terminal.

Tes parser: `./gradlew test`

## Laporan screening

Tab pertama setelah scan, seperti laporan teknisi servis: vonis besar (semua asli / ada yang diganti / mencurigakan / terkunci finansial), status tiap komponen (**Asli**, **Diganti**, **Mencurigakan**, **Belum bisa dicek**) dengan alasan sederhana, riwayat pemakaian (umur HP, umur baterai, kesehatan, suhu tertinggi), kunci finansial, rekomendasi, dan daftar cek manual. Tombol **Simpan laporan** menyimpan HTML ke `~/Documents/Device Scanner/` dan membukanya di browser (Cmd+P untuk PDF).

## Tampilan per kondisi

Menunggu HP (langkah aktifkan USB debugging), HP belum diizinkan, HP siap, sedang memindai (progres per langkah), gagal (ADB tidak jalan, HP tidak merespons, kabel tercabut, belum diizinkan) dengan tombol **Coba lagi**, dan data yang tidak tersedia ditampilkan abu-abu beserta alasan dan cara cek manual.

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
| Kunci & finansial | `knox.kg.state` + `ro.boot.kg.bit` + riwayat `dumpsys knoxguard_service` (Active/Locked/Blink/Broken = bermasalah; Prenormal/Checking/Completing = perlu verifikasi), deteksi bypass (agen Knox Guard/KME/OTA dinonaktifkan atau dihapus dari user, Private DNS kustom, VPN lockdown, proxy, HP offline, setup awal belum selesai, integritas sistem/Knox), Device Owner & `Device Owner Type` (`FINANCED = 1`), Profile Owner (COPE/Work Profile), semua device admin, role Android 14+ (`FINANCED_DEVICE_KIOSK`, `SYSTEM_SUPERVISION`), pembatasan sistem (`dumpsys user`, `dumpsys restriction_policy`, `ProKioskManager`), aplikasi pengunci kredit & MDM (Samsung Finance+, PayJoy, Trustonic Telecoms, NuovoPay, Device Lock Controller aktif, Intune/Workspace ONE/SOTI/Hexnode/SureMDM/Scalefusion/ManageEngine, alat penonaktif paket), unit demo (LDU/Retail), akun Google/Samsung (FRP, email disensor langsung di HP), dan kunci operator. Pendaftaran server jarak jauh (KME/Zero-Touch/database leasing) dan blokir IMEI Kemenperin tidak bisa dipastikan hanya lewat kabel — perlu cek Download Mode & reset pabrik saat online. |

Tab **Detail perangkat** dibuka dengan 8 kotak spesifikasi singkat (layar, prosesor, RAM, penyimpanan, baterai, kamera, sistem, umur HP) dan daftar fitur yang dimiliki. Data teknis lengkap disembunyikan di balik tombol **Lihat**: identitas, sistem operasi, keamanan (verified boot, bootloader, enkripsi), prosesor/GPU/RAM, layar, baterai (kapasitas desain vs estimasi), penyimpanan, konektivitas, spesifikasi tiap kamera, fitur hardware, dan daftar semua sensor. Tiap baris diberi penjelasan singkat untuk orang awam.

Tidak bisa dibaca tanpa root: IMEI (pakai *#06#), jumlah siklus baterai pasti, pembuat panel layar dan chip memori.

Batasan: baterai menggembung atau bocor tidak bisa dideteksi lewat software, perlu cek fisik.

> **Catatan privasi saat berkontribusi:** Jangan commit screenshot yang masih menampilkan nomor seri asli HP, daftar aplikasi pribadi, atau hasil export `Laporan-*.html`, riwayat scan (`*.tsv`), dump `adb`/`dumpsys`/`getprop`, maupun file kunci/signing. Gunakan perangkat emulator atau sensor data pribadi terlebih dahulu sebelum menambahkan tangkapan layar ke `docs/`.

## Data resmi Android dan inovasi deteksi

- **Baterai resmi Android 14+**: tanggal produksi, pemakaian pertama, kesehatan, dan status pengganti dibaca lewat `service call batteryproperties` (tanpa memasang aplikasi). Kalau HAL baterai tidak menyediakannya (misalnya A52s One UI 6.1), dipakai `LLB CAL` Samsung dan ditampilkan "tidak tersedia".
- **Baterai diganti**: status pengganti resmi, lalu tanggal baterai vs tanggal mesin (`ril.rfcal_date`), lalu tanggal pemakaian pertama.
- **Trade-in Mode Android 16** (`tradeinmode getstatus`): siklus, sisa umur penyimpanan, status FRP bila tersedia.
- **Uji sidik jari terpandu**: pengguna membuka kunci dengan jari, aplikasi memantau penghitung `dumpsys fingerprint`. Sensor di bawah layar yang mati adalah tanda layar KW.
- **Refresh rate vs spesifikasi resmi**: layar 60 Hz di model 120 Hz ditandai.
- **Cakupan pemeriksaan** di vonis, dan **riwayat scan per HP** di `~/Library/Application Support/Device Scanner/history/` untuk mendeteksi baterai yang tiba-tiba baru.

## Keamanan & pembajakan

Indikator virus, penyadap (stalkerware), dan aplikasi pembajak, tanpa root dan tanpa mengubah apa pun di HP: cocokkan paket dengan daftar publik [AssoEchap stalkerware-indicators](https://github.com/AssoEchap/stalkerware-indicators) (CC-BY 4.0, dibundel di `src/main/resources/stalkerware.tsv`), izin aksesibilitas dan pembaca notifikasi pihak ketiga, aplikasi dari luar toko resmi yang tidak punya ikon (tersembunyi), izin memasang aplikasi lain, proxy/VPN aktif, root (Magisk, `su`, verified boot oranye), wireless debugging, dan Play Protect. Tiap temuan diberi tingkat risiko, label keyakinan, dan langkah tindakan. Ini bukan antivirus penuh: tanpa root isi file aplikasi tidak bisa dipindai.

## Spesifikasi resmi per model

`src/main/kotlin/ModelSpecs.kt` berisi spesifikasi resmi (S Pen, NFC, UWB, barometer, sidik jari, OIS, baterai, kamera) untuk Galaxy A52s 5G, S22/S23/S24/S25 Ultra, S24 dan S24+. Tambah model cukup satu baris. Fitur dinilai sebagai **Ada**, **Tidak tersedia di model ini** (netral, memang tidak disediakan), **Seharusnya ada, tidak terdeteksi** (kuning, bisa rusak/diganti), atau **Tidak terdeteksi** bila model belum ada di basis data atau datanya tidak terbaca (tidak menebak).

## HP lain dan flagship (Galaxy S Ultra)

Pembacaan tidak terikat ke satu model. Data yang tidak tersedia di suatu HP tampil abu-abu atau "-", bukan error (ada tes `emptyScanDoesNotCrash`, dan sudah dicoba di emulator Android 17). Untuk flagship: kamera resolusi tinggi (200 MP) dibaca dari `pixelArraySizeMaximumResolution`, peran kamera (Utama, Ultra-wide, Zoom ±Nx) dari panjang fokus, S Pen dan UWB dari daftar fitur, nama chip Snapdragon 8 Gen/Elite dan Exynos terbaru dikenali. Belum diuji di S Ultra asli.

## Logo dan paket aplikasi

Logo digambar di `src/main/kotlin/Logo.kt`. Setelah mengubahnya, jalankan `./gradlew exportIcon` untuk membuat ulang `src/main/resources/icon.png` (ikon Dock) dan `packaging/icon.icns`. Aplikasi `.app` dengan nama dan ikon sendiri: `./gradlew createDistributable` (hasil di `build/compose/binaries/main/app/`). Paket `.dmg`: `./gradlew packageDmg`.
