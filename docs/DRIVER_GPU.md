# Driver GPU

## Pilihan

- **Bawaan sistem**: driver Vulkan Qualcomm (Adreno 650) dari firmware.
- **Paket impor** (mis. Mesa Turnip): zip format AdrenoTools (`meta.json` + library). Dimuat hanya untuk game lewat
  libadrenotools (`adrenotools_open_libvulkan`), tanpa root dan tanpa mengubah sistem.

## Pemeriksaan saat impor

- `meta.json` ada dan `libraryName` ada di paket;
- library adalah ELF AArch64;
- `minApi` ≤ API perangkat (ditolak bila tidak);
- peringatan bila vendor bukan Mesa/Qualcomm atau perangkat bukan Snapdragon.

Setelah impor, launcher langsung menjalankan **Uji Vulkan** (proses `:probe` terpisah): memuat driver, membuat instance
dan device, lalu membaca versi API, nama dan versi driver, dukungan tekstur BC, anisotropi, dan swapchain. Kalau driver
crash, hanya proses uji yang mati; launcher mencatatnya sebagai gagal.

## Pemulihan

Sebelum game dijalankan dengan driver non-bawaan, launcher menulis penanda uji coba. Begitu frame pertama tampil, host
menimpanya dengan `ok`. Kalau proses game mati sebelum frame pertama, saat launcher dibuka lagi driver dikembalikan ke
**bawaan**, kegagalan dicatat ("game berhenti sebelum frame pertama"), dan driver itu tidak lagi direkomendasikan.

## Benchmark dan rekomendasi

Benchmark (proses `:probe`) memakai scene uji buatan sendiri, bukan data game: render offscreen 1280×720 dengan shader
fragmen hash integer yang berat, 300 frame. Yang diukur: rata-rata, rata-rata setelah pemanasan, p99, dan frame terburuk
(ms), waktu pembuatan pipeline, RAM proses sebelum dan sesudah, serta **kebenaran gambar**. Sebanyak 102.480 piksel
dibandingkan bit demi bit dengan hasil CPU.

Rekomendasi = driver yang benchmark terakhirnya selesai, **0 piksel salah**, tanpa error Vulkan, dan tidak pernah gagal
di game. Di antara mereka dipilih yang frame hangatnya paling cepat, lalu p99 terendah, lalu RAM terkecil.

## Hasil yang ada

| Driver | Perangkat | Hasil |
|---|---|---|
| Mesa llvmpipe 25.2.8 (lavapipe, CPU) | mesin build x86-64 (harness `tools/ci/vkbench_desktop.c`, 30 frame × 8 iterasi) | ok, **0/102.480 piksel salah**, rata-rata 7,03 ms, hangat 4,68 ms, p99 74,1 ms, pipeline 8,7 ms, RAM +25,7 MB, init 344 ms |
| Qualcomm bawaan (Adreno 650) | Xiaomi Pad 6 | **belum diukur**: tidak ada perangkat dalam pengembangan ini |
| Turnip | Xiaomi Pad 6 | **belum diukur** |

Baris lavapipe hanya membuktikan bahwa kode uji/benchmark dan pengecekan pikselnya benar di implementasi Vulkan
sungguhan. Angka itu **tidak** menggambarkan performa tablet. Jalankan benchmark di halaman Driver GPU untuk angka
perangkat; hasilnya disimpan di `files/drivers/results.json` dan ikut dalam ekspor log.
