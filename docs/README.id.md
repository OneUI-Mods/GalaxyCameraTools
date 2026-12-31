# Galaxy Camera Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Camera Tools adalah modul Vector eksperimental yang memperluas fitur Samsung Camera, Samsung Capture, Camera Assistant, dan Expert RAW. Setiap fitur dapat diaktifkan atau dinonaktifkan secara terpisah, dan pengaturannya tersinkronisasi antara aplikasi Galaxy Camera Tools dan Camera Assistant.

APK rilis bertanda tangan terbaru tersedia melalui [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).

## Persyaratan

Memerlukan perangkat Galaxy ARM 64-bit (`arm64-v8a`), Android 15 (API 35) atau lebih baru, lingkungan root yang didukung, serta Vector yang mendukung libxposed API 102. Target SDK aplikasi adalah Android 17 (API 37).

- **Android 15 / One UI 7 dan Android 16 / One UI 8**: mendukung optimasi startup dan kontrol suara rana bawaan pada build Samsung Camera yang kompatibel, serta meredam suara paksa saat Samsung Capture merekam atau mengambil tangkapan layar tampilan kamera.
- **Android 17 / One UI 9**: menambahkan peningkatan foto dan video, Expert RAW, Camera Assistant, senter Panel Cepat, serta lensa Camera2 tambahan di aplikasi pihak ketiga.

## Fitur Utama

| Fitur | Perilaku |
| --- | --- |
| Optimasi startup Samsung Camera | Melewati pendaftaran broadcast receiver yang tidak diperlukan saat kamera dibuka |
| Suara rana | Menampilkan sakelar Suara rana bawaan di pengaturan Samsung Camera dan menonaktifkan pemutaran paksa pada build yang didukung. Pada Android 15–17 juga meredam suara paksa Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Pratinjau foto 60 fps | Tetap meminta 60 fps saat zoom pada pratinjau foto yang didukung, termasuk saat peringatan suhu ringan, lalu kembali ke laju standar pada suhu tinggi |
| Pratinjau foto lebih ringan | Menurunkan resolusi pratinjau foto kamera belakang yang didukung tanpa mengubah resolusi foto yang disimpan |
| Tampilkan lensa aktif | Menampilkan lensa fisik yang sedang digunakan di bagian atas pratinjau dengan gaya serasi UI bawaan dalam mode potret dan lanskap |
| Perpindahan lensa mulus | Zoom logaritmik halus secara langsung di mode Foto dan Video, mendukung Super Steady dan kunci horizon |
| Jangan pernah gunakan telefoto 3× | Memerlukan modul pendamping HAL untuk KernelSU / APatch / Magisk (instalasi dan pembaruan otomatis dari aplikasi). Pada 3× memakai crop dari lensa utama; lensa 5× tetap tersedia. Jika mati, perilaku HAL 100% bawaan |
| Mode Makro | Menambahkan mode Makro bawaan ke Samsung Camera (memerlukan pendamping HAL v0.2.45 atau lebih baru), terkunci di ultrawide 0.6× dengan laser AF dan zoom hingga 15× beserta pintasan 0.6 / 1 / 2 / 3 / 5 / 10 / 15× |
| 120 fps di video normal | Menambahkan opsi perekaman belakang FHD dan UHD 120 fps yang didukung ke mode Video normal |
| Lampu ultrawide | Menggunakan flash dan lampu video bawaan pada lensa ultrawide belakang |
| Kunci fokus saat flash | Mempertahankan fokus sebelum kilat menyala lalu mengembalikan AF setelah pemotretan atau pembatalan |
| Senter Panel Cepat | Mengontrol senter saat kamera belakang digunakan untuk foto atau video normal |
| Perpindahan lensa Expert RAW | Transisi zoom dan fade halus ke pratinjau lensa baru |
| Camera2 aplikasi pihak ketiga | Memilih lensa belakang tambahan di aplikasi kamera yang mendukung |

## Pemasangan dan Penggunaan

1. Pasang APK rilis bertanda tangan dari [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).
2. Aktifkan Galaxy Camera Tools di Vector dan pilih cakupan aplikasi target pada tabel di bawah sesuai fitur yang diinginkan.
3. Setelah pemasangan atau pembaruan APK, hentikan paksa lalu buka kembali aplikasi target. Jika SystemUI dipilih, muat ulang SystemUI (dapat menggunakan [Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload)).
4. Aktifkan fitur yang diperlukan di Galaxy Camera Tools atau Camera Assistant. Pada pemasangan baru, semua sakelar fitur kamera dalam keadaan mati.

| Fitur | Cakupan Vector |
| --- | --- |
| Optimasi startup, suara rana, foto, video, indikator lensa, lewati 3×, Mode Makro, lampu ultrawide, kunci fokus | Samsung Camera |
| Meredam suara paksa rekaman layar dan tangkapan layar kamera | Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Pengaturan tambahan di Camera Assistant | Camera Assistant |
| Transisi lensa RAW | Expert RAW |
| Senter Panel Cepat | Samsung Camera dan SystemUI |
| Lensa tambahan di aplikasi pihak ketiga | Tambahkan masing-masing aplikasi kamera |

### Menggunakan Lewati Telefoto 3× dan Mode Makro

Pengaturan muncul jika Camera2 mendeteksi lensa lebar dan telefoto sekitar 3× pada kamera belakang yang sama. Makro juga memerlukan lensa ultralebar. Pustaka CamX SAT dan MCX diperiksa saat pemasangan dan saat perangkat dinyalakan. Patch saat ini memerlukan empat kamera dengan dua lensa telefoto. HAL yang tidak kompatibel tetap berfungsi seperti semula.

