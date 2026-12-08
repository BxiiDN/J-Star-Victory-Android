# Panduan folder game dan launcher

## 1. Folder game di tablet

Salin isi disc J-Stars Victory VS+ **milik Anda** (hasil dump dari disc Anda sendiri) ke penyimpanan internal:

```
/storage/emulated/0/J-StarVic/
  PS3_DISC.SFB                (opsional)
  PS3_GAME/
    PARAM.SFO                 wajib: identitas edisi
    ICON0.PNG, PIC1.PNG       dipakai sebagai sampul di launcher
    USRDIR/
      EBOOT.BIN               wajib: dicek hash-nya (disc 1.00)
      EBOOT.elf               opsional: hasil dekripsi Anda (bisa ikut di paket modul)
      … data game …
```

Folder disc juga boleh berada satu atau dua tingkat di bawah folder yang dipilih (mis. `J-StarVic/BLUS31519/PS3_GAME`).

## 2. Edisi yang dikenali

| TITLE_ID | Edisi | Status |
|---|---|---|
| BLUS31519 | J-Stars Victory VS+ (US) | didukung (EBOOT 1.00) |
| BLES02136 | J-Stars Victory VS+ (EU) | didukung (EBOOT 1.00) |
| BLJS10250 | J-Stars Victory VS (Jepang, edisi asli) | dikenali, **tidak didukung** |

Edisi dibaca dari `PARAM.SFO` lalu dicocokkan dengan SHA-256 `EBOOT.BIN`. Kalau edisi atau EBOOT tidak dikenal,
launcher menolak dan menyebut alasannya. Launcher tidak pernah diam-diam memakai edisi atau platform lain.
(BLJS10250 dimasukkan sebagai nama yang dikenal agar pesan errornya jelas. Patch port hanya cocok dengan alamat
program VS+ 1.00.)

## 3. Memilih folder

1. Buka launcher, pilih **File game → Pilih folder game**. Pemilih Android dibuka di `J-StarVic` bila folder itu ada.
2. Tekan **Gunakan folder ini**. Izin baca disimpan permanen, jadi tidak perlu memilih lagi setelah restart.
3. Launcher memindai otomatis setiap kali dibuka. Tombol **Pindai ulang** tersedia di Beranda dan File game.

Hasil pemindaian:
- edisi, region, versi, dan cocok tidaknya hash `EBOOT.BIN`
- jumlah dan ukuran file `USRDIR`, serta file berukuran 0
- **perbedaan dengan pemindaian terakhir yang baik**: file yang hilang (gagal) dan file yang ukurannya berubah (peringatan)
- `EBOOT.elf` (bila ada): dikenali atau tidak

## 4. Yang dibuat launcher (terpisah dari folder game)

File game tidak pernah ditulis, diubah, atau disalin. Semua hasil persiapan ada di penyimpanan privat aplikasi:

| Lokasi (privat) | Isi |
|---|---|
| `files/shadow/` | mirror folder game: direktori asli + **file sparse** dengan ukuran asli tanpa data (≈0 byte di disk) |
| `files/scan/` | hasil pemindaian dan inventori (nama, ukuran, id dokumen SAF) |
| `files/modules/<TITLE_ID>/` | modul game yang diimpor (+ `EBOOT.elf` bila ikut di paket) |
| `files/profiles/<profil>/dev_hdd0/…/savedata/` | save game per profil |
| `files/backups/` | cadangan save (.zip) |
| `files/drivers/` | paket driver GPU yang diimpor + hasil uji |
| `files/port_art/` | gambar menu/logo milik port (dari APK, bukan aset game) |
| `shadercache/` | pipeline cache Vulkan dan cache SPIR-V |
| `files/logs/` | log setiap sesi game |

Saat game membuka sebuah file, host native memberinya descriptor hanya-baca dari file asli lewat Storage Access
Framework. Mirror hanya menjaga `stat`/`opendir` tetap bekerja.

## 5. Bermain

**Beranda** menampilkan kesiapan (file game, modul, driver, profil save). Tombol **Main** atau **Lanjutkan** aktif bila
file game dan modul cocok. Kalau ada yang kurang, launcher menyebutnya satu per satu. "Lanjutkan" membuka game dengan
profil save aktif; game memuat save-nya sendiri dari menu (tidak ada save state).

Selama bermain, tombol ☰ di pojok membuka menu cepat: lanjut, info performa, sembunyikan/tampilkan kontrol sentuh,
batas FPS, filter pembesaran, FXAA (berlaku langsung, hanya untuk sesi itu), dan keluar. VSync dan opsi lain diatur
di launcher dan berlaku saat game dimulai. Tata letak sentuh diedit di launcher (Kontrol).
