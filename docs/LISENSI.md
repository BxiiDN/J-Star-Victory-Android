# Lisensi komponen

| Komponen | Lisensi | Di mana |
|---|---|---|
| Kode repositori ini (launcher, `native/`, `tools/`, patch Android) | MIT, mengikuti jsp-vs-ex | APK dan modul |
| jsp-vs-ex (Tsamiuy) | MIT | glue port di modul; generator gambar port dipakai saat build |
| ps3recomp v0.19.0 (Ned Heller / sp00nznet) | MIT | runtime di modul |
| libadrenotools (Billy Laws) | BSD 2-Clause | `libjsxhost.so` + hook di APK |
| glslang (Khronos) | BSD-3-Clause / BSD-2 / MIT / Apache-2.0 (lihat `third_party/glslang/LICENSE.txt`) | modul (shader game → SPIR-V) |
| Dekoder ATRAC3plus (FFmpeg via PPSSPP, `third_party/at3_standalone` ps3recomp) | LGPL-2.1 | modul (dibangun pemain untuk dirinya sendiri; tidak ada di APK). `PS3RECOMP_ATRAC_LGPL=OFF` menghapusnya, dan audio ATRAC game lalu gagal |
| Fira Sans 4.301 HeavyItalic (bBoxType) | SIL OFL 1.1 | diubah menjadi gambar menu/logo port di `assets/port_art` |
| Kotlin stdlib (JetBrains) | Apache-2.0 | APK |

**Tidak** didistribusikan dalam bentuk apa pun: EBOOT, data, aset, kunci, atau firmware PS3. Modul game adalah turunan
dari salinan game pemain dan hanya untuk perangkat pemain sendiri.
