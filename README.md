English | [中文](README.zh.md)

# iOS Boot (Android, root)

An Android app for the Redmi K40 / POCO F3 / Xiaomi Mi 11X, meant to become the Android side of starting
[hakios-alioth](https://github.com/xiongnemo/hakios-alioth)'s iOS 16.5 from the phone itself, without a computer.
It needs root (Magisk) and Android 11 or later. Its screen is in Chinese; the English names are given below.

**In 0.3 it cannot start iOS**: the switch is off (see below). What it does now is keep a copy of `boot_b` -- the
boot slot Android does not run from -- and put a loader image into it or the copy back:

- **状态 / Status**: the slot Android runs from, Android's DSU state, `boot_b`'s size, whether a backup and a loader
  file are there, and whether `boot_b` holds the loader now.
- **备份 boot_b / Back up**: `boot_b` copied to `/sdcard/Documents/iOSBoot/boot_b-original.img` with its SHA-256;
  done once, an existing backup is never overwritten.
- **写入加载器 / Write the loader**: `/sdcard/Documents/iOSBoot/loader.img` (an Android boot image) written into
  `boot_b` and read back; only with a backup there.
- **恢复 boot_b / Restore**: the backup written back and checked.
- **切换到 iOS / Switch to iOS**: off since 0.3.

Why the switch is off: 0.2 made `boot_b` the boot slot by changing only the boot entries' flag bits in the partition
table. This phone's bootloader (Qualcomm, UFS) also keeps the slot in every _a/_b pair's type GUIDs and in the UFS
boot LUN: it refused slot b, its own switch back swapped the GUIDs the wrong way round, and nothing booted until the
unit's original partition table was written back from a computer. A switch has to be the bootloader's whole one, and
slot b's firmware is not there on the phone this is developed on. `Gpt.java`, which 0.2 used, stays in the source with
its PC test.

## Install

Download `iosboot-<version>.apk` from [Releases](https://github.com/xiongnemo/alioth-boot-switch/releases) and install
it on the phone (`adb install iosboot-<version>.apk`, or open the file on the phone). Allow its root request in Magisk.
Releases and CI builds are signed with the same key, so a newer one installs over an older one.

## Build

`build.sh` uses the Android SDK's own tools only -- aapt2, javac, d8, zipalign, apksigner, no Gradle -- with
`ANDROID_HOME` set and a JDK. GitHub Actions runs it on Ubuntu with JDK 17 on every push (the APK is the run's
artifact, `out/iosboot-<version>.apk`); a tag `v<version>` publishes it on Releases. Without the signing secrets
(`APK_KEYSTORE_B64`, `APK_KEYSTORE_PASS`) it signs with a throwaway key.

`test/GptTest.java` checks `Gpt.java` on a PC against a copy of the phone's partition tables (it writes nothing):
`javac -d out/test src/com/anzupop/android/iosboot/Gpt.java test/GptTest.java && java -cp out/test GptTest DIR`.

## Licence

No licence has been chosen yet (there is no `LICENSE` file).
