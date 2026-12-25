# Lithia Label Printer

Aplikasi Android untuk toko yang memakai **Lithia POS**. Aplikasi ini mencetak label barang ke printer thermal **XPrinter** (Bluetooth Classic, protokol **TSPL**, 203/300 DPI) dan mengelola data barang, stok, serta pesanan supplier di Lithia POS langsung dari tablet.

> Nama repo dan package (`com.niimbot.printagent`) berasal dari versi awal yang memakai printer Niimbot. Package ID sengaja **tidak diubah** agar pembaruan otomatis dan data aplikasi yang sudah terpasang tetap berjalan. Lihat [Catatan penamaan](#catatan-penamaan).

## Fitur utama

| Menu | Fungsi |
|---|---|
| **Dasbor** | Statistik barang POS (total barang, total stok, stok menipis, stok habis) beserta daftar barang yang perlu ditambah. Kartu fitur lainnya: Price List supplier (cari harga part, perkiraan modal dengan potongan yang bisa diatur, bawaan −19%), Pesanan Supplier, Bingkai Foto, Label Peringatan (unboxing & review Shopee), Resi PDF (pilihan ukuran kertas 100×150, 100×100, 100×75 mm atau ukuran sendiri, dan jumlah salinan), dan Log Aktivitas. |
| **Printer** | Hubungkan XPrinter yang sudah di-pair, pilih DPI, uji cetak, antrean cetak. |
| **Buat Label** | Form label barang dengan pratinjau langsung, SKU otomatis atau pindai SKU, kode harga beli tersandi, 4 ukuran label (50×30, 50×20, 40×30, 30×20 mm), desain Barcode (Code128) atau QR Code. Tombol **Perbarui Sistem & cetak** menyimpan barang dan stok ke POS lalu mencetak label. |
| **Info Barang** | Daftar barang POS dengan filter, pencarian, dan halaman. Detail dan galeri foto serta video, ubah barang beserta foto dan video (maks. 3 × 30 detik, dikompres ke 720p), cetak ulang label, impor/ekspor Excel (.xlsx). |
| **Pengaturan** | Login Lithia POS, log aktivitas, pembaruan aplikasi. |

Layar tambahan: **Pesanan Supplier** (status `pending` → `dipesan` → `diterima` / `dibatalkan`), **Log Aktivitas** POS, dan **Riwayat** cetak lokal.

Fitur di latar belakang:
- **Server HTTP lokal** (port tetap 8080) untuk menerima perintah cetak dari sistem lain.
- **Foreground service** yang memproses antrean cetak.
- **Auto-start** saat tablet menyala.
- **Pembaruan mandiri** dari server POS (`api-ijm.lithiaproject.site/api/app-updates`) dengan verifikasi SHA-256 dan sertifikat APK.

## Build cepat

Kebutuhan: Android Studio (Ladybug atau lebih baru) atau Android SDK 34 + Java 17.

```bash
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit test
adb install app/build/outputs/apk/debug/app-debug.apk
```

Minimal Android 7.0 (API 24). Perangkat harus punya Bluetooth.

## Login Lithia POS

Fitur yang memakai data POS butuh login di **Pengaturan > Lithia POS**. Username dan password hanya dikirim ke `POST /api/auth/login`. Token akses disimpan terenkripsi (Android Keystore AES-GCM), dan password tidak disimpan. Identitas sesi diambil dari `GET /api/auth/me`. Sesi lokal dihapus saat logout, atau saat `/api/auth/me` mengonfirmasi respons 401.

Cetak lokal (`POST /print`, uji cetak, antrean di latar belakang) tetap berjalan tanpa login POS.

## API lokal

```
GET  http://<ip-tablet>:8080/health
GET  http://<ip-tablet>:8080/status
POST http://<ip-tablet>:8080/print        # JSON: nama, hargaJual, sku (wajib), hargaBeli, stok, satuan, qty, labelDesign, tanggalMasuk
GET  http://<ip-tablet>:8080/jobs[?status=pending|printing|failed|done]
GET  http://<ip-tablet>:8080/jobs/{id}
POST http://<ip-tablet>:8080/test-print
```

Contoh lengkap ada di [PANDUAN.md](PANDUAN.md#6-api-lokal-integrasi-sistem-lain).

## Dokumentasi

- [PANDUAN.md](PANDUAN.md): panduan lengkap instalasi, konfigurasi, penggunaan, dan troubleshooting.
- [docs/self-hosted-updates.md](docs/self-hosted-updates.md): format manifest, kunci tanda tangan, dan cara menerbitkan pembaruan (`tools/release/publish-update.sh`).
- [DESIGN_PROMPT.md](DESIGN_PROMPT.md): spesifikasi layar dan prompt desain UI.
- [docs/protocol-v4.md](docs/protocol-v4.md): arsip protokol Niimbot (sudah tidak dipakai aplikasi).

## Catatan penamaan

Beberapa identifier internal masih memakai nama `niimbot` dan **sengaja dipertahankan**:

| Identifier | Alasan |
|---|---|
| `applicationId` / package `com.niimbot.printagent` | Kalau diganti, Android menganggapnya aplikasi lain. Pembaruan mandiri akan menolak APK baru, dan data aplikasi lama tidak ikut pindah. |
| Database `niimbot_print_agent.db` | Mengganti nama berarti antrean dan riwayat cetak lama hilang. |
| SharedPreferences `niimbot_pos_integration` dan alias Keystore `niimbot_pos_access_token` | Mengganti nama berarti semua pengguna harus login ulang ke POS. |
