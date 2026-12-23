English | [中文](README.zh.md)

# iOS Boot (Android, root)

An Android app for the Redmi K40 / POCO F3 / Xiaomi Mi 11X: the Android side of starting
[hakios-alioth](https://github.com/xiongnemo/hakios-alioth)'s iOS 16.5 from the phone itself, without a computer
(the "untethered" or dual boot). It needs root (Magisk) and Android 11 or later. Its screen is in English or Chinese,
following the phone's language each time it starts (Chinese for Chinese, English otherwise); **English** / **中文** at
the top right switches it while the app stays open.

**Status (0.4, 2026-12-23): works on one phone** (Redmi K40, PixelOS, Magisk 31.1). With this app: the backup, the
install of a dual-boot image built from it, a plain restart (Android with Magisk, as before), **Start iOS** (iOS came
up from the phone alone, the system image from the DSU), and shutting down in iOS (Android again; a charging cable was
attached). Before that, in RAM only (`fastboot boot`): the restart signal (2026-12-15) and the image's Android path,
iOS path and no-bundle way back (2026-12-23). Not tried yet: **Restore boot_a** on the phone (the same write as
install, from the backup), and an image whose `boot_a` was patched by a newer Magisk.

## How it works

The dual boot ([docs/alioth/dualboot.md](https://github.com/xiongnemo/hakios-alioth/blob/alioth/docs/alioth/dualboot.md))
keeps Android's own boot image in `boot_a` -- the same header, Magisk ramdisk and kernel -- and adds
a small tail in the kernel's unused first page, the UEFI and the port's loader inside the kernel's slot, and the iOS
bundle (kernel, root disk, boot arguments) in the partition's free space. Every start is Android, as before. Only a
restart with the reason `rtc` makes the bootloader mark that one start as an alarm boot; the tail sees that and starts
iOS instead (the system image comes from Android's DSU). Shutting down or restarting iOS gives Android again (to
power the phone off, do it from Android). No slot switch, no
partition table write, no other partition.

## What it does

Everything is a root shell command; the folder is `/sdcard/Documents/iOSBoot`.

- **Status** (状态): the slot Android runs from, whether a DSU system image is installed, what `boot_a` holds (stock, or
  dual boot with its rules and iOS bundle -- the bundle's SHA-256 checked), the backup, the image waiting to be written.
- **Back up boot_a** (备份 boot_a): `boot_a` copied to `boot_a-original.img` with its SHA-256; done once, never
  overwritten, and refused when `boot_a` is a dual-boot image already. This file is what the image is built from.
- **Install the dual boot** (装上双启动): writes `boot_a-dualboot.img` into `boot_a` and reads it back. Only when its
  manifest `boot_a-dualboot.json` says it was built from the backup (SHA-256), the image matches the manifest, its own
  tail, rules and bundle check out (no forced-iOS or USB-mode test image), and `boot_a` is still the backup -- or this
  same image with another iOS bundle, in which case only the bundle changes.
- **Start iOS** (启动 iOS): checks what the tail and the loader will check (the tail's parameters, that the UEFI is where
  they say, the bundle header and SHA-256) and that a DSU is installed, then `svc power reboot rtc`. If the loader still
  cannot start iOS, it says why on the screen and the phone restarts into Android 10 seconds later.
- **Restore boot_a** (恢复 boot_a): the backup written back and checked: Android only, as before.
- **Restore boot_b** (恢复 boot_b): for a `boot_b` backup that 0.1-0.3 left (0.4 does not use `boot_b`).

## Making the image (on a PC)

The image holds Apple's, Xiaomi's and Google's files, so it is never published: build it yourself from your own
phone's `boot_a`, with hakios-alioth (branch `alioth`; see its doc for the details):

1. In the app, **Back up boot_a**, then `adb pull /sdcard/Documents/iOSBoot/boot_a-original.img`.
2. `LOADER_BOOTPART=1 bash devices/redmi-k40/build-loader.sh` and `bash devices/redmi-k40/dualboot/build-tail.sh`.
3. `python3 devices/redmi-k40/tools/mkdualboot.py --boot boot_a-original.img --fd devices/redmi-k40/prebuilt/SILICIUM_UEFI.fd
   --loader out/redmi-k40/loader-bootpart.efi --tail out/redmi-k40/dualboot/tail.bin --bundle IOS-PAYLOAD.bin
   --label "a name" -o boot_a-dualboot.img --manifest boot_a-dualboot.json`, then `dualboot/check.py` on it.
4. `adb push boot_a-dualboot.img boot_a-dualboot.json /sdcard/Documents/iOSBoot/`, then **Install the dual boot** in the app.

A Magisk update that patches `boot_a` again keeps the tail but drops the bundle (the app then says so, and a restart
with `rtc` gives Android); build a new image from the new `boot_a` after restoring or backing it up again.

**Undo without the app**: vol-down + power from power-off gives fastboot; `fastboot flash boot_a boot_a-original.img`
from the PC. Only `boot_a` was ever written, so this always brings back the phone as it was.

## Earlier versions

0.1-0.3 put a loader image into `boot_b`, and 0.2 made `boot_b` the boot slot by changing the boot entries' flag
bits in the partition table. This phone's bootloader (Qualcomm, UFS) also keeps the slot in every _a/_b pair's type
GUIDs and in the UFS boot LUN: it refused slot b, its own switch back swapped the GUIDs the wrong way round, and
nothing booted until the unit's original partition table was written back from a computer. 0.3 turned the switch
off; 0.4 replaces that way with the dual boot. `Gpt.java`, which 0.2 used, stays in the source with its PC test.

## Install

Download `iosboot-<version>.apk` from [Releases](https://github.com/xiongnemo/alioth-boot-switch/releases) (or a CI
run's artifact) and install it on the phone (`adb install iosboot-<version>.apk`, or open the file on the phone).
Allow its root request in Magisk. Releases and CI builds are signed with the same key, so a newer one installs over
an older one.

## Build

`build.sh` uses the Android SDK's own tools only -- aapt2, javac, d8, zipalign, apksigner, no Gradle -- with
`ANDROID_HOME` set and a JDK. GitHub Actions runs it on Ubuntu with JDK 17 on every push (the APK is the run's
artifact, `out/iosboot-<version>.apk`); a tag `v<version>` publishes it on Releases. Without the signing secrets
(`APK_KEYSTORE_B64`, `APK_KEYSTORE_PASS`) it signs with a throwaway key.

PC tests (they write nothing):

- `test/DualBootTest.java` runs the app's own boot_a checks (`DualBoot.java`, `DualBootProbe.java`) on image files:
  `javac -encoding UTF-8 -d out/test src/com/anzupop/android/iosboot/DualBoot*.java src/com/anzupop/android/iosboot/Lang.java
  test/DualBootTest.java && java -cp out/test DualBootTest stock.img:stock boot_a-dualboot.img:dual forced.img:forced`
  (`-Duser.language=zh` for the Chinese messages).
- `test/GptTest.java` checks `Gpt.java` against a copy of the phone's partition tables:
  `javac -d out/test src/com/anzupop/android/iosboot/Gpt.java test/GptTest.java && java -cp out/test GptTest DIR`.

## Licence

No licence has been chosen yet (there is no `LICENSE` file).
