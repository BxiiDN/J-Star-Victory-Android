# Membangun APK

Kebutuhan: JDK 17+, Android SDK (platform 36, build-tools), NDK 29.0.14206865, cmake ≥ 3.22, Gradle 8.14 (atau
`android/gradlew`), Python 3 dengan Pillow dan numpy.

```bash
git submodule update --init --recursive
```

```bash
python3 tools/prepare_sources.py
```

```bash
ANDROID_HOME=/path/android-sdk tools/build_apk.sh
```

Skrip:
1. membuat `assets/editions.json` dari `eboot_ids.json` jsp-vs-ex (hanya id dan hash);
2. membuat gambar menu, font menu, dan logo EX milik port dengan generator jsp-vs-ex dari font Fira Sans (OFL). Font
   diunduh sekali dan hash-nya dicek;
3. menulis `android/local.properties`;
4. membuat kunci tanda tangan lokal `android/signing/local.jks` bila belum ada (tidak di-commit). Simpan kunci ini
   agar pembaruan APK bisa dipasang di atas versi lama;
5. menjalankan `gradle :app:assembleRelease` lalu menyalin hasilnya ke `out/jsx-port-release.apk`.

`tools/build_apk.sh --debug` membangun varian debug.

Uji unit JVM (layout kontrol, parser PARAM.SFO, diff inventori):

```bash
cd android && ./gradlew :app:testReleaseUnitTest
```

Isi APK: `classes.dex`, `libjsxhost.so`, empat hook libadrenotools, `editions.json`, dan `port_art/`. Tidak ada kode
atau aset game.
