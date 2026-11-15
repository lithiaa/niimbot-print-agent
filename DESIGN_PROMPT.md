# 🎨 Lithia Label Printer — UI Redesign Prompt & Feature Specifications

Dokumen ini berisi spesifikasi fitur dan panduan desain (*UI Redesign Specification*) untuk aplikasi **Lithia Label Printer**. Dokumen ini bisa langsung dipakai sebagai **Prompt Master** untuk membuat desain UI/UX baru (Figma, Stitch, v0.dev, atau AI UI generator lain).

---

## 📌 1. Gambaran Umum Aplikasi

**Lithia Label Printer** adalah aplikasi Android pendamping **Lithia POS** untuk tablet toko. Fungsinya:
- Mencetak **label barang** (Barcode Code128 / QR Code) ke printer thermal **XPrinter** lewat **Bluetooth Classic + TSPL** (203/300 DPI).
- Mengelola **barang, stok, foto, dan pesanan supplier** di Lithia POS.
- Menyediakan **server HTTP lokal** (`POST /print`) agar sistem lain bisa mengirim job cetak.

### 🎯 Visi Desain
- **Estetika**: modern, bersih, bergaya *retail back-office companion*.
- **Status warna**: Hijau = terhubung/aman, Kuning = menghubungkan/stok menipis, Merah = terputus/error/stok habis.
- **Elemen UI**: Material 3 cards, chip status, pratinjau label yang menonjol, dan bottom navigation.
- **UX**: input cepat untuk staf gudang (pindai SKU, isi otomatis dari POS, satu tombol "Perbarui Sistem & cetak").

---

## 📱 2. Struktur Navigasi

Bottom navigation dengan 5 tab:
1. **Dasbor**
2. **Printer**
3. **Buat Label**
4. **Info Barang**
5. **Pengaturan**

Layar sekunder: **Pesanan Supplier** (daftar + form edit), **Log Aktivitas**, **Riwayat cetak**, **Detail Barang**, **Ubah Barang**, **Foto layar penuh**.

---

## 🛠️ 3. Rincian Fitur per Layar

### 📊 Dasbor
- Header dengan logo Lithia.
- **Statistik Barang POS** (4 kartu): Total barang (produk aktif), Total stok (unit tersedia), Stok menipis (perlu diperiksa), Stok habis (perlu ditambah). Ada keterangan "Diperbarui pukul HH:MM" dan tombol coba lagi.
- **Daftar barang stok menipis** dan **stok habis**: nama, SKU, stok vs minimum, dan tautan "Buka daftar lengkap di Info Barang".
- Pintasan: **Pesanan Supplier**, **Log Aktivitas**.

### 🖨️ Printer
- **Kartu Status Printer**: nama, alamat MAC, model, status (Terhubung / Menghubungkan / Terputus).
- Pilih printer dari daftar perangkat yang sudah di-pair. Tombol hubungkan dan lepas.
- Pilih **resolusi XPrinter: 203 / 300 DPI**.
- Tombol **Uji cetak**, **Peringatan** (pratinjau dan cetak label peringatan unboxing & review Shopee 50×30 mm), dan **Cetak resi PDF**.
- **Antrean Cetak**: job card dengan nama barang, ukuran label, jumlah, dan status.

### 🏷️ Buat Label
- Pencarian **barang Sistem (POS)** untuk mengisi form otomatis.
- Field: Nama barang, SKU (+ tombol **Pindai SKU**, kosong = otomatis), Modal, Kode Harga (kosong = otomatis), Harga Jual, Jumlah Barang, Kode Supplier (pilih dari POS), Tanggal masuk, Jumlah Label (salinan).
- Pilihan **Ukuran label**: 50×30, 50×20, 40×30, 30×20 mm. Pilihan **Desain**: Barcode / QR Code.
- **Pratinjau label langsung** yang diperbarui setiap kali form diketik.
- Aksi: **Cetak** dan **Perbarui Sistem & cetak**. Dialog validasi "Form belum lengkap".

### 📦 Info Barang
- Daftar barang dengan pencarian, filter, dan halaman ("Barang 1–20 dari N").
- Item card: nama, SKU, stok, harga jual, thumbnail foto. Aksi: Detail, Ubah, Cetak label.
- **Detail Barang**: galeri foto (bisa layar penuh), informasi harga (modal bisa disamarkan `••••`).
- **Ubah Barang**: form edit dan kelola foto (kamera, hapus).
- Menu **Excel**: Unduh template, Ekspor, Impor (.xlsx).

### 🚚 Pesanan Supplier
- Daftar pesanan dengan pencarian. Item berisi nama barang, jumlah, dan chip status (`pending`, `dipesan`, `diterima`, `dibatalkan`).
- Form tambah/ubah layar penuh: nama barang, jumlah barang, status.

### ⚙️ Pengaturan
- **Lithia POS**: status login, tombol Login / Logout, uji koneksi, tautan Log Aktivitas.
- **Konfigurasi Server**: port (default 8080).
- **Pembaruan Aplikasi**: versi terpasang, tombol Periksa Pembaruan, dialog unduh dan pasang.

---

## 🎨 4. Prompt Generator UI

> **Bisa langsung disalin ke AI tool (Stitch / v0.dev / Figma prompt generator):**

```text
Design a modern, clean Android tablet app called "Lithia Label Printer" — a retail back-office
companion for the Lithia POS system that prints product labels on a Bluetooth XPrinter
thermal printer (TSPL, 203/300 DPI) and manages products, stock and supplier orders.
UI language: Indonesian.

Visual style:
- Material 3, light & dark mode, clean typography (Inter), rounded cards, clear status chips.
- Palette: Deep Navy (#0F172A), Indigo (#4F46E5), Emerald for connected/healthy (#10B981),
  Amber for low stock/warnings (#F59E0B), Rose for out of stock/errors (#F43F5E).

Bottom navigation with 5 tabs: Dasbor, Printer, Buat Label, Info Barang, Pengaturan.

1. Dasbor: four stat cards (Total barang, Total stok, Stok menipis, Stok habis) with
   "updated at" time; two lists of low-stock and out-of-stock items (name, SKU, stock vs
   minimum); shortcuts to Pesanan Supplier and Log Aktivitas.
2. Printer: printer status card (name, MAC, model, connected badge), paired-device picker,
   203/300 DPI selector, buttons Uji cetak / Peringatan / Cetak resi PDF, print queue list.
3. Buat Label: product search from POS, form (Nama, SKU with scan button, Modal, Kode Harga,
   Harga Jual, Jumlah Barang, Kode Supplier, Tanggal masuk, Jumlah Label), label size chips
   (50×30, 50×20, 40×30, 30×20 mm), design toggle (Barcode / QR Code), a large live label
   preview, primary button "Perbarui Sistem & cetak" and secondary "Cetak".
4. Info Barang: searchable, filterable, paginated product list with photo thumbnails;
   product detail with photo gallery; edit form with camera photo management;
   Excel menu (template, export, import).
5. Pengaturan: Lithia POS login card, server port, app update card with current version and "Periksa Pembaruan".

Secondary screen: Pesanan Supplier — list with status chips (pending, dipesan, diterima,
dibatalkan) and a full-screen add/edit form.

Make it fast to use for warehouse staff on a tablet: large touch targets, clear hierarchy,
at-a-glance printer and stock status.
```

---
*Dokumen ini dipakai untuk pengembangan dan perancangan ulang antarmuka Lithia Label Printer.*
