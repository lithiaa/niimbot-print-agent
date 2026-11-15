# 🖨️ Lithia Label Printer — Panduan Lengkap

Aplikasi Android untuk toko yang memakai **Lithia POS**. Fungsinya:

- **Mencetak label barang** ke printer thermal **XPrinter** lewat Bluetooth (protokol TSPL).
- **Mengelola barang, stok, supplier, dan pesanan supplier** di Lithia POS langsung dari tablet.
- **Menerima perintah cetak** dari sistem lain lewat server HTTP lokal.

---

## 📋 Daftar Isi

1. [Gambaran Arsitektur](#-1-gambaran-arsitektur)
2. [Persiapan](#-2-persiapan)
3. [Build & Install](#-3-build--install)
4. [Konfigurasi Pertama](#-4-konfigurasi-pertama)
5. [Penggunaan Harian](#-5-penggunaan-harian)
6. [API Lokal (Integrasi Sistem Lain)](#6-api-lokal-integrasi-sistem-lain)
7. [Akses Jaringan](#-7-akses-jaringan)
8. [Pembaruan Aplikasi](#-8-pembaruan-aplikasi)
9. [Troubleshooting](#-9-troubleshooting)
10. [Struktur Project](#-10-struktur-project)

---

## 🏗 1. Gambaran Arsitektur

```
┌──────────────────────┐   HTTPS (login, barang,    ┌──────────────────────────┐
│  Lithia POS API       │ ←── stok, supplier, log) ──│                          │
│  api-ijm.lithia...    │ ──────────────────────────→ │   Tablet Android          │
└──────────────────────┘                             │   Lithia Label Printer    │
                                                     │                          │
┌──────────────────────┐   HTTP POST /print (LAN /  │  • UI kelola barang      │
│  Sistem lain / POS    │ ── LAN) ─────────────────→ │  • Server HTTP :8080     │
└──────────────────────┘                             │  • Antrean cetak (Room)  │
                                                     └────────────┬─────────────┘
┌──────────────────────┐   cek & unduh APK                        │ Bluetooth Classic
│ update.lithia...      │ ←───────────────────────────────────────┤ (SPP) + TSPL
└──────────────────────┘                                          ▼
                                                     ┌──────────────────────────┐
                                                     │  XPrinter (203/300 DPI)   │
                                                     └──────────────────────────┘
```

**Alur cetak label:**
1. Data label datang dari form **Buat Label**, dari **Info Barang** (cetak ulang), atau dari `POST /print`.
2. Job masuk **antrean cetak** (database Room) dan diproses oleh foreground service.
3. App membuat bitmap label (Barcode Code128 atau QR Code) sesuai ukuran yang dipilih.
4. Bitmap diskalakan ke DPI printer (203/300), diubah ke perintah TSPL, lalu dikirim lewat Bluetooth.

---

## 🛠 2. Persiapan

| Item | Keterangan |
|---|---|
| **Laptop/PC** | Untuk build APK (Windows/Mac/Linux) |
| **Android Studio** | Ladybug atau lebih baru, dengan SDK Platform 34 + Build-Tools 34.0.0 dan Java 17 |
| **Tablet/HP Android** | Android 7.0+ (API 24), ada Bluetooth. Kamera opsional (untuk pindai SKU dan foto barang). |
| **Printer XPrinter** | Printer label thermal dengan dukungan TSPL, 203 atau 300 DPI |
| **Media label** | 50×30, 50×20, 40×30, atau 30×20 mm |
| **Akun Lithia POS** | Untuk fitur barang, stok, supplier, dan statistik |
| **Internet** | Untuk akses POS dan pembaruan aplikasi |

---

## 📦 3. Build & Install

### Clone

```bash
git clone https://github.com/lithiaa/niimbot-print-agent.git
```

### Build lewat Android Studio
1. **File → Open** → pilih folder project, lalu tunggu Gradle Sync selesai.
2. **Build → Build Bundle(s)/APK(s) → Build APK(s)**.
3. APK ada di `app/build/outputs/apk/debug/app-debug.apk`.

### Build lewat terminal
```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug
./gradlew testDebugUnitTest   # jalankan unit test
```

### Install ke tablet
1. Aktifkan **Developer options**: Settings → About → tap "Build number" 7×.
2. Aktifkan **USB debugging**.
3. Jalankan `adb install app/build/outputs/apk/debug/app-debug.apk`.

Cara lain: salin APK ke tablet, buka filenya, lalu izinkan **Install unknown apps**.

---

## ⚙️ 4. Konfigurasi Pertama

### 1. Beri izin
Buka aplikasi dan izinkan **Nearby devices / Bluetooth** serta **Notifikasi**. Izin **Kamera** diminta saat dibutuhkan (pindai SKU dan foto barang).

### 2. Pair & hubungkan printer
1. Pair XPrinter dari **pengaturan Bluetooth Android** (PIN biasanya `0000` atau `1234`).
2. Buka tab **Printer** di aplikasi, pilih printer dari daftar perangkat yang sudah di-pair, lalu hubungkan.
3. Pilih **resolusi printer: 203 atau 300 DPI**, sesuai spesifikasi printer.
4. Tap **Uji cetak**. Printer akan mencetak "LABEL UJI".

### 3. Login Lithia POS
1. Buka **Pengaturan → Lithia POS**, lalu masukkan username dan password POS.
2. Token disimpan terenkripsi (Android Keystore AES-GCM). Password tidak disimpan.
3. Setelah login, menu Dasbor, Info Barang, pencarian barang, dan Pesanan Supplier aktif.

### 4. Server lokal (opsional)
Port default **8080** bisa diubah di **Pengaturan → Konfigurasi Server**.

---

## 🧾 5. Penggunaan Harian

### Dasbor
- Statistik: total barang aktif, total stok, stok menipis, stok habis.
- Daftar barang stok menipis dan stok habis. Untuk daftar lengkap, buka **Info Barang**.
- Pintasan ke **Pesanan Supplier** dan **Log Aktivitas**.

### Buat Label
1. Ketik nama barang, atau **cari barang di POS** untuk mengisi form otomatis.
2. **SKU**: kosongkan untuk SKU otomatis, ketik manual, atau tap **Pindai SKU**. SKU barcode hanya boleh berisi karakter yang kompatibel dengan Code128.
3. Isi **Modal** (harga beli), **Harga Jual**, **Jumlah Barang**, **Kode Supplier**, dan **Tanggal masuk**.
4. **Kode Harga**: kosongkan agar dibuat otomatis dari harga modal. Yang tercetak adalah kode sandi, bukan angka modal.
5. Pilih **Ukuran label** (50×30, 50×20, 40×30, 30×20 mm) dan **Desain** (Barcode atau QR Code).
6. Isi **Jumlah Label**, yaitu jumlah salinan yang dicetak (bukan stok).
7. Periksa **pratinjau langsung**, lalu:
   - **Cetak**: label langsung masuk antrean.
   - **Perbarui Sistem & cetak**: barang disimpan/diperbarui di POS, stok ditambah, foto diunggah, lalu label dicetak.

### Info Barang
- Daftar barang POS dengan filter, pencarian, dan halaman.
- **Detail**: informasi barang dan galeri foto (bisa layar penuh). Harga modal bisa disamarkan.
- **Ubah**: edit data barang, ambil atau hapus foto.
- **Cetak ulang**: membuka Buat Label dengan data barang sudah terisi.
- **Excel (.xlsx)**:
  - **Unduh template** untuk mengisi data barang baru.
  - **Ekspor** daftar barang ke Excel.
  - **Impor** barang secara massal. Header kolom dicocokkan otomatis. SKU kosong akan dibuat otomatis, dan SKU yang sudah ada akan diperbarui.

### Pesanan Supplier
- Daftar pesanan ke supplier, dengan pencarian nama.
- Tambah atau ubah pesanan (nama barang, jumlah, status).
- Status: `pending` → `dipesan` → `diterima` / `dibatalkan`.

### Printer
- Status koneksi, antrean cetak, dan uji cetak.
- **Hubungkan Ulang**: muncul saat printer tersimpan sedang terputus. Aplikasi hanya mencoba menyambung sekali saat layanan dimulai; setelah itu tidak ada percobaan otomatis, jadi sambung ulang lewat tombol ini.
- Riwayat job cetak hanya menyimpan **50 job terakhir**. Job yang masih menunggu atau sedang dicetak tidak pernah dihapus.
- **Peringatan**: label 50×30 mm berisi peringatan video unboxing dan ajakan review Shopee.
- **Cetak resi dari PDF**: pilih file PDF resi, lalu setiap halaman disesuaikan ke ukuran label dan dicetak.

### Log Aktivitas & Riwayat
- **Log Aktivitas**: aksi pengguna di POS (pengguna, aksi, status HTTP).
- **Riwayat**: log job cetak lokal di tablet.

---

## 6. API Lokal (Integrasi Sistem Lain)

Aplikasi menjalankan server HTTP (Ktor) di `0.0.0.0:<port>` (default 8080). API ini **tanpa autentikasi**, jadi pakai hanya di jaringan lokal tepercaya.

| Method | Path | Fungsi |
|---|---|---|
| `GET` | `/health` | Cek server: `printerConnected`, `queueSize`, `uptime` |
| `GET` | `/status` | Status printer, antrean (pending/printing/failed), dan statistik |
| `POST` | `/print` | Kirim job cetak (JSON) |
| `GET` | `/jobs` | 50 job terakhir, atau filter `?status=pending\|printing\|failed\|done` |
| `GET` | `/jobs/{id}` | Detail satu job |
| `POST` | `/test-print` | Cetak label uji |

### Kirim job cetak (JSON)

Field wajib: `nama`, `hargaJual`, `sku`.

```bash
curl -X POST http://192.168.1.50:8080/print \
  -H "Content-Type: application/json" \
  -d '{
    "nama": "Baut M8",
    "hargaJual": 5000,
    "hargaBeli": 3000,
    "sku": "BRG-0001",
    "stok": 100,
    "satuan": "pcs",
    "qty": 2,
    "labelDesign": "BARCODE",
    "tanggalMasuk": "2026-11-13"
  }'
```

| Field | Tipe | Keterangan |
|---|---|---|
| `nama` | string | Nama barang (wajib) |
| `hargaJual` | angka | Harga jual (wajib) |
| `sku` | string | SKU, dipakai sebagai isi barcode (wajib) |
| `hargaBeli` | angka | Harga modal, dicetak sebagai kode sandi |
| `stok`, `satuan` | angka, string | Info stok (default satuan `pcs`) |
| `qty` | angka | Jumlah salinan label (default 1) |
| `labelDesign` | `BARCODE` / `QR_CODE` | Desain label (default `BARCODE`) |
| `barcode` | string | Isi barcode, kalau berbeda dari SKU |
| `tanggalMasuk` | `YYYY-MM-DD` | Tanggal masuk barang |

Respons:
```json
{"success": true, "jobId": 12, "message": "Print job queued"}
```

> **Keterbatasan:** `POST /print` versi multipart (`file`/`image`) dan field `imageBase64` memang diterima, tetapi gambar yang dikirim **belum ikut dicetak**. Server hanya membuat job bernama `RAW-<timestamp>`. Untuk mencetak label barang, pakai format JSON di atas.

### Contoh dari Python

```python
import httpx

TABLET_URL = "http://192.168.1.50:8080"

async def print_label(nama: str, harga: int, sku: str, qty: int = 1):
    async with httpx.AsyncClient(timeout=30) as client:
        resp = await client.post(f"{TABLET_URL}/print", json={
            "nama": nama, "hargaJual": harga, "sku": sku, "qty": qty,
        })
        return resp.json()
```

---

## 🌐 7. Akses Jaringan

Server lokal hanya dimaksudkan untuk jaringan lokal (LAN). Sistem lain harus berada di WiFi yang sama dengan tablet dan memakai `http://<ip-tablet>:8080`. Aplikasi tidak menyediakan pengaturan akses jarak jauh.

---

## 🔄 8. Pembaruan Aplikasi

- Aplikasi mengecek `https://update.lithiaproject.site/latest.json` saat dibuka, dan bisa dicek manual lewat **Pengaturan → Pembaruan Aplikasi → Periksa Pembaruan**.
- APK diunduh lalu diverifikasi **ukuran, SHA-256, package ID, versionCode, dan sertifikat penanda tangan** sebelum dipasang.
- Saat pertama kali update, Android meminta izin **Install unknown apps** untuk aplikasi ini.
- Format manifest dan cara menerbitkan rilis: [docs/self-hosted-updates.md](docs/self-hosted-updates.md).

---

## 🐛 9. Troubleshooting

### Printer tidak muncul / gagal terhubung
| Kemungkinan | Solusi |
|---|---|
| Printer belum di-pair | Pair dulu dari pengaturan Bluetooth Android |
| Izin belum diberi | Settings → Apps → Lithia Label Printer → Permissions → Nearby devices |
| Printer mati atau jauh | Nyalakan printer, jarak < 5 meter |
| Terhubung ke perangkat lain | Putuskan printer dari HP atau aplikasi lain |
| Printer sempat mati / terputus | Nyalakan printer, lalu tap **Hubungkan Ulang** di tab Printer (tidak ada sambung ulang otomatis) |

### Hasil cetak salah
| Gejala | Solusi |
|---|---|
| Ukuran gambar terlalu besar/kecil atau terpotong | Pastikan pilihan **203/300 DPI** sesuai printer |
| Label bergeser atau terlewat | Pastikan ukuran label di form sama dengan media yang terpasang, lalu kalibrasi gap printer |
| Barcode tidak terbaca | Pakai SKU berisi huruf Latin, angka, dan simbol standar saja |
| Tidak mencetak sama sekali | Cek kertas, tutup cover, cek baterai printer |

### Fitur POS tidak jalan
| Gejala | Solusi |
|---|---|
| "Login ke Lithia POS di Pengaturan" | Login di Pengaturan → Lithia POS |
| Sesi berakhir / 401 | Login ulang |
| "Akun tidak diizinkan mengakses fitur ini" | Minta admin POS menambahkan hak akses akun |
| Pencarian atau statistik gagal | Periksa koneksi internet |

### Server lokal tidak bisa diakses
| Kemungkinan | Solusi |
|---|---|
| IP salah | Cek IP tablet di pengaturan WiFi |
| Port berbeda | Cek Pengaturan → Konfigurasi Server |
| Aplikasi di-kill sistem | Pastikan notifikasi layanan masih ada. Set baterai aplikasi ke **Unrestricted**. |

### Logcat
```bash
adb logcat -s PrintService PrintServer LabelFragment
```

---

## 📁 10. Struktur Project

```
app/src/main/java/com/niimbot/printagent/
├── LithiaLabelApplication.kt     # Entry point Hilt
├── ble/XPrinterBluetoothManager.kt  # Koneksi Bluetooth Classic + encoding TSPL
├── data/                         # Room: PrintJob, PrintLog, PrinterConfig, aturan antrean
├── di/                           # Modul Hilt
├── label/                        # Generator label (barcode/QR), peringatan pembeli, resi PDF, SKU, validasi form
├── pos/                          # Klien Lithia POS, model, aturan produk/foto/supplier, token terenkripsi
├── receiver/BootReceiver.kt      # Auto-start saat boot
├── server/PrintServer.kt         # Server HTTP Ktor (/print, /status, /jobs, ...)
├── service/PrintForegroundService.kt # Proses antrean cetak di latar belakang
├── ui/                           # Fragment: Dasbor, Printer, Buat Label, Info Barang, Pengaturan, Pesanan Supplier, Log
├── update/                       # Cek, unduh, verifikasi, dan pasang pembaruan
└── util/                         # ByteUtils, ProductExcelHelper (impor/ekspor .xlsx)
```

Unit test ada di `app/src/test/`.

---

## 📌 Catatan

- **Nama package `com.niimbot.printagent`** adalah peninggalan versi awal (printer Niimbot) dan sengaja dipertahankan. Kalau diganti, pembaruan mandiri gagal dan data serta login di tablet yang sudah terpasang hilang.
- [docs/protocol-v4.md](docs/protocol-v4.md) adalah arsip protokol Niimbot dan tidak dipakai lagi oleh aplikasi.
- **Tips operasional**: selalu sambungkan tablet ke charger, set baterai aplikasi ke **Unrestricted**, dan uji antrean dengan banyak label (misalnya 50 label berturut-turut).
