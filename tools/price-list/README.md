# Price list supplier

`build_price_list.py` menyatukan price list supplier menjadi satu CSV untuk diimpor ke Sistem (lihat docstring skrip untuk cara pakai).

Hasil saat ini di `output/` (dibuat 4 Des 2026):

| Sumber | File asli | Item |
|---|---|---|
| `FUSO_2026` | Price_List_Update.xlsx, kolom "New PL 2026" | 10.889 |
| `MMKSI_2026_05` | MMKSI All New Price List May 2026 | 3.636 |
| `WTB_2026_04` | PL WTB 2604 (PDF), naik per 1 April 2026 | 874 |

Tidak dipakai karena isinya sudah tercakup di Price_List_Update.xlsx: *Retail Price as of Jan26 for Dealer* dan *Detail item Price Adjustment Nov 2025*.

Catatan data: 2 item Fuso (ME306304M1, KM005009M2) tidak punya harga dan dilewati. Beberapa part Fuso harganya berbeda antar file supplier (misalnya ML337837 Rp80.000 vs Rp9.000) — yang dipakai adalah kolom New PL 2026.

Untuk price list baru: jalankan ulang skrip (atau sesuaikan pembacanya bila format file berubah), lalu impor per sumber lewat `POST /api/price-lists/import` di Sistem.