1. Di bagian atas tab **Kamera**, ketuk pasang (atau perbarui) pada kartu **modul pendamping HAL** dan berikan akses root. File ZIP mandiri juga dapat dipasang melalui KernelSU, APatch, atau Magisk.
2. Lakukan **mulai ulang perangkat normal** setelah pemasangan pertama dan setiap pembaruan pendamping. Setelah aktif, soft reboot juga didukung.
3. Saat kartu berstatus aktif, nyalakan **Jangan pernah gunakan telefoto 3×** atau **Mode Makro** lalu buka kembali Samsung Camera.

Galaxy Camera Tools akan memperbarui pendamping secara otomatis saat dibuka jika versi bawaan lebih baru. Mode Makro memerlukan pendamping v0.2.45 atau lebih baru diikuti mulai ulang normal.

### Tampilan, Tema, dan Pengaturan

Pada Android 17 tersedia empat tab (**Kamera**, **Expert RAW**, **Camera2**, dan **Status & info**); pada Android 15 dan 16 hanya Kamera dan Status & info. Aplikasi menggunakan Material 3 (terang/gelap) dengan dukungan **Material You** (warna dinamis sesuai wallpaper).

- **Suara rana** dikontrol dari pengaturan Samsung Camera setelah membuka batasannya di tab Kamera.
- **Perpindahan lensa mulus** dapat diatur terpisah untuk Samsung Camera dan Expert RAW, serta tetap bekerja meski pratinjau 60 fps nonaktif.
- **Lensa Camera2 tambahan** memerlukan izin kamera dan pemilih lensa di aplikasi target.
- Inisialisasi hook berbasis pengaturan atau hasil analisis menunggu **buka kunci pertama setelah boot** melalui notifikasi sistem tanpa polling atau layanan latar belakang baru.

## Bahasa yang Didukung

Aplikasi mendukung 10 bahasa berikut secara penuh. Pada Android 13 ke atas, Anda dapat memilih bahasa aplikasi secara terpisah melalui pengaturan bahasa per aplikasi Android (**Pengaturan → Aplikasi → Galaxy Camera Tools → Bahasa**).

- Inggris (`en`)
- Jepang (`ja`)
- Korea (`ko`)
- Tionghoa Sederhana (`zh-CN`)
- Tionghoa Tradisional (`zh-TW`)
- Rusia (`ru`)
- Portugis (Brasil) (`pt-BR`)
- Indonesia (`id`)
- Turki (`tr`)
- Spanyol (`es`)

## Kompatibilitas Setelah Pembaruan

Setelah memperbarui aplikasi target, buka Galaxy Camera Tools terlebih dahulu hingga persiapan selesai, lalu buka kembali aplikasi target. Modul menggunakan DexKit 2.3.1 untuk mencocokkan kelas, metode, dan bidang secara dinamis tanpa daftar nomor build tetap, dengan cache lintas generasi. Fitur yang tidak dapat dicocokkan secara unik akan dilewati dengan aman.

## Batasan dan Pemeriksaan

- 120 fps hanya berlaku untuk konfigurasi belakang FHD/UHD 16:9 yang didukung (tidak untuk 8K, HD, kamera depan, atau rasio aspek khusus).
- Pratinjau foto 60 fps bergantung pada ukuran gambar, pencahayaan, suhu, dan pemrosesan kamera; perlindungan suhu bawaan Samsung tetap aktif.
- **Pratinjau foto lebih ringan** hanya menurunkan resolusi pratinjau tanpa mengurangi resolusi foto tersimpan.
- Senter Panel Cepat otomatis padam saat keluar dari kamera; perlindungan suhu dan baterai bawaan tetap terjaga.
- Lakukan pengujian rekaman singkat sebelum momen penting untuk memastikan video, audio, dan fitur berjalan baik.

## Menonaktifkan dan Pemulihan

Matikan sakelar fitur lalu buka kembali aplikasi target untuk menonaktifkannya, atau nonaktifkan modul di Vector dan muat ulang proses target.

Perlindungan crash (**CrashGuard**) menangguhkan modifikasi pada sebuah aplikasi setelah tiga crash terkonfirmasi dalam dua menit setelah operasi modul (restart normal dan ANR latar belakang diabaikan). Perlindungan otomatis direset saat versi modul atau aplikasi berubah, atau secara manual dari **Status & info**.

## Pengembangan dan Lisensi

APK rilis hanya menyertakan `arm64-v8a` dan 10 bahasa di atas, menggunakan R8 untuk memperkecil kode dan sumber daya, membuang metadata yang tidak diperlukan, serta ditandatangani dengan V2/V3. Modul segera melepaskan diri dari proses pembantu di luar cakupannya.

Lihat [panduan pengembang](development.md) dan [lingkungan build](build-environment.md). Laporkan kendala di [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) disertai model perangkat, versi OS dan aplikasi target, serta langkah reproduksi.

Aplikasi ini dirilis di bawah [MIT License](../LICENSE). Buka **Lisensi sumber terbuka** di Status & info untuk mencari dan menyalin teks lisensi layar penuh. Biner, gambar, dan kode Samsung tidak disertakan.

[Katalog aplikasi OneUI Mods](https://github.com/OneUI-Mods)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
