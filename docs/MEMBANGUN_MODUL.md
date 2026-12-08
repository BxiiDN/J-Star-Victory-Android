# Membangun modul game di PC

Modul game adalah kode PPU dan SPU dari **EBOOT milik Anda** yang direkompilasi statis menjadi ARM64. Rekompilasi
dikerjakan sekali di PC, sebelum game dijalankan. Hasilnya bersifat pribadi: dibuat dari salinan game komersial Anda
sendiri, jadi **jangan dibagikan atau diunggah**.

## Kebutuhan

- Linux x86-64, atau WSL2 di Windows. RAM minimal 16 GB (kompilasi C++ hasil lift besar; sekitar 1 GB per job).
- Python 3.10+, git, cmake ≥ 3.22, ninja, clang/gcc host (untuk alat ps3recomp).
- Android NDK **29.0.14206865**.
- glslang untuk Android: dibangun otomatis oleh skrip dari submodule `third_party/glslang`.
- `EBOOT.elf`: EBOOT.BIN disc Anda yang sudah **didekripsi** (mis. dengan RPCS3: *Utilities → Decrypt PS3 Binaries*,
  memakai firmware dan disc Anda). Repositori ini tidak menyediakan kunci atau alat dekripsi.

## Langkah

```bash
git clone --recursive <repo ini> && cd J-Star-Victory-Android
```

```bash
python3 tools/prepare_sources.py
```

Periksa EBOOT dulu (tanpa membangun):

```bash
python3 tools/module/build_game_module.py --eboot /path/EBOOT.elf --disc /path/folder_disc --out out/ --ndk /path/android-ndk-r29 --check-only
```

Bangun:

```bash
python3 tools/module/build_game_module.py --eboot /path/EBOOT.elf --disc /path/folder_disc --out out/ --ndk /path/android-ndk-r29 -j 8
```

Pemeriksaan (sama dengan installer jsp-vs-ex, `firstrun.py`):
- `PARAM.SFO` → TITLE_ID harus BLUS31519 atau BLES02136. BLJS10250 (VS Jepang) ditolak dengan alasannya.
- SHA-256 EBOOT.elf dan hash segmen kode harus sama dengan build disc 1.00 yang dikenal (`eboot_ids.json`).
  EBOOT lain ditolak kecuali dengan `--allow-unknown-eboot`, dan hasilnya tidak didukung karena patch instruksi
  terikat ke alamat 1.00.

Tahapan: `ppu_loader → find_functions → ppu_lifter` (dengan `--code-end`, `--toc 0x8d3888`, `--hle-stubs`, patch
instruksi, dan hook LOD/game milik jsp-vs-ex), `lift_jobs.py` untuk job SPU, lalu CMake + NDK → `libjsx_game_<TITLE>.so`
→ cek ekspor (hanya `jsx_module_main` dan `jsx_module_info`) → strip → paket.

## Hasil

`out/jsx-module-<TITLE_ID>.zip`:

| Isi | |
|---|---|
| `module.json` | title, region, edisi, hash EBOOT (ELF, segmen, SELF disc), versi toolkit dan hash patch, digest hasil lift, tanggal build |
| `lib/arm64-v8a/libjsx_game_<TITLE_ID>.so` | kode game native ARM64 |
| `eboot/EBOOT.elf` | EBOOT input (game membacanya saat berjalan). `--no-eboot` = tidak disertakan; taruh `EBOOT.elf` di `PS3_GAME/USRDIR/` |

Salin zip ke tablet, lalu di launcher buka **Modul game → Impor modul**. Launcher memeriksa jenis paket, versi ABI host,
ABI arm64-v8a, SHA-256 library, header ELF AArch64, SHA-256 EBOOT.elf, dan kecocokan dengan disc yang dipindai.

## Catatan

- Bagian `work/` boleh dihapus setelah build berhasil.
- Modul harus dibangun ulang bila APK naik versi ABI host (`host_api` di module.json). Launcher memberi tahu bila begitu.
- **Belum teruji dengan EBOOT asli.** Langkah lift meniru `firstrun.py` jsp-vs-ex dan bagian kompilasi/link-nya sudah
  diuji dengan lift pengganti (tanpa data game), tetapi menjalankan skrip ini dengan EBOOT asli belum pernah dilakukan
  dalam pengembangan ini (tidak ada EBOOT). Lihat docs/STATUS.md.
