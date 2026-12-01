# iOS Boot (Android, root)

The Android side of starting [hakios-alioth](https://github.com/xiongnemo/hakios-alioth)'s iOS on a Redmi K40 /
POCO F3 from the phone itself, without a computer. Needs root (Magisk).

0.1 touches one partition only, `boot_b` -- the boot slot Android does not run from:

- **状态 / Status**: the slot Android runs from, Android's DSU state, `boot_b`'s size, whether a backup and a loader
  file are there, and whether `boot_b` holds the loader now.
- **备份 boot_b / Back up**: `boot_b` copied to `/sdcard/Documents/iOSBoot/boot_b-original.img` with its SHA-256;
  done once, an existing backup is never overwritten.
- **写入加载器 / Write the loader**: `/sdcard/Documents/iOSBoot/loader.img` (an Android boot image) written into
  `boot_b` and read back; only with a backup there.
- **恢复 boot_b / Restore**: the backup written back and checked.
- **切换到 iOS / Switch to iOS**: not yet. It needs the loader that sets slot a back as soon as it starts, so that
  whatever happens in iOS the next start is Android's.

Built with the Android SDK's tools only (`build.sh`: aapt2, javac, d8, zipalign, apksigner), on GitHub Actions; the
APK is the run's artifact.
