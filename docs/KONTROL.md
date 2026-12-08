# Kontrol

## Kontrol sentuh

Template bawaan (file JSON di [controls/](controls/), format `jsx-touch-layout` versi 1):

| Template | Isi |
|---|---|
| **J-Stars Arena** (`arena`) | analog kiri besar (gerak 3D), D-pad (menu), △○✕□ besar di jempol kanan, L1/L2/R1/R2 di tepi, L3/R3, SELECT/START. Arti tombol tetap milik game |
| Fighting | D-pad besar, empat tombol serang + R1/R2 bergaya arcade, L1/L2 |
| Racing | analog kiri, GAS (R2 analog) dan REM (L2 analog) besar, ✕ □ L1 R1 |
| Shooter | dua analog, TEMBAK R1, BIDIK L1, tombol wajah, L2/R2 |
| RPG | D-pad besar, tombol wajah, empat tombol bahu |

Semua template diuji otomatis (`LogicTest`): muat di layar 2880×1800, tidak saling menutupi, dan lolos ekspor/impor
JSON tanpa perubahan.

Editor (launcher → **Kontrol**):
- seret kontrol untuk memindahkan; ketuk untuk memilih lalu atur **ukuran**, **transparansi**, dan **tampil/sembunyi**;
- transparansi semua kontrol sekaligus;
- **mode tangan kiri**: layout dicerminkan (disimpan dalam bentuk kanan, dicerminkan saat bermain);
- **Simpan sebagai baru**, **Kembalikan ke template**, **Ekspor JSON**, **Impor JSON** (file divalidasi: format, tipe
  kontrol, rentang posisi dan ukuran).

Multitouch: setiap analog/D-pad dikuasai jari yang menyentuhnya, sehingga gerak + serang + lompat bisa bersamaan.
L2/R2 juga mengisi nilai trigger analog.

## Controller USB / Bluetooth

Dikenali otomatis (sumber `GAMEPAD`/`JOYSTICK`). Pemetaan standar Android:

| Controller | PS3 |
|---|---|
| A / B / X / Y | ✕ / ○ / □ / △ |
| L1 / R1, L2 / R2 (analog) | L1 / R1, L2 / R2 |
| stik kiri/kanan, klik stik | analog kiri/kanan, L3/R3 |
| D-pad atau hat | D-pad |
| Start, Select/Back | START, SELECT |

**Peralihan otomatis** (opsi "Sembunyikan kontrol sentuh saat controller dipakai"): menekan tombol controller
menyembunyikan overlay, menyentuh layar memunculkannya lagi. Input sentuh dan controller digabung, jadi tidak ada
input yang hilang saat beralih. Getaran game diteruskan ke controller yang punya motor getar.

Format file layout:

```json
{"format":"jsx-touch-layout","version":1,"name":"…","controls":[
  {"id":"cross","type":"button","label":"✕","bits":16384,"x":0.84,"y":0.82,"size":0.15,"opacity":0.6,"visible":true,"round":true,"analog":""}
]}
```

`x`/`y` adalah titik tengah dalam pecahan lebar/tinggi layar, `size` dalam pecahan tinggi layar, `type` salah satu dari
`button`, `dpad`, `lstick`, `rstick`, dan `bits` adalah bit tombol PS3 (lihat `PadBits` di `JsxNative.kt`).
