# JSX Port — J-Stars Victory VS+ untuk Android ARM64 (Xiaomi Pad 6)

Port native Android untuk **J-Stars Victory VS+ (PS3, disc US BLUS31519 / EU BLES02136, EBOOT 1.00)** dibangun di atas
[jsp-vs-ex](https://github.com/Tsamiuy/jsp-vs-ex) dan ps3recomp, ditambah launcher Android.

**Cara kerjanya:** kode PPU dan SPU dari EBOOT milik Anda direkompilasi statis menjadi kode ARM64 di PC, sebelum game
dijalankan. Hasilnya adalah *modul game* (`libjsx_game_<TITLE_ID>.so`) yang dimuat launcher sebagai library native.
Tidak ada emulator, interpreter, JIT, Wine, Box64, FEX, QEMU, VM, atau streaming di perangkat. Rinciannya ada di
[docs/AUDIT_PPU_SPU.md](docs/AUDIT_PPU_SPU.md).

> **Status jujur.** APK launcher, library host, jalur Vulkan Android, dan runtime ARM64 sudah dibangun dan diuji
> sejauh bisa diuji tanpa data game dan tanpa tablet. **Game belum pernah terbukti berjalan di Android**, karena
> pengembangan ini tidak punya EBOOT/disc maupun perangkat. Launcher yang bisa dibuka **bukan** bukti port berhasil.
> Lihat [docs/STATUS.md](docs/STATUS.md) untuk apa yang terbukti, apa yang belum, dan apa yang menghalanginya.

## Isi repositori

| Path | Isi |
|---|---|
| `android/` | Launcher (Kotlin, widget framework saja), `GameActivity` (proses `:game`), `ProbeActivity` (proses `:probe`) |
| `android/patches/` | Patch Android ARM64 untuk toolkit ps3recomp dan glue jsp-vs-ex (diterapkan oleh `tools/prepare_sources.py`) |
| `native/host/` | `libjsxhost.so`: JNI, jendela/surface, input, VFS lewat SAF, pemuat driver (libadrenotools), uji & benchmark Vulkan |
| `native/module/` | Glue modul game: entry point, open/fopen lewat SAF, dispatcher SPU AOT-only |
| `native/compat/` | `ucontext` AArch64 (cellFiber), shim Win32/GDI minimal untuk glue jsp |
| `tools/module/build_game_module.py` | Membangun modul game dari EBOOT Anda (di PC) |
| `tools/build_apk.sh` | Membangun APK |
| `tools/ci/` | Uji runtime ARM64, link-check modul, harness benchmark Vulkan desktop |
| `docs/` | Panduan (lihat bawah) |

Repositori dan APK **tidak** berisi kode, aset, atau file apa pun dari game. Modul game dibangun oleh Anda dari salinan
disc Anda sendiri dan bersifat pribadi.

## Dokumentasi

- [docs/PANDUAN_FOLDER.md](docs/PANDUAN_FOLDER.md): menyiapkan folder `J-StarVic` dan memakai launcher
- [docs/MEMBANGUN_MODUL.md](docs/MEMBANGUN_MODUL.md): membangun modul game di PC
- [docs/MEMBANGUN_APK.md](docs/MEMBANGUN_APK.md): membangun APK dari sumber
- [docs/GRAFIS.md](docs/GRAFIS.md): pengaturan grafis, mana yang bekerja dan mana yang tidak
- [docs/KONTROL.md](docs/KONTROL.md): profil kontrol sentuh dan controller ([docs/controls/](docs/controls/))
- [docs/DRIVER_GPU.md](docs/DRIVER_GPU.md): driver GPU, uji, benchmark, dan hasil yang ada
- [docs/AUDIT_PPU_SPU.md](docs/AUDIT_PPU_SPU.md): audit "tanpa emulasi"
- [docs/STATUS.md](docs/STATUS.md): fitur terbukti, belum terbukti, dan blocker
- [docs/LISENSI.md](docs/LISENSI.md): lisensi komponen

## Ringkas

```bash
git submodule update --init --recursive
```

```bash
python3 tools/prepare_sources.py
```

```bash
tools/build_apk.sh
```

APK keluar di `out/jsx-port-release.apk`. Modul game dibangun terpisah, lihat docs/MEMBANGUN_MODUL.md.
