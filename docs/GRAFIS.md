# Pengaturan grafis

Semua opsi aktif di launcher benar-benar dipakai oleh backend Vulkan Android (`rsx_vk_android.inc`) atau oleh kode game
jsp-vs-ex. Opsi yang ada di jsp-vs-ex tetapi tidak diimplementasikan di jalur Vulkan ditampilkan **nonaktif beserta
alasannya**.

## Bekerja

| Opsi | Efek | Kapan berlaku |
|---|---|---|
| Resolusi render | tetap 1280×720 (asli PS3) | — |
| Rasio | 16:9 dengan bilah hitam atas/bawah di layar 16:10; tidak pernah diregangkan | — |
| Pembesaran (linear / nearest) | filter pass akhir ke layar | langsung (juga dari menu ☰) |
| FXAA | FXAA pada pass akhir | langsung (juga dari menu ☰) |
| VSync | aktif = FIFO; mati = MAILBOX/IMMEDIATE bila didukung | saat swapchain dibuat (mulai game) |
| Batas FPS (tanpa/30/60/90/120) | present di atas batas **dibuang**; jam vblank dan simulasi game tetap berjalan pada kecepatan aslinya | langsung (juga dari menu ☰) |
| Frame pacing | jarak antar-present diratakan (dibatasi) | mulai game |
| Filter anisotropik 1–16× | sampler tekstur game | mulai game |
| Paksa filter linear | tekstur nearest dari game dihaluskan | mulai game |
| Pipeline cache | `VkPipelineCache` + cache SPIR-V di `shadercache/`; tombol hapus cache | mulai game |
| Jarak bayangan (`SHADOW_RANGE` 1/2) | jsp-vs-ex | mulai game |
| Detail model (`MODEL_DETAIL` 1/2/4) | LOD jsp-vs-ex | mulai game |
| Jarak objek (`OBJECT_DISTANCE`) | jsp-vs-ex | mulai game |
| Penghitung FPS game (`FPS_COUNTER`) | lapisan port jsp-vs-ex | mulai game |
| Menu Port Settings, logo EX | gambar milik port (bukan aset game) | mulai game |
| Overlay performa | FPS, ms, p99, frame dibuang, pipeline, draw | langsung |

## Tidak tersedia (nonaktif di launcher)

| Opsi jsp-vs-ex | Alasan |
|---|---|
| `RES_SCALE` (resolusi internal) | hanya di backend D3D12 Windows |
| `SHADOW_SCALE` | patch toolkit 2502, hanya D3D12 |
| `UI_SCALE` | hook `g_rsx_ui_scale` belum ada di Vulkan |
| `SHARPEN` | pass penajaman hanya D3D12 |
| `FX_FULL` | patch toolkit 2512, hanya D3D12 |
| `AA_MODE` (SMAA/FXAA dalam frame) | jalur AA D3D12; di Android ada FXAA pass akhir |
| Regangkan 16:10 | sengaja tidak ada |
| Save state | tidak ada; memakai save game sendiri |

Keterbatasan lain jalur Vulkan (dari jsp-vs-ex): tint/copy-rect lapisan port belum ada, dan keyboard layar (OSK)
langsung menjawab. **Movie pembuka**: build Android tidak memakai FFmpeg (`PS3RECOMP_FFMPEG_RUNTIME=OFF`), jadi video
H.264/MPEG-2 di-*decode* dengan dekoder callback-only ps3recomp. Kemungkinan besar movie tidak tampil atau dilewati; ini
belum diuji.
