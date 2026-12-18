# Jam Masjid — Google TV + Remote HP

Dua aplikasi Android:

| Modul | Fungsi |
|---|---|
| `tv/` | **Jam Masjid TV**: layar jam masjid di Google TV / Android TV. Semua data (pengaturan, jadwal, foto, video, template) tersimpan **lokal di TV** dan tetap jalan tanpa internet & tanpa HP. |
| `mobile/` | **Jam Masjid Remote**: aplikasi HP pengurus untuk mengatur TV lewat **Wi-Fi Direct**, tanpa router, access point, atau internet. |

## Fitur

**TV**
- Jam besar, tanggal Masehi & Hijriah (Hijriah berganti setelah Maghrib, bisa dikoreksi).
- Jadwal Imsak, Subuh, Syuruq, Dhuha, Dzuhur/Jumat, Ashar, Maghrib, Isya, **dihitung sendiri di TV** (kriteria Kemenag: Subuh 20°, Isya 18°, ihtiyat 2 menit), plus koreksi menit per waktu.
- Hitung mundur ke sholat berikutnya, layar **adzan → iqamah → sholat (redup)**, mode Jumat (khutbah).
- Bunyi beep saat adzan dan saat iqamah dimulai.
- Slideshow foto & video dalam bingkai 16:9 (video: transisi lembut, foto: animasi acak), daftar teks berjalan, logo masjid.
- **Template HTML/CSS/JS yang bisa diganti dari HP** (upload file .zip). Jika template rusak, TV otomatis kembali ke template bawaan.
- Server lokal di port 8787 dengan token keamanan (dari QR).
- Terbuka otomatis saat TV menyala, layar tidak mati, tombol Back diabaikan (mode kiosk).

**HP**
- Pindai QR di TV → tersambung otomatis lewat Wi-Fi Direct (data seluler HP tetap aktif).
- Alternatif: mode "Wi-Fi yang sama" jika masjid punya Wi-Fi.
- Atur identitas masjid, lokasi (bisa pakai GPS HP), metode, koreksi, durasi iqamah/adzan/sholat, daftar teks berjalan, logo masjid. Media dicek rasio 16:9 sebelum dikirim.
- Upload foto/video (per potongan 1 MB, **bisa dilanjutkan** jika terputus), urutkan, aktif/nonaktifkan, hapus.
- Upload, aktifkan, dan hapus template.
- Samakan jam TV dengan HP, tes tampilan adzan/iqamah (75 detik), lihat jadwal hari ini.

## Build APK (lewat GitHub, tanpa install Android Studio)

1. Buat repository baru di GitHub, lalu upload seluruh isi folder ini.
2. Buka tab **Actions** → workflow **Build APK** berjalan otomatis (atau tekan *Run workflow*).
3. Setelah selesai (±5–8 menit), unduh artifact **JamMasjid-APK** berisi:
   - `JamMasjid-TV.apk`: pasang di Google TV
   - `JamMasjid-Remote-HP.apk`: pasang di HP Android
   - `template-contoh-klasik.zip`: contoh template untuk dicoba upload dari HP
   - `template-default-sumber.zip`: sumber template bawaan sebagai bahan modifikasi

Build lokal: buka di Android Studio, lalu Run modul `tv` atau `mobile`.

## Memasang di Google TV

1. Di TV: **Settings → System → About → Android TV OS build**, tekan OK 7 kali untuk mengaktifkan Developer options.
2. Aktifkan **USB debugging** / izinkan **Install unknown apps** untuk aplikasi pengirim file (mis. "Send Files to TV" atau "Downloader").
3. Pasang `JamMasjid-TV.apk`, buka, lalu **izinkan "Perangkat sekitar"/"Lokasi"** (dibutuhkan Android untuk Wi-Fi Direct).
4. **Wi-Fi TV harus ON** (tidak perlu tersambung ke jaringan mana pun).

Agar terbuka otomatis setelah TV menyala, sebagian TV membatasi aplikasi pihak ketiga. Jika tidak terbuka otomatis, jalankan sekali via ADB:

```
adb shell appops set id.jammasjid.tv SYSTEM_ALERT_WINDOW allow
```

## Pertama kali dipakai

1. Buka **Jam Masjid TV**. Layar QR muncul (tekan **OK** di remote untuk tampil/sembunyi).
2. Di HP, buka **Jam Masjid Remote** → **Pindai QR dari TV** → setujui dialog koneksi Wi-Fi.
3. Tab **Jadwal** → *Pakai lokasi HP saat ini* → isi nama masjid → **Simpan ke TV**.
4. Tab **Alat** → **Samakan jam TV dengan HP**.
5. Tab **Media** → tambah poster/video. Tab **Template** → upload `.zip` jika ingin ganti tampilan.

> Cocokkan jadwal dengan jadwal resmi Kemenag di kota Anda pada hari pertama. Jika ada selisih 1–2 menit, isi **Koreksi Jadwal** di tab Jadwal.

## Membuat template sendiri

Lihat **[docs/TEMPLATE_API.md](docs/TEMPLATE_API.md)**. Ringkasnya: zip berisi `manifest.json` + `index.html`, lalu template menerima data lewat `window.jmUpdate(state)` setiap detik.

## Reset pairing

Jika HP pengurus hilang: di TV buka **Settings → Apps → Jam Masjid TV → Clear data**. Token, nama jaringan, dan password baru akan dibuat (media & pengaturan ikut terhapus).

## Catatan teknis

- TV = Wi-Fi Direct Group Owner, alamat tetap `192.168.49.1`, server HTTP port `8787`.
- Penyimpanan: `filesDir/settings.json`, `media.json`, `media/`, `templates/<id>/`, `uploads/`.
- Template dimuat via `WebViewAssetLoader` (`https://appassets.androidplatform.net/template/...`), media di `/media/...`. Semua akses ke internet dari template diblokir.
- Minimal Android 10 (API 29) untuk TV dan HP.
- Video sebaiknya MP4 H.264 720p/1080p agar ringan di TV box.
