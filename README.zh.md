[English](README.md) | 中文

# iOS Boot（Android，需要 root）

Redmi K40 / POCO F3 / 小米 Mi 11X 上的一个 Android 应用：不用电脑、在手机上直接启动
[hakios-alioth](https://github.com/xiongnemo/hakios-alioth) 的 iOS 16.5（免电脑启动，也叫双启动）的 Android 这一半。
需要 root（Magisk），Android 11 或更新。界面有中文和英文：每次打开都跟着手机的语言走（中文就是中文，否则英文）；右上角的 **English** / **中文** 可以切换，应用开着时一直有效。

**状态（0.4，2026-12-23）：在一台手机上能用**（Redmi K40，PixelOS，Magisk 31.1）。用这个应用做过：备份；装上用这份备份做的
双启动镜像；普通重启（照常是 Android，Magisk 正常）；**启动 iOS**（只靠手机自己就把 iOS 带起来了，系统镜像来自 DSU）；在 iOS 里关机
（回到 Android；当时插着充电线）。在这之前只在内存里（`fastboot boot`）测过：重启信号（2026-12-15），镜像走 Android 的路、走 iOS 的路、
没有 iOS 包时回到 Android（2026-12-23）。还没试过：在手机上**恢复 boot_a**（和装上是同一种写入，只是写的是备份），以及被更新的 Magisk
修补过的 `boot_a` 做出来的镜像。

## 怎么工作的

双启动（[docs/alioth/dualboot.md](https://github.com/xiongnemo/hakios-alioth/blob/alioth/docs/alioth/dualboot.md)）让 `boot_a` 里还是 Android 自己的启动镜像——同样的头、Magisk 的 ramdisk、内核——只在内核没用到的第一页里加一小段
“尾巴”，在内核的槽里放 UEFI 和移植用的加载器，在分区的空闲处放 iOS 包（内核、根盘、启动参数）。每次开机都是 Android，跟以前一样。
只有用 `rtc` 这个原因重启时，引导程序才把这一次开机标成闹钟开机；尾巴看到了就改为启动 iOS（系统镜像用 Android 的 DSU 里那份）。
在 iOS 里关机或重启都会回到 Android（要真正关机，在 Android 里关）。不切换槽位，不写分区表，不碰别的分区。

## 它做什么

所有操作都是 root 下的 shell 命令；文件夹是 `/sdcard/Documents/iOSBoot`。

- **状态**：Android 从哪个槽启动、DSU 系统镜像装了没有、`boot_a` 里是什么（原样，或者双启动和它的规则、iOS 包——包的 SHA-256
  会核对）、备份、等着写入的镜像。
- **备份 boot_a**：把 `boot_a` 复制成 `boot_a-original.img`，带 SHA-256；只做一次，不会覆盖；`boot_a` 已经是双启动镜像时不做。
  双启动镜像就用这个文件来做。
- **装上双启动**：把 `boot_a-dualboot.img` 写进 `boot_a` 并读回核对。条件：清单 `boot_a-dualboot.json` 说它是用这份备份做的
  （SHA-256）；镜像和清单对得上；镜像自己的尾巴、规则、iOS 包都检查通过（强制 iOS 或 USB 模式的测试镜像不写）；`boot_a` 现在还是
  那份备份——或者已经是同一个镜像、只是 iOS 包不同，这时只换 iOS 包。
- **启动 iOS**：先检查尾巴和加载器会检查的东西（尾巴的参数、UEFI 在不在参数说的位置、iOS 包的头和 SHA-256），以及 DSU 装了没有，
  然后 `svc power reboot rtc`。
  万一加载器还是起不来 iOS，它会在屏幕上说原因，10 秒后重启回 Android。
- **恢复 boot_a**：把备份写回去并核对：回到只有 Android 的样子。
- **恢复 boot_b**：给 0.1–0.3 留下的 `boot_b` 备份用（0.4 不再用 `boot_b`）。

## 在电脑上做镜像

镜像里有苹果、小米和谷歌的文件，所以从来不公开发布：用你自己手机的 `boot_a`、用 hakios-alioth（`alioth` 分支）自己做
（细节见那份文档）：

1. 在应用里点 **备份 boot_a**，然后 `adb pull /sdcard/Documents/iOSBoot/boot_a-original.img`。
2. `LOADER_BOOTPART=1 bash devices/redmi-k40/build-loader.sh`，以及 `bash devices/redmi-k40/dualboot/build-tail.sh`。
3. `python3 devices/redmi-k40/tools/mkdualboot.py --boot boot_a-original.img --fd devices/redmi-k40/prebuilt/SILICIUM_UEFI.fd
   --loader out/redmi-k40/loader-bootpart.efi --tail out/redmi-k40/dualboot/tail.bin --bundle IOS-PAYLOAD.bin
   --label "名字" -o boot_a-dualboot.img --manifest boot_a-dualboot.json`，再用 `dualboot/check.py` 检查。
4. `adb push boot_a-dualboot.img boot_a-dualboot.json /sdcard/Documents/iOSBoot/`，然后在应用里点 **装上双启动**。

Magisk 更新时重新修补 `boot_a` 会保留尾巴，但会丢掉 iOS 包（应用会说出来，这时用 `rtc` 重启也只进 Android）；恢复或重新备份以后，
用新的 `boot_a` 重新做镜像。

**不用应用怎么撤销**：关机状态下按住音量下 + 电源进 fastboot，在电脑上 `fastboot flash boot_a boot_a-original.img`。
从头到尾只写过 `boot_a`，所以这样总能让手机回到原来的样子。

## 以前的版本

0.1–0.3 把加载器镜像写进 `boot_b`，0.2 还改分区表里 boot 两项的槽位标志，把 `boot_b` 设成启动槽。但这台手机的引导程序（高通，UFS）
还把槽位记在每对 _a/_b 分区的类型 GUID 和 UFS 的启动 LUN 里：它不肯从 b 槽启动，自己切回去时又把 GUID 换反了，结果两个槽都起不来，
最后靠电脑写回原来的分区表才恢复。0.3 停用了切换；0.4 用双启动取代了这条路。0.2 用的 `Gpt.java` 和它在电脑上的测试留在源码里。

## 安装

从 [Releases](https://github.com/xiongnemo/alioth-boot-switch/releases)（或者 CI 运行的产物）下载 `iosboot-<版本>.apk`，
装到手机上（`adb install iosboot-<版本>.apk`，或者在手机上打开这个文件）。Magisk 弹出 root 请求时允许。
发布版和 CI 编的版本用同一个密钥签名，新的可以直接覆盖安装旧的。

## 编译

`build.sh` 只用 Android SDK 自带的工具：aapt2、javac、d8、zipalign、apksigner，不用 Gradle；要设好 `ANDROID_HOME`，
还要一个 JDK。GitHub Actions 每次推送都在 Ubuntu 上用 JDK 17 跑一遍（APK 作为那次运行的产物保存，`out/iosboot-<版本>.apk`）；
打 `v<版本>` 标签时发布到 Releases。没有签名用的机密（`APK_KEYSTORE_B64`、`APK_KEYSTORE_PASS`）时用一次性的密钥签名。

电脑上的测试（什么也不写）：

- `test/DualBootTest.java` 拿镜像文件跑应用自己对 boot_a 的检查（`DualBoot.java`、`DualBootProbe.java`）：
  `javac -encoding UTF-8 -d out/test src/com/anzupop/android/iosboot/DualBoot*.java src/com/anzupop/android/iosboot/Lang.java
  test/DualBootTest.java && java -cp out/test DualBootTest stock.img:stock boot_a-dualboot.img:dual forced.img:forced`
  （加 `-Duser.language=zh` 看中文的说明）。
- `test/GptTest.java` 拿手机分区表的副本测 `Gpt.java`：
  `javac -d out/test src/com/anzupop/android/iosboot/Gpt.java test/GptTest.java && java -cp out/test GptTest 目录`。

## 许可

还没有选定许可（没有 `LICENSE` 文件）。
