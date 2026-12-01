# iOS Boot (Android, root)

The Android side of starting [hakios-alioth](https://github.com/xiongnemo/hakios-alioth)'s iOS on a Redmi K40 /
POCO F3 from the phone itself, without a computer. Needs root (Magisk).

It touches `boot_b` -- the boot slot Android does not run from -- and, to switch, the boot unit's partition table (only `boot_a` / `boot_b`'s slot bits):

- **状态 / Status**: the slot Android runs from, Android's DSU state, `boot_b`'s size, whether a backup and a loader
  file are there, and whether `boot_b` holds the loader now.
- **备份 boot_b / Back up**: `boot_b` copied to `/sdcard/Documents/iOSBoot/boot_b-original.img` with its SHA-256;
  done once, an existing backup is never overwritten.
- **写入加载器 / Write the loader**: `/sdcard/Documents/iOSBoot/loader.img` (an Android boot image) written into
  `boot_b` and read back; only with a backup there.
- **恢复 boot_b / Restore**: the backup written back and checked.
- **切换到 iOS / Switch to iOS**: OFF since 0.3. In 0.2 it changed only the boot entries' flag bits -- but this phone's bootloader (Qualcomm, UFS) also keeps the slot in every _a/_b pair's type GUIDs and in the UFS boot LUN: it refused slot b, and its own switch back then swapped the GUIDs the wrong way round, so nothing booted until the unit's original GPT was written back. A switch has to be the bootloader's whole one, and slot b's firmware is not there on this phone. What 0.2 did, for the record: with the DSU there and `boot_b` holding the loader: both copies of the GPT
  checked, saved once (`gpt-*-original.bin`), `boot_b` made the boot slot (only the `boot` entries' bits: the
  firmware stays on slot a), read back, then a restart. The loader in `boot_b` sets slot a back as it starts, so the
  next start after iOS is Android's; had it not started, ABL would go back to a after 7 tries (`boot_b` is left not
  marked successful). `Gpt.java` is tested on a PC against a copy of the phone's tables (`test/GptTest.java`).

Built with the Android SDK's tools only (`build.sh`: aapt2, javac, d8, zipalign, apksigner), on GitHub Actions; the
APK is the run's artifact.
