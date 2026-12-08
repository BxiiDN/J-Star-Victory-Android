# Audit: tidak ada emulasi di perangkat

Syaratnya: eksekusi native Android ARM64 saja, tanpa emulator, interpreter instruksi konsol, JIT CPU tamu, Wine, Box64,
FEX, QEMU, VM, streaming, atau PC jarak jauh. Rekompilasi statis sebelum game dijalankan diperbolehkan.

## Ringkasan

| Jalur | Di perangkat | Bukti |
|---|---|---|
| Kode PPU game | Fungsi C/C++ hasil `ppu_lifter` (di PC, sebelum game jalan), dikompilasi NDK ke ARM64 | modul hanya berisi kode native; runtime ps3recomp tidak punya interpreter PPU (`runtime/ppu/` = loader, HLE, FS, header; tidak ada file interpreter) |
| Kode SPU (job SPURS/JOBCRT) | Fungsi hasil `lift_jobs.py`, dikompilasi ke ARM64 | `PORT_ENABLE_SPU=ON`, image SPU masuk modul sebagai kode hasil lift |
| Interpreter SPU ps3recomp (`spu_interp.c`) | **Tidak dibangun** | diganti `native/module/jsx_spu_aot_only.c` (patch toolkit `CMakeLists.txt`) |
| `spu_interp_run` / `spu_dispatch` | menjalankan body hasil lift; bila tidak ada → game berhenti dengan laporan | `jsx_spu_aot_only.c`: `jsx_run_lifted_or_die` → `jsx_aot_missing` (noreturn) |
| Stepper stub SPU (`spu_smc_microstep`) | dimatikan | patch `runtime/spu/spu_channels.c` di bawah `PS3RECOMP_NO_SPU_INTERP` |
| Thread group SPU tanpa body hasil lift | tidak diinterpretasi; selesai seketika (perilaku HLE ps3recomp untuk worker yang tak dibutuhkan) dengan peringatan `[aot] WARN` sekali per image | patch `runtime/syscalls/lv2_register.c` |
| Saklar debug `RD_SPU_INTERP` | ditutup | glue modul memanggil `unsetenv("RD_SPU_INTERP")`; kalaupun diset, jalannya tetap ke dispatcher AOT-only |
| Memori tamu sebagai kode | tidak pernah | patch `runtime/memory/vm.h`: di Android `vm_protect` tidak pernah menambah `PROT_EXEC` (tidak ada JIT, tidak ada W+X) |
| Panggilan NID firmware yang tidak terdaftar | HLE: dilaporkan sekali, mengembalikan `CELL_OK` (perilaku ps3recomp) | `runtime/ppu/ppu_hle.cpp` `ps3_hle_unresolved`; tidak menjalankan kode apa pun |
| Panggilan tidak langsung (bctrl) | dispatch ke fungsi hasil lift lewat tabel; target null/tidak dikenal dilaporkan | `runtime/ppu/ppu_loader.cpp` `ps3_indirect_call_to` |
| Grafis RSX | **HLE GPU**: perintah RSX dan shader game diterjemahkan ke Vulkan (glslang → SPIR-V) | ini terjemahan API grafis, bukan eksekusi instruksi CPU konsol. Dinyatakan di sini agar jelas |
| Audio | cellAudio → AAudio; ATRAC3plus didekode oleh dekoder C++ (dari PPSSPP/FFmpeg, LGPL) yang dikompilasi ke modul | dekoder data audio, bukan emulasi CPU |
| Win32/GDI di glue jsp | shim kecil (`native/compat/win`) yang dikompilasi native, bukan Wine | hanya subset API yang dipakai glue jsp-vs-ex |

## Pemeriksaan binary

Modul hasil link-check (lift pengganti, tanpa data game) diperiksa dengan `llvm-nm`:

- tidak ada simbol interpreter SPU (`spu_step` dan tabel decode `spu_interp.c` tidak ada);
- `spu_interp_run`, `spu_run_interp_job`, dan `spu_interp_fallback` **ada sebagai nama**: nama lama ps3recomp yang
  dipertahankan agar runtime ter-link tanpa diubah. `spu_interp_run` adalah versi dari `jsx_spu_aot_only.c` (menjalankan
  body hasil lift atau berhenti), dan dua lainnya hanya memanggilnya;
- `spu_exec_thread_proc` menjalankan `spu_lifted_thread_run` (body hasil lift);
- tidak ada simbol interpreter/decoder PPU atau JIT.

Perintah ulang:

```bash
python3 tools/ci/android_link_check.py
```

```bash
llvm-nm build/linkcheck/build_US/libjsx_game_LINKCHECK.so | grep -iE "spu_step|ppu_(interp|step|decode)|jit_"
```

## QEMU hanya di mesin build (tidak di APK, tidak di perangkat)

`tools/ci/arm64_runtime_tests.py` menjalankan **unit test** runtime ps3recomp yang dikompilasi untuk ARM64 di mesin
build x86-64 lewat `qemu-aarch64-static`, karena tidak ada perangkat ARM64. Ini alat uji CI saja: tidak ada di APK, tidak
ada di modul, dan tidak dipakai di tablet. Di tablet, kode ARM64 berjalan langsung di CPU Snapdragon 870.

## Yang belum terbukti

Audit ini membuktikan bahwa **tidak ada jalur emulasi yang dibangun**. Audit ini belum membuktikan bahwa semua kode
SPU yang dipakai J-Stars benar-benar tertangkap oleh lift. Kalau ada kode SPU yang tidak tertangkap, game akan
**berhenti** dengan pesan `[aot] FATAL … image N, address 0x…`, tidak diam-diam diinterpretasi. Pesan itu masuk ke log
sesi (Diagnostik) dan menunjukkan apa yang harus ditambahkan ke lift. Ini baru bisa diuji dengan EBOOT asli.
