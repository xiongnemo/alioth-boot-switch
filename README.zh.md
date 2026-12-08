[English](README.md) | 中文

# iOS Boot（Android，需要 root）

Redmi K40 / POCO F3 / 小米 Mi 11X 上的一个 Android 应用，打算做成不用电脑、在手机上直接启动
[hakios-alioth](https://github.com/xiongnemo/hakios-alioth) 的 iOS 16.5 的 Android 这一半。需要 root（Magisk），Android 11 或更新。
界面是中文的。

**0.3 还不能启动 iOS**：切换功能停用了（见下）。现在它做的是给 `boot_b`（Android 不用的那个启动槽）留一份备份，
把加载器镜像写进去，或者把备份写回去：

- **状态**：Android 从哪个槽启动、Android 的 DSU 状态、`boot_b` 的大小、备份和加载器文件在不在、`boot_b` 里现在是不是加载器。
- **备份 boot_b**：把 `boot_b` 复制到 `/sdcard/Documents/iOSBoot/boot_b-original.img`，带 SHA-256；只做一次，已有的备份不会被覆盖。
- **写入加载器**：把 `/sdcard/Documents/iOSBoot/loader.img`（一个 Android 启动镜像）写进 `boot_b` 并读回核对；有备份才能写。
- **恢复 boot_b**：把备份写回去并核对。
- **切换到 iOS**：0.3 起停用。

为什么停用：0.2 只改分区表里 boot 两项的槽位标志，就把 `boot_b` 设成启动槽。但这台手机的引导程序（高通，UFS）还把槽位记在
每对 _a/_b 分区的类型 GUID 和 UFS 的启动 LUN 里：它不肯从 b 槽启动，自己切回去时又把 GUID 换反了，结果两个槽都起不来，
最后靠电脑写回原来的分区表才恢复。要切换就得照引导程序那样整套切，而开发用的这台手机上 b 槽的固件不全。0.2 用的
`Gpt.java` 和它在电脑上的测试留在源码里。

## 安装

从 [Releases](https://github.com/xiongnemo/alioth-boot-switch/releases) 下载 `iosboot-<版本>.apk`，装到手机上
（`adb install iosboot-<版本>.apk`，或者在手机上打开这个文件）。Magisk 弹出 root 请求时允许。
发布版和 CI 编的版本用同一个密钥签名，新的可以直接覆盖安装旧的。

## 编译

`build.sh` 只用 Android SDK 自带的工具：aapt2、javac、d8、zipalign、apksigner，不用 Gradle；要设好 `ANDROID_HOME`，
还要一个 JDK。GitHub Actions 每次推送都在 Ubuntu 上用 JDK 17 跑一遍（APK 作为那次运行的产物保存，`out/iosboot-<版本>.apk`）；
打 `v<版本>` 标签时发布到 Releases。没有签名用的机密（`APK_KEYSTORE_B64`、`APK_KEYSTORE_PASS`）时用一次性的密钥签名。

`test/GptTest.java` 在电脑上拿手机分区表的副本测 `Gpt.java`（什么也不写）：
`javac -d out/test src/com/anzupop/android/iosboot/Gpt.java test/GptTest.java && java -cp out/test GptTest 目录`。

## 许可

还没有选定许可（没有 `LICENSE` 文件）。
