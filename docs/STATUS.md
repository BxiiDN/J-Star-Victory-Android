# Status: terbukti, belum terbukti, dan blocker

Pengembangan ini dikerjakan **tanpa salinan game (EBOOT/disc) dan tanpa Xiaomi Pad 6**. Karena itu daftar di bawah
memisahkan apa yang sudah diuji dari apa yang baru dibangun. Launcher yang bisa dibuka bukan bukti game berhasil diport.

## Terbukti (diuji di pengembangan ini)

| Bagian | Bukti |
|---|---|
| Runtime ps3recomp + glue jsp-vs-ex dikompilasi dan **di-link penuh** untuk arm64-v8a (NDK 29, `--no-undefined`), termasuk jalur SPU | `tools/ci/android_link_check.py`: LINK CHECK PASSED, ekspor hanya `jsx_module_info`/`jsx_module_main`, 67 MB, dependensi hanya liblog/libandroid/libaaudio/libdl/libm/libc |
| Unit test runtime ps3recomp lulus di ARM64 | `tools/ci/arm64_runtime_tests.py`: 17 lulus, 0 gagal; 10 target gagal link persis sama di x86-64 (masalah upstream, dicatat KNOWN) |
| Context switch AArch64 pengganti `ucontext` (cellFiber) | uji fiber: hasil ARM64 identik dengan glibc x86-64 |
| Tidak ada interpreter/JIT di modul | pemeriksaan simbol (docs/AUDIT_PPU_SPU.md) |
| Kode uji dan benchmark driver Vulkan benar | lavapipe: 0/102.480 piksel salah |
| `libjsxhost.so`, hook libadrenotools, dan APK terbangun dan ditandatangani | `tools/build_apk.sh`, `apksigner verify` |
| Kode Kotlin bebas error lint (termasuk API level) | `gradlew :app:lintRelease` |
| Logika launcher: layout kontrol (muat layar, tak tumpang tindih, ekspor/impor), parser PARAM.SFO, diff inventori | `gradlew :app:testReleaseUnitTest`: 4/4 lulus |
| Tanda tangan JNI Kotlin ↔ C cocok | diperiksa manual terhadap `JsxNative.kt` dan callback `GameBridge` |

## Dibangun tetapi belum terbukti

| Bagian | Kenapa belum |
|---|---|
| **Game berjalan di Android** | tidak ada EBOOT dan tidak ada perangkat |
| `build_game_module.py` dengan EBOOT asli (lift PPU, lift SPU 18 job, build) | tidak ada EBOOT; langkahnya meniru `firstrun.py` jsp-vs-ex, dan bagian build/link-nya diuji dengan lift pengganti |
| Backend Vulkan Android menggambar J-Stars (surface, letterbox, FXAA, batas FPS, pacing, pipeline cache, label menu/logo EX) | butuh game dan Adreno |
| Kelengkapan lift SPU (tidak ada kode SPU yang terlewat) | game akan berhenti dengan laporan bila ada; perlu EBOOT |
| Membaca file game lewat SAF + mirror sparse saat game berjalan | butuh perangkat |
| Driver bawaan/Turnip lewat libadrenotools di Adreno 650; angka benchmark perangkat | butuh perangkat |
| UI launcher di perangkat (pemilih SAF, editor sentuh, controller) | dibangun dan lolos lint/kompilasi, belum dijalankan di Android |
| Audio AAudio, input cellPad, getar | butuh perangkat |
| Save game (lokasi `dev_hdd0/home/00000001/savedata`), backup/restore/impor/ekspor | logika dibangun; ditulis game hanya bila game berjalan |
| Save komunitas | tidak ada katalog bawaan; pengunduh https + SHA-256 dibangun, belum diuji dengan katalog nyata |
| Movie pembuka | tanpa FFmpeg di Android; kemungkinan tidak tampil |

## Blocker dan langkah berikutnya

1. **EBOOT.elf dekripsi + folder disc** (milik pemain): jalankan `build_game_module.py` → perbaiki kegagalan lift/build.
2. **Xiaomi Pad 6**: pasang APK, impor modul, lalu catat log sesi pertama (Diagnostik → Ekspor). Yang perlu diperiksa:
   - status `BOOTING` → `RENDERER_UP` → `FIRST_FRAME` di log;
   - pesan `[aot] FATAL` (SPU yang tidak ter-lift);
   - error Vulkan;
   - unresolved NID.
3. Jalankan Uji Vulkan dan Benchmark untuk driver bawaan dan Turnip di halaman Driver GPU, lalu isi tabel di
   docs/DRIVER_GPU.md.

## Penyimpangan dari permintaan (beserta alasannya)

- **Resolusi internal, AA dalam frame, skala bayangan/HUD, penajaman**: tidak tersedia di jalur Vulkan jsp-vs-ex, jadi
  ditampilkan nonaktif dengan alasan, bukan dipalsukan.
- **Edisi**: hanya VS+ 1.00 (US/EU) yang didukung, karena patch jsp-vs-ex terikat ke alamat program itu. VS Jepang
  dikenali dan ditolak dengan alasan.
- **minSdk 31 (Android 12)**: Xiaomi Pad 6 menjalankan Android 13+. API yang dipakai (VibratorManager per controller,
  WindowInsetsController, info SoC) membutuhkan 30–31.
