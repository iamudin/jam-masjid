# Panduan Membuat Template Jam Masjid (HTML)

Template adalah halaman web (HTML + CSS + JS) yang ditampilkan TV layar penuh.
Aplikasi TV mengurus semua logika: jam, perhitungan jadwal, adzan, iqamah, media.
Template **hanya menampilkan** data yang dikirim aplikasi.

## 1. Struktur file `.zip`

```
template-saya.zip
├── manifest.json      (wajib)
├── index.html         (wajib, halaman utama)
├── style.css          (opsional)
├── app.js             (opsional)
├── preview.png        (opsional, gambar contoh)
└── assets/            (opsional: gambar, font .woff2/.ttf, ornamen)
```

Isi zip boleh langsung file-file di atas, atau dibungkus dalam satu folder.

### manifest.json

```json
{
  "id": "hijau-modern",
  "name": "Hijau Modern",
  "version": "1.0.0",
  "author": "Nama Pembuat",
  "description": "Keterangan singkat"
}
```

- `id`: huruf kecil, angka, `-` atau `_` (maks 40 karakter). Upload ulang dengan `id` yang sama akan **memperbarui** template itu.
- `id` `default` tidak boleh dipakai (milik template bawaan).

## 2. Aturan penting

1. **Tanpa internet.** Semua permintaan ke luar (CDN, Google Fonts, API) diblokir. Simpan semua font, gambar, dan library di dalam zip, lalu pakai path relatif (`assets/bg.jpg`).
2. **Ukuran layar** 16:9 (umumnya 1920×1080). Gunakan satuan `vw`/`vh` agar pas di semua TV.
3. **Wajib memanggil `JamMasjidNative.ready()`** setelah halaman siap. Jika tidak dipanggil dalam 20 detik, TV menganggap template rusak dan kembali ke template bawaan.
4. Ukuran total maksimal 300 MB.

## 3. Menerima data

Aplikasi TV memanggil fungsi global `window.jmUpdate(state)` **setiap detik**.
Data juga bisa diambil kapan saja dengan `JSON.parse(JamMasjidNative.getState())`.

Pola minimal:

```html
<div id="jam"></div>
<script>
  window.jmUpdate = function (s) {
    document.getElementById('jam').textContent = s.clock;
  };
  try {
    window.jmUpdate(JSON.parse(JamMasjidNative.getState()));
    JamMasjidNative.ready();
  } catch (e) {}
</script>
```

Fungsi lain: `JamMasjidNative.log("pesan")` untuk debug (muncul di logcat dengan tag `JamMasjidTV`).

## 4. Isi `state`

```json
{
  "api": 1,
  "version": 1734500000000,
  "now": 1734500000000,
  "tzOffsetMinutes": 420,
  "clock": "13:42:05",
  "date": {
    "masehi": "Jumat, 18 Desember 2026",
    "hijri": "28 Jumadil Akhir 1448 H",
    "dayOfWeek": 5,
    "isFriday": true
  },
  "masjid": { "name": "Masjid Al-Ikhlas", "address": "Jl. Contoh No. 1", "logo": "/logo/logo-1734500000000.png" },
  "runningTexts": ["Selamat datang ...", "Mohon matikan HP ..."],
  "runningText": "Selamat datang ...   •   Mohon matikan HP ...",
  "prayers": [
    { "key": "imsak",   "name": "Imsak",   "time": "03:54", "epoch": 0, "wajib": false },
    { "key": "subuh",   "name": "Subuh",   "time": "04:04", "epoch": 0, "wajib": true },
    { "key": "syuruq",  "name": "Syuruq",  "time": "05:23", "epoch": 0, "wajib": false },
    { "key": "dhuha",   "name": "Dhuha",   "time": "05:47", "epoch": 0, "wajib": false },
    { "key": "dzuhur",  "name": "Jumat",   "time": "11:48", "epoch": 0, "wajib": true },
    { "key": "ashar",   "name": "Ashar",   "time": "15:14", "epoch": 0, "wajib": true },
    { "key": "maghrib", "name": "Maghrib", "time": "18:04", "epoch": 0, "wajib": true },
    { "key": "isya",    "name": "Isya",    "time": "19:19", "epoch": 0, "wajib": true }
  ],
  "next": { "key": "ashar", "name": "Ashar", "time": "15:14", "epoch": 0, "remainingSec": 5515 },
  "phase": {
    "mode": "normal",
    "prayerKey": "ashar",
    "prayerName": "Ashar",
    "isJumat": false,
    "remainingSec": 0
  },
  "media": [
    { "id": "a1b2c3", "url": "/media/a1b2c3.jpg", "type": "image", "name": "poster.jpg", "durationSec": 0 },
    { "id": "d4e5f6", "url": "/media/d4e5f6.mp4", "type": "video", "name": "kajian.mp4", "durationSec": 0 }
  ],
  "settings": { "slideDurationSec": 10, "videoSound": false }
}
```

| Field | Keterangan |
|---|---|
| `clock` | Jam TV (sudah dikoreksi sinkronisasi dari HP), format `HH:mm:ss` |
| `prayers[].name` | Pada hari Jumat, `dzuhur` bernama **Jumat** |
| `next` | Sholat wajib berikutnya + sisa detik |
| `phase.mode` | `normal`, `adzan`, `iqamah`, atau `sholat` |
| `phase.remainingSec` | Sisa detik fase saat ini (untuk hitung mundur adzan/iqamah) |
| `phase.isJumat` | `true` saat waktu Jumat (tanpa iqamah, fase `sholat` = khutbah + sholat) |
| `media[].durationSec` | `0` = pakai `settings.slideDurationSec` (gambar) atau sampai video selesai |
| `masjid.logo` | URL logo masjid, atau `""` jika belum di-upload. Tampilkan di kiri nama & alamat hanya jika tidak kosong |
| `runningTexts` | Daftar teks berjalan (urut sesuai aplikasi HP). Tampilkan berurutan dengan pemisah |
| `runningText` | Semua `runningTexts` digabung jadi 1 baris (untuk template lama) |
| `version` | Berubah setiap pengaturan atau media diubah dari HP |

Media diakses dengan URL seperti `/media/xxxx.jpg`, langsung pakai di `<img src>` atau `<video src>`.

**Semua media berasio 16:9.** HP dan TV menolak foto / video dengan rasio lain (toleransi 2%).
Buat bingkai media 16:9 juga (`aspect-ratio: 16 / 9`) agar media mengisi penuh tanpa garis hitam.

**Transisi** yang dipakai template bawaan: video berganti dengan crossfade lembut (±1,6 detik),
foto berganti dengan animasi acak (geser, zoom, flip, blur, wipe, lingkaran, dsb.). Template lain bebas
membuat transisi sendiri, lihat `nextSlide()` di `tv/src/main/assets/templates/default/app.js`.

## 5. Tips

- Fase `adzan` → `iqamah` → `sholat` → `normal` diatur oleh durasi di aplikasi HP (Pengaturan).
- Gunakan **Tes Adzan** di menu Alat pada HP untuk melihat semua fase dalam 75 detik.
- Untuk mencoba template di browser komputer, buat variabel `window.JM_DEMO_STATE` berisi contoh di atas (`JamMasjidNative` tidak ada di browser biasa).
- Lihat contoh lengkap di `tv/src/main/assets/templates/default/` dan `templates/contoh-klasik/`.
