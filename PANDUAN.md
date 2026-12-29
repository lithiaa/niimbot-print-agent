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

APK rilis (`./gradlew assembleRelease`) hanya ditandatangani jika kunci produksi ada di `~/.lithia-signing/`; lihat [bagian 8](#-8-pembaruan-aplikasi).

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
5. Printer ini tersimpan. Berikutnya cukup mencetak seperti biasa; aplikasi menghubungkan printer sendiri.

Untuk memakai satu printer dengan dua HP atau lebih, lakukan langkah 1–4 di **setiap HP**.

### 3. Login Lithia POS
1. Buka **Pengaturan → Lithia POS**, lalu masukkan username dan password POS.
2. Token disimpan terenkripsi (Android Keystore AES-GCM). Password tidak disimpan.
3. Setelah login, menu Dasbor, Info Barang, pencarian barang, dan Pesanan Supplier aktif.

### 4. Server lokal (opsional)
Server lokal selalu berjalan di port **8080** (tidak perlu diatur).

---

## 🧾 5. Penggunaan Harian

### Dasbor
- Statistik: total barang aktif, total stok, stok menipis, stok habis.
- Daftar barang stok menipis dan stok habis. Untuk daftar lengkap, buka **Info Barang**.
- Kartu **fitur lainnya** (ikon bulat): **Price List**, **Pesanan Supplier**, **Log Aktivitas**, **Resi PDF**, **Label Peringatan**, dan **Bingkai Foto**. Price List, Pesanan Supplier, dan Log Aktivitas butuh login Sistem.
  - **Price List**: cari harga eceran resmi part dari price list supplier (Fuso 2026, MMKSI Mei 2026, WTB April 2026) berdasarkan nomor part, nama, atau model, atau pindai barcode nomor part. Filter per sumber di bawah kolom cari. Tiap part menampilkan harga baru, harga lama (dicoret), dan persentase kenaikan; lencana hijau **Di Sistem** muncul bila SKU barang sama dengan nomor part. Harga di price list adalah **harga jual yang disarankan**, bukan modal, jadi di bawah tiap harga ada **Modal ≈ Rp …** hasil harga dikurangi potongan (bawaan **−19%**). Ketuk tombol potongan (**−19%**) untuk memilih −10/15/19/20/25/30% atau mengetik sendiri (0–90%, boleh desimal seperti 19,5); nilainya diingat. **Sembunyikan** menyembunyikan perkiraan modal. Detail part juga menampilkan perkiraan modal dan, bila barangnya ada di Sistem, margin terhadap harga jual Sistem. Ketuk part untuk detail, **Salin No. Part**, atau **Buka Barang**. Butuh server Sistem yang sudah mendukung price list; bila belum, muncul pesan "Server Sistem belum mendukung price list".
  - **Label Peringatan**: label 50×30 mm berisi peringatan video unboxing dan ajakan review Shopee.
  - **Resi PDF**: pilih file PDF resi, lalu setiap halaman disesuaikan ke ukuran label dan dicetak. Pilih **Ukuran kertas** sesuai gulungan label di printer: **100 × 150 mm** (A6 / 4×6 inci, ukuran resi paling umum dan bawaan), **100 × 100 mm**, **100 × 75 mm**, atau **Lainnya…** untuk mengetik lebar 20–108 mm dan tinggi 20–300 mm. Resi diperkecil agar muat dan diputar bila arahnya berbeda (misalnya resi tegak di label 100 × 75 mm). Ukuran terakhir diingat. Di pratinjau (bisa digulir), atur **Jumlah salinan per halaman** (1–20) dengan tombol −/+ atau ketik angkanya; total lembar tampil di tombol **Cetak**. Salinan tiap halaman keluar berurutan sebelum halaman berikutnya. Resi masuk **Antrean Cetak** di tab Printer seperti label lain, jadi statusnya terlihat dan bisa dibatalkan atau dicetak ulang. Resi tidak dicoba ulang otomatis supaya halaman yang sudah keluar tidak tercetak dobel. Tanda abu-abu muda di resi (misalnya tulisan besar **COD** di belakang alamat) dicetak sebagai pola titik yang cukup tebal agar terlihat jelas. Teks hitam, barcode, dan QR tetap dicetak tegas.
  - Keduanya membuka pratinjau dulu, jadi bisa dibuka walau printer terputus; printer baru dibutuhkan saat menekan **Cetak**.

### Pasang Bingkai Foto
Ikon **Bingkai Foto** di Dasbor memasang bingkai Lithia Autoparts pada foto barang.
1. Pemilih gambar langsung terbuka. Setelah foto dipilih, bingkai langsung terpasang. Foto dipotong otomatis ke area di atas footer, dan rotasi foto kamera (EXIF) diperbaiki.
2. Ketik **Teks footer** (maksimal 60 karakter). Teks tampil di bagian abu-abu bawah bingkai dan pratinjaunya berubah langsung. Teks panjang otomatis dikecilkan dan dibagi menjadi paling banyak 2 baris.
3. Tap **Selesai**, lalu pilih:
   - **Unduh**: gambar JPEG 1254×1254 disimpan ke Galeri (`Pictures/Lithia`). Di Android 9 ke bawah, pilih lokasi simpan sendiri.
   - **Simpan ke Barang** (perlu login POS): cari dan pilih barang, lalu centang **Jadikan gambar utama** bila perlu. Tanpa centang, gambar ditambahkan sebagai foto tambahan.
   - **Ubah Lagi**: kembali mengubah teks atau mengganti gambar.

Bingkai disimpan sebagai `res/drawable-nodpi/frame_lithia_autoparts.png` (greenscreen sudah dihapus). Kalau desain bingkai berubah, ganti `tools/product-frame/frame_source_greenscreen.jpg`, lalu jalankan `python tools/product-frame/chroma_key_frame.py`. Kalau posisi footer abu-abu berubah, sesuaikan juga konstanta di `label/ProductFrameRules.kt`.

### Buat Label
1. Ketik nama barang, atau **cari barang di POS** untuk mengisi form otomatis.
2. **SKU**: kosongkan untuk SKU otomatis, ketik manual, atau tap **Pindai SKU**. Saat mengetik minimal 2 karakter, muncul daftar barang POS yang cocok; pilih salah satu untuk mengisi form otomatis. Hasil pindai yang cocok dengan barang POS langsung mengisi form. Kalau SKU yang diisi sudah ada di Sistem, kartu **SKU sudah ada di Sistem** muncul di bawahnya berisi nama dan foto barang (ketuk foto untuk memperbesar) supaya bisa dicek sebelum mencetak. SKU barcode hanya boleh berisi karakter yang kompatibel dengan Code128.
3. Isi **Modal** (harga beli), **Harga Jual**, **Jumlah Barang**, **Kode Supplier**, dan **Tanggal masuk**.
4. **Kode Harga**: kosongkan agar dibuat otomatis dari harga modal. Yang tercetak adalah kode sandi, bukan angka modal.
5. Pilih **Ukuran label** (50×30, 50×20, 40×30, 30×20 mm) dan **Desain** (Barcode atau QR Code).
6. Isi **Jumlah Label**, yaitu jumlah salinan yang dicetak (bukan stok).
7. Periksa **pratinjau langsung**, lalu:
   - **Cetak**: label langsung masuk antrean.
   - **Perbarui Sistem & cetak**: barang disimpan/diperbarui di POS, stok ditambah, foto diunggah, lalu label dicetak. Stok masuk dicatat atas nama supplier yang dipilih beserta harga belinya, sehingga muncul di riwayat harga supplier tersebut.

### Kamera foto barang
Tombol kamera di Label dan Ubah/Tambah barang membuka kamera bawaan aplikasi (CameraX):
- **Kotak panduan** dengan garis bantu menunjukkan area yang disimpan. Foto barang selalu dipotong persegi, jadi letakkan barang di dalam kotak.
- **Ketuk** barang untuk fokus dan menyesuaikan terang, **cubit** untuk zoom.
- Foto diambil dalam **mode kualitas maksimal** (resolusi tertinggi, JPEG 95%), lalu dipotong persegi 2048 × 2048 px (maks. 10 MiB) sebelum diunggah, cukup tajam untuk di-zoom sampai nomor part terbaca.
- **Mode foto** (Otomatis, HDR, Malam, Standar) muncul kalau HP mendukung *CameraX Extensions* dari pabrikannya (umumnya Samsung, Xiaomi, OPPO/vivo, Pixel kelas menengah ke atas). HDR membuat barang mengkilap/terang-gelap lebih jelas; Malam untuk ruangan redup (tahan HP diam ±2 detik). Pilihan mode dan flash diingat.
- Tombol **flash** (Otomatis → Nyala → Mati) muncul kalau kamera punya flash.
- **Kamera HP** membuka aplikasi kamera bawaan HP bila kamera aplikasi bermasalah. Batal dari sana akan kembali ke kamera aplikasi.

### Edit foto barang
Foto yang sudah ada di Sistem bisa diedit langsung dari aplikasi:
- Dari **Detail** barang: ketuk foto sampai layar penuh, lalu **Edit foto**. Setelah selesai, pilih **Ganti foto lama** atau **Simpan sebagai foto baru**. Perubahan langsung tersimpan di Sistem.
- Dari **Ubah** barang: ketuk ikon **pensil** pada foto (berlaku juga untuk foto baru yang belum disimpan). Hasil edit diberi tanda **Diedit** dan baru diunggah saat tombol simpan ditekan.

Yang bisa diubah: putar 90° ke **Kiri**/**Kanan**, **Cermin**, **Luruskan** (−45° sampai 45°), potong (geser dan cubit foto di dalam kotak; ketuk dua kali untuk mengembalikan zoom), **Terang**, **Kontras**, dan **Warna**. **Atur ulang** mengembalikan foto seperti semula.

Saat mengganti foto, hasil edit diunggah dulu dan foto lama baru dihapus setelah berhasil, jadi foto asli tidak hilang kalau jaringan putus. Status foto utama ikut pindah ke hasil edit. Foto yang bukan foto utama akan pindah ke urutan terakhir, karena Sistem belum punya pengaturan urutan foto.

### Info Barang
- Daftar barang POS dengan filter, pencarian, dan halaman.
- **Detail**: informasi barang dan galeri foto (bisa layar penuh). Di layar penuh, tombol **Jadikan foto utama** langsung mengganti foto utama barang. Harga modal bisa disamarkan.
- **Supplier barang**: satu barang bisa punya beberapa supplier. Tiap supplier menampilkan harga beli terakhir, tanggalnya, dan total barang masuk. Harga terakhir ikut disamarkan bersama harga modal (tombol mata).
  - **Tambah** menautkan supplier lain ke barang. Tombol **✕** melepas supplier; riwayat stok dan harganya tetap tersimpan.
  - Supplier **Utama** ditentukan otomatis oleh Sistem: supplier dengan total barang masuk terbanyak.
  - **Riwayat Harga** menampilkan semua stok masuk barang beserta supplier dan harga satuannya (100 transaksi terbaru). Ketuk baris supplier untuk melihat riwayat supplier itu saja.
- **Tambah stok** (tombol **+**): pilih **Supplier pengirim**. Harga satuan otomatis terisi harga terakhir supplier itu, dan masih bisa diubah. Pilih "Tanpa supplier" bila stok tidak berasal dari supplier.
- **Ubah**: edit data barang, ambil atau hapus foto. Ketuk ikon **bintang** pada foto untuk memilihnya sebagai foto utama; pilihan disimpan bersama tombol simpan.
- **Video barang** (di Ubah/Tambah barang): rekam video dengan kamera atau pilih dari galeri. Maksimal 3 video per barang, masing-masing 30 detik dan 50 MB. Video yang besar atau beresolusi tinggi otomatis dikompres ke 720p sebelum diunggah. Video diunggah saat tombol simpan ditekan, dan bisa diputar dari halaman Detail.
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
- **Satu printer untuk beberapa HP**: printer hanya menerima satu sambungan, jadi HP memakainya bergantian. Saat mencetak, aplikasi menghubungkan printer tersimpan, mencetak, lalu melepasnya **10 detik** setelah label terakhir keluar. Cetakan baru sebelum 10 detik memakai sambungan yang sama.
- Kalau printer sedang dipakai HP lain atau mati, job tetap **Menunggu** dan aplikasi mencoba lagi setiap beberapa detik sampai 3 menit. Setelah itu job tetap di antrean dan dicetak saat Anda mencetak lagi, membuka ulang aplikasi, atau mengetuk **Hubungkan Ulang**. Job yang menunggu bisa dibatalkan.
- Status **Siaga** berarti printer tersimpan dan akan terhubung otomatis saat mencetak. Status **Terhubung** berarti HP ini sedang memegang printer.
- **Cetak ulang** (ikon panah melingkar): muncul pada job yang **Gagal** atau **Dibatalkan**. Job masuk antrean lagi dari awal; printer dihubungkan otomatis. Untuk Resi PDF, file aslinya harus masih ada; bila sudah dihapus atau dipindah, pilih ulang dari **Resi PDF**.
- **Hubungkan Ulang**: untuk mengecek printer atau langsung mencetak job yang tertahan. Sambungan ini juga dilepas setelah 10 detik tidak dipakai.
- Riwayat job cetak hanya menyimpan **50 job terakhir**. Job yang masih menunggu atau sedang dicetak tidak pernah dihapus.

### Log Aktivitas & Riwayat
- **Log Aktivitas**: aksi pengguna di POS (pengguna, aksi, status HTTP).
- **Riwayat**: log job cetak lokal di tablet.

### Tampilan & Bahasa (Pengaturan)
- **Ukuran teks**: Kecil (85%), Normal (100%), Besar (115%), atau Sangat besar (130%). Angka ini dikalikan dengan ukuran teks HP. Tombol yang teksnya panjang otomatis mengecilkan tulisan supaya tetap muat bersama ikonnya.
- **Bahasa**: Bahasa Indonesia (bawaan) atau English. Aplikasi tetap berbahasa Indonesia walaupun bahasa HP English, sampai English dipilih di sini. Notifikasi printer dan pesan error ikut berganti bahasa, termasuk error lama di riwayat cetak.
- Perubahan langsung berlaku: layar dimuat ulang tanpa menutup aplikasi.
- Pesan yang dikirim server Sistem (misalnya alasan data ditolak) tetap tampil dalam bahasa aslinya. Isi label yang dicetak dan format Excel tidak ikut berubah.

---

## 6. API Lokal (Integrasi Sistem Lain)

Aplikasi menjalankan server HTTP (Ktor) di `0.0.0.0:8080`. API ini **tanpa autentikasi**, jadi pakai hanya di jaringan lokal tepercaya.

| Method | Path | Fungsi |
|---|---|---|
| `GET` | `/health` | Cek server: `printerConnected` (hanya `true` selama printer sedang dipegang HP ini), `queueSize`, `uptime` |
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

- File pembaruan disimpan di server POS. Aplikasi mengecek `https://api-ijm.lithiaproject.site/api/app-updates/latest.json` saat dibuka (tanpa login), dan bisa dicek manual lewat **Pengaturan → Pembaruan Aplikasi → Periksa Pembaruan**.
- APK diunduh lalu diverifikasi **ukuran, SHA-256, package ID, versionCode, dan sertifikat penanda tangan** sebelum dipasang.
- Saat pertama kali update, Android meminta izin **Install unknown apps** untuk aplikasi ini.
- Format manifest dan detail rilis: [docs/self-hosted-updates.md](docs/self-hosted-updates.md).

### Menerbitkan versi baru
1. Naikkan `versionCode` (dan `versionName`) di `app/build.gradle.kts`.
2. Cara termudah di Windows: isi catatan rilis di `tools/release/notes.txt` (satu baris per poin), lalu klik dua kali `tools/release/publish-update.cmd`. Atau jalankan dari Git Bash (bukan PowerShell/CMD):
   ```bash
   tools/release/publish-update.sh --notes "Perubahan pertama" --notes "Perubahan kedua"
   ```
   Script ini membuat APK rilis, memeriksa tanda tangan, package, dan versinya, lalu mengunggahnya ke API POS. Server membuat `latest.json` sendiri. Tambahkan `--dry-run` untuk mencoba tanpa mengunggah.
3. Script meminta username dan password **admin POS** (password tidak tampil). Password dan token tidak disimpan ke file mana pun.
   Bila koneksi putus saat mengunggah, script mencoba ulang sampai 5 kali. Log ada di `app/build/update-release/publish.log`.
4. `versionCode` harus lebih tinggi dari rilis terakhir, dan satu `versionCode` hanya bisa diunggah sekali.

### Kunci tanda tangan — wajib dibackup
- APK rilis ditandatangani dengan kunci di `~/.lithia-signing/` (`lithia-label-printer-release.jks` dan `signing.properties`). Kedua file ini **tidak** masuk Git dan **tidak** boleh diunggah ke server.
- Simpan salinannya di tempat aman (misalnya flashdisk terenkripsi dan password manager). **Kalau kunci ini hilang, tablet yang sudah terpasang tidak bisa diperbarui lagi.** Server juga mengunci sertifikat rilis pertama, jadi APK dengan kunci lain selalu ditolak.

### Pindah dari versi lama (sekali saja)
Versi sebelum 1.1.0 ditandatangani kunci debug, sehingga tidak bisa langsung diperbarui ke versi rilis. Di setiap tablet:
1. Catat login POS dan pengaturan, karena data lokal (login, riwayat cetak, log, pairing printer) akan terhapus.
2. Uninstall aplikasi lama.
3. Pasang APK rilis, misalnya dengan membuka `https://api-ijm.lithiaproject.site/api/app-updates/releases/2/app-release.apk` di browser tablet.
4. Login POS dan pair printer lagi. Setelah itu pembaruan berikutnya cukup lewat **Periksa Pembaruan** tanpa kehilangan data.

---

## 🐛 9. Troubleshooting

### Printer tidak muncul / gagal terhubung
| Kemungkinan | Solusi |
|---|---|
| Printer belum di-pair | Pair dulu dari pengaturan Bluetooth Android |
| Izin belum diberi | Settings → Apps → Lithia Label Printer → Permissions → Nearby devices |
| Printer mati atau jauh | Nyalakan printer, jarak < 5 meter |
| Sedang dipakai HP lain | Tunggu giliran; aplikasi mencoba lagi otomatis sampai 3 menit. Semua HP harus memakai versi aplikasi ini, karena versi lama tidak melepas printer |
| Printer sempat mati / terputus | Nyalakan printer, lalu cetak lagi atau tap **Hubungkan Ulang** di tab Printer |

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
| "Server Sistem belum mendukung video barang" | Backend POS belum dipasang endpoint `/api/barang/{id}/videos` |

### Kamera foto barang
| Gejala | Solusi |
|---|---|
| Tombol kamera abu-abu di Label | Aktifkan dulu sakelar kirim ke Sistem (foto hanya dipakai saat barang disimpan ke POS) |
| "Izin kamera ditolak" / rekam video tidak bisa dibuka | Settings → Apps → Lithia Label Printer → Permissions → Camera → Izinkan |
| Pilihan HDR/Malam tidak muncul | HP belum menyediakan CameraX Extensions; foto tetap diambil dengan kualitas maksimal |
| Kamera aplikasi hitam / gagal | Tap **Kamera HP** untuk memakai aplikasi kamera bawaan HP |

### Server lokal tidak bisa diakses
| Kemungkinan | Solusi |
|---|---|
| IP salah | Cek IP tablet di pengaturan WiFi |
| Port salah | Gunakan port **8080** |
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
├── label/                        # Generator label (barcode/QR), peringatan pembeli, resi PDF, SKU, validasi form, bingkai foto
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
