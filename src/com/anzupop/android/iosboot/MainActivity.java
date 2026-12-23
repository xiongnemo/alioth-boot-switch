package com.anzupop.android.iosboot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Base64;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;

import static com.anzupop.android.iosboot.Lang.t;

/**
 * iOS Boot 0.4: the Android side of hakios-alioth's untethered ("dual") boot from boot_a (docs/alioth/dualboot.md).
 * boot_a keeps Android's own boot image -- the same header, Magisk ramdisk and kernel -- with a small tail in the
 * kernel's unused first page, the UEFI and the port's loader inside the kernel's slot, and the iOS bundle in the
 * partition's free space. Every start is Android as before; a restart with reason "rtc" (svc power reboot rtc) starts
 * iOS once, and shutting down or restarting iOS gives Android again.
 *
 * Every action is a root shell command (Magisk su). The only partition written is boot_a: the dual-boot image a PC
 * built from this very boot_a (its manifest names the input's SHA-256, which must be the backup's), or the backup
 * written back. 0.1-0.3's boot_b way is gone (README); a boot_b backup they left can still be written back.
 * The screen is in Chinese or English (Lang.java): the phone's language, or the button at the top.
 */
public class MainActivity extends Activity {
    static final String DIR = "/sdcard/Documents/iOSBoot";
    static final String PART = "/dev/block/by-name/boot_a";
    static final String BACKUP = DIR + "/boot_a-original.img";
    static final String IMAGE = DIR + "/boot_a-dualboot.img";
    static final String MANIFEST = DIR + "/boot_a-dualboot.json";
    static final String PART_B = "/dev/block/by-name/boot_b";
    static final String BACKUP_B = DIR + "/boot_b-original.img";

    TextView log;
    ScrollView scroll;
    final StringBuilder text = new StringBuilder();
    volatile boolean busy;

    /** One step of work off the UI thread: what it says, or an exception saying why it did nothing. */
    interface Step {
        String run() throws Exception;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // the language: the one chosen with the button, else the phone's (Lang's default)
        final SharedPreferences prefs = getSharedPreferences("iosboot", MODE_PRIVATE);
        String chosen = prefs.getString("lang", "");
        if ("zh".equals(chosen) || "en".equals(chosen)) {
            Lang.zh = "zh".equals(chosen);
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        box.addView(button(t("English", "中文"), new Runnable() {
            public void run() {
                if (busy) {
                    say(t("（先等上一个操作做完）\n", "(wait until the last action is done)\n"));
                    return;
                }
                prefs.edit().putString("lang", Lang.zh ? "en" : "zh").apply();
                Lang.zh = !Lang.zh;
                recreate();
            }
        }));

        TextView title = new TextView(this);
        title.setText(t("iOS Boot 0.4（免电脑启动）\n只写 boot_a 一个分区：电脑上用这台手机的 boot_a 做好的双启动镜像，或者写回备份。"
                        + "装上以后每次开机照常是 Android，点「启动 iOS」才进 iOS 一次。文件夹：",
                "iOS Boot 0.4 (starting iOS without a computer)\nOnly boot_a is written: the dual-boot image a PC built "
                        + "from this phone's boot_a, or the backup written back. Once installed, every start is still "
                        + "Android; \"Start iOS\" starts iOS once. Folder: ") + DIR);
        title.setTextSize(16);
        box.addView(title);

        // (anonymous classes, not lambdas: javac against android.jar alone has no LambdaMetafactory to link them to)
        box.addView(button(t("状态", "Status"), new Runnable() {
            public void run() {
                work(t("状态", "Status"), new Step() {
                    public String run() throws Exception { return status(); }
                });
            }
        }));
        box.addView(button(t("备份 boot_a（只做一次，不会覆盖已有的备份）", "Back up boot_a (once; an existing backup is never overwritten)"),
                new Runnable() {
                    public void run() {
                        work(t("备份 boot_a", "Back up boot_a"), new Step() {
                            public String run() throws Exception { return backup(); }
                        });
                    }
                }));
        box.addView(button(t("装上双启动（把 boot_a-dualboot.img 写进 boot_a）", "Install the dual boot (write boot_a-dualboot.img into boot_a)"),
                new Runnable() {
                    public void run() {
                        final Plan[] plan = new Plan[1];
                        checkThen(t("装上双启动", "Install the dual boot"), new Step() {
                            public String run() throws Exception {
                                plan[0] = installCheck();
                                return plan[0].question;
                            }
                        }, t("写入", "Write"), new Step() {
                            public String run() throws Exception { return install(plan[0]); }
                        });
                    }
                }));
        box.addView(button(t("启动 iOS（重启一次进 iOS）", "Start iOS (one restart into iOS)"), new Runnable() {
            public void run() {
                checkThen(t("启动 iOS", "Start iOS"), new Step() {
                    public String run() throws Exception { return startCheck(); }
                }, t("重启进 iOS", "Restart into iOS"), new Step() {
                    public String run() throws Exception { return start(); }
                });
            }
        }));
        box.addView(button(t("恢复 boot_a（写回备份，去掉双启动）", "Restore boot_a (write the backup back, no dual boot)"),
                new Runnable() {
                    public void run() {
                        final String[] sum = new String[1];
                        checkThen(t("恢复 boot_a", "Restore boot_a"), new Step() {
                            public String run() throws Exception {
                                sum[0] = restoreCheck(BACKUP, PART);
                                return t("把备份写回 boot_a？\n\n写回以后就是装双启动之前的样子：只有 Android。",
                                        "Write the backup back into boot_a?\n\nThen it is as it was before the dual boot: Android only.");
                            }
                        }, t("恢复", "Restore"), new Step() {
                            public String run() throws Exception { return restore(BACKUP, PART, sum[0]); }
                        });
                    }
                }));
        box.addView(button(t("恢复 boot_b（0.1–0.3 留下的备份）", "Restore boot_b (the backup 0.1-0.3 left)"), new Runnable() {
            public void run() {
                final String[] sum = new String[1];
                checkThen(t("恢复 boot_b", "Restore boot_b"), new Step() {
                    public String run() throws Exception {
                        sum[0] = restoreCheck(BACKUP_B, PART_B);
                        return t("把 0.1–0.3 留下的备份写回 boot_b？（0.4 不再用 boot_b）",
                                "Write the backup 0.1-0.3 left back into boot_b? (0.4 does not use boot_b)");
                    }
                }, t("恢复", "Restore"), new Step() {
                    public String run() throws Exception { return restore(BACKUP_B, PART_B, sum[0]); }
                });
            }
        }));

        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        log.setPadding(0, pad, 0, 0);
        box.addView(log);

        scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
        work(t("状态", "Status"), new Step() {
            public String run() throws Exception { return status(); }
        });
    }

    Button button(String label, final Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { action.run(); }
        });
        return b;
    }

    void say(final String s) {
        runOnUiThread(new Runnable() {
            public void run() {
                text.append(s);
                log.setText(text);
                // (the newest lines in view: the log is below seven buttons)
                scroll.post(new Runnable() {
                    public void run() { scroll.fullScroll(View.FOCUS_DOWN); }
                });
            }
        });
    }

    /** One job at a time: two writes must never run together. */
    boolean claim(String what) {
        synchronized (this) {
            if (busy) {
                say(t("（「" + what + "」没开始：上一个操作还没做完）\n", "(\"" + what + "\" not started: the last action is not done yet)\n"));
                return false;
            }
            busy = true;
            return true;
        }
    }

    void work(final String what, final Step step) {
        if (!claim(what)) {
            return;
        }
        say("== " + what + "\n");
        runStep(step);
    }

    void runStep(final Step step) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    say(step.run());
                } catch (Exception e) {
                    say(t("!!! 没做：", "!!! Not done: ") + e.getMessage() + "\n");
                } finally {
                    busy = false;
                }
            }
        }).start();
    }

    /** check off the UI thread; its answer is the question; yes -> act (the job stays claimed until act is done). */
    void checkThen(final String what, final Step check, final String yes, final Step act) {
        if (!claim(what)) {
            return;
        }
        say("== " + what + t("（先检查）\n", " (checking first)\n"));
        new Thread(new Runnable() {
            public void run() {
                final String q;
                try {
                    q = check.run();
                } catch (Exception e) {
                    say(t("!!! 没做：", "!!! Not done: ") + e.getMessage() + "\n");
                    busy = false;
                    return;
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        new AlertDialog.Builder(MainActivity.this).setMessage(q).setCancelable(false)
                                .setPositiveButton(yes, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) { runStep(act); }
                                })
                                .setNegativeButton(t("取消", "Cancel"), new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) {
                                        say(t("（取消了，什么都没写）\n", "(cancelled, nothing written)\n"));
                                        busy = false;
                                    }
                                })
                                .show();
                    }
                });
            }
        }).start();
    }

    /* ---- what is there ---- */

    String status() throws Exception {
        StringBuilder o = new StringBuilder();
        String slot = sh("getprop ro.boot.slot_suffix").text.trim();
        o.append(t("当前槽位：", "Slot Android runs from: ")).append(slot)
                .append("_a".equals(slot) ? "\n" : t("（双启动只在 a 槽上：这里什么都不能做）\n", " (the dual boot is on slot a only: nothing can be done here)\n"));
        String dsu = sh("gsi_tool status 2>&1").text;
        o.append(t("DSU（iOS 的系统镜像在里面）：", "DSU (iOS's system image is in it): "))
                .append(dsu.contains("installed: system_gsi") ? t("装了", "installed") : t("没装", "not installed"))
                .append(t("（", " (")).append(firstLine(dsu)).append(t("）\n", ")\n"));
        long size = size(PART, true);
        o.append(t("boot_a：", "boot_a: ")).append(size).append(t(" 字节\n", " bytes\n"));
        DualBootProbe.Result r = DualBootProbe.probe(reader(PART, true), true);
        o.append(r.text);
        o.append(r.canStart() ? t("→ 可以启动 iOS\n", "→ iOS can start\n")
                : t("→ 现在不能启动 iOS：", "→ iOS cannot start now: ") + r.whyNot + "\n");
        if (exists(BACKUP)) {
            String want = savedSum(BACKUP);
            o.append(t("boot_a 的备份：有，SHA-256 ", "Backup of boot_a: there, SHA-256 ")).append(brief(want));
            o.append(want.equals(shaFile(PART)) ? t("；boot_a 现在就是它（原样）\n", "; boot_a is this now (as it was)\n")
                    : t("；boot_a 现在和它不一样\n", "; boot_a differs from it now\n"));
        } else {
            o.append(t("boot_a 的备份：还没有（先点「备份 boot_a」）\n", "Backup of boot_a: none yet (tap \"Back up boot_a\" first)\n"));
        }
        if (exists(IMAGE) && exists(MANIFEST)) {
            JSONObject m = manifest();
            o.append(t("双启动镜像：有，用 SHA-256 ", "Dual-boot image: there, built from the boot_a of SHA-256 "))
                    .append(brief(m.getJSONObject("input").optString("sha256")))
                    .append(t(" 的 boot_a 做的", ""));
            if (m.has("bundle")) {
                o.append(t("，iOS 包「", ", iOS bundle \"")).append(m.getJSONObject("bundle").optString("label"))
                        .append(t("」", "\""));
            }
            o.append('\n');
        } else {
            o.append(t("双启动镜像：没有（电脑上做好以后，把 boot_a-dualboot.img 和 boot_a-dualboot.json 放进 ",
                    "Dual-boot image: none (once a PC made it, put boot_a-dualboot.img and boot_a-dualboot.json into "))
                    .append(DIR).append(t("）\n", ")\n"));
        }
        if (exists(BACKUP_B)) {
            o.append(t("（0.1–0.3 留下的 boot_b 备份还在，可以「恢复 boot_b」）\n",
                    "(the boot_b backup 0.1-0.3 left is still there: \"Restore boot_b\" writes it back)\n"));
        }
        return o.toString();
    }

    /* ---- the backup: once, only of a boot_a that is not dual-boot already ---- */

    String backup() throws Exception {
        requireSlotA();
        if (exists(BACKUP)) {
            return t("已经有备份了，不覆盖：", "There is a backup already; it is not overwritten: ") + BACKUP + "\n";
        }
        if (!"ANDROID!".equals(new String(readAt(PART, 0, 8), "US-ASCII"))) {
            throw new Exception(t("boot_a 开头不是 ANDROID!，不是启动镜像：不备份",
                    "boot_a does not start with ANDROID!, so it is not a boot image: no backup"));
        }
        if (DualBoot.tail(readAt(PART, DualBoot.PAGE, DualBoot.PAGE)) != null) {
            throw new Exception(t("boot_a 里已经是双启动了，这时备份的就不是原来的 boot_a（原来的那份是电脑上做镜像用的那份）",
                    "boot_a holds the dual boot already, so this would not back up the original (that is the one the "
                            + "image was built from on the PC)"));
        }
        must("mkdir -p " + DIR, t("建文件夹", "making the folder"));
        must("dd if=" + PART + " of=" + BACKUP + ".tmp bs=4M 2>/dev/null", t("复制 boot_a", "copying boot_a"));
        String a = shaFile(BACKUP + ".tmp"), b = shaFile(PART);
        if (!a.equals(b)) {
            sh("rm -f " + BACKUP + ".tmp");
            throw new Exception(t("备份和分区不一致，已删掉，再试一次", "the copy and the partition differ; the copy was removed, try again"));
        }
        must("echo " + a + " > " + BACKUP + ".sha256 && mv " + BACKUP + ".tmp " + BACKUP, t("保存备份", "saving the backup"));
        return t("备份完成，和分区一致：", "Backed up, the same as the partition: ") + a + "\n"
                + t("电脑上用它做双启动镜像（mkdualboot.py --boot 这个文件）：", "On the PC, build the dual-boot image from it (mkdualboot.py --boot this file): ")
                + "adb pull " + BACKUP + "\n";
    }

    /* ---- installing: the image must be built from the backup, and boot_a must still be the backup ---- */

    static final class Plan {
        String question, before, outSha;
        boolean update;
    }

    Plan installCheck() throws Exception {
        requireSlotA();
        if (!exists(IMAGE) || !exists(MANIFEST)) {
            throw new Exception(t("没有 " + IMAGE + " 和 " + MANIFEST + "（电脑上 mkdualboot.py 做的镜像和清单）",
                    "no " + IMAGE + " and " + MANIFEST + " (the image and manifest mkdualboot.py made on a PC)"));
        }
        JSONObject m = manifest();
        long size = size(PART, true);
        if (!"boot_a".equals(m.optString("part"))) {
            throw new Exception(t("清单说这个镜像是给 " + m.optString("part") + " 的", "the manifest says this image is for " + m.optString("part")));
        }
        int rules = m.optInt("rules", -1);
        if (!DualBoot.rulesOkToKeep(rules)) {
            throw new Exception(t("清单里的规则：", "the manifest's rules: ") + DualBoot.describeRules(rules)
                    + t("——这种镜像不能写进分区", " -- such an image must not be written into the partition"));
        }
        JSONArray names = m.optJSONArray("xnup_entries");
        String entries = names == null ? "" : names.toString();
        if (entries.contains("\"usb\"")) {
            throw new Exception(t("这个镜像的加载器先等电脑（USB 模式）：测试用的，不写", "this image's loader waits for a PC first (USB mode): a test image, not written"));
        }
        if (!m.has("bundle") || !entries.contains("\"bundle\"")) {
            throw new Exception(t("镜像里没有 iOS 包（做的时候没给 --bundle）", "the image has no iOS bundle (it was made without --bundle)"));
        }
        JSONObject out = m.getJSONObject("output"), in = m.getJSONObject("input");
        long imgSize = size(IMAGE, false);
        if (out.getLong("size") != size || imgSize != size) {
            throw new Exception(t("镜像 " + imgSize + " 字节，boot_a " + size + " 字节：不一样大",
                    "the image is " + imgSize + " bytes, boot_a " + size + ": not the same size"));
        }
        // the image itself: the same checks as the partition gets before iOS starts
        DualBootProbe.Result r = DualBootProbe.probe(reader(IMAGE, false), true);
        if (!r.canStart() || r.rules != rules) {
            throw new Exception(t("镜像本身不对：", "the image itself is not right: ")
                    + (r.whyNot != null ? r.whyNot : t("规则和清单不一样", "its rules differ from the manifest's")));
        }
        String imgSha = shaFile(IMAGE);
        if (!imgSha.equals(out.getString("sha256"))) {
            throw new Exception(t("镜像文件的 SHA-256 和清单不一样（没传完整？）", "the image file's SHA-256 is not the manifest's (not copied whole?)"));
        }
        if (!exists(BACKUP)) {
            throw new Exception(t("先「备份 boot_a」（镜像要用这份备份来做）", "first \"Back up boot_a\" (the image is to be built from that backup)"));
        }
        String backupSha = shaFile(BACKUP);
        if (!backupSha.equals(savedSum(BACKUP))) {
            throw new Exception(t("备份文件和当时记下的 SHA-256 不一样了：备份坏了，不动",
                    "the backup no longer matches the SHA-256 saved with it: the backup is damaged, nothing done"));
        }
        if (!backupSha.equals(in.getString("sha256"))) {
            throw new Exception(t("镜像不是用这份备份做的（清单的输入 ", "the image was not built from this backup (the manifest's input ")
                    + brief(in.getString("sha256")) + t("，备份 ", ", the backup ") + brief(backupSha) + t("）", ")"));
        }
        // boot_a now: the backup (the first time), or this image's Android part already (only the iOS bundle changes)
        Plan p = new Plan();
        p.before = shaFile(PART);
        p.outSha = imgSha;
        if (p.before.equals(imgSha)) {
            throw new Exception(t("boot_a 里已经就是这个镜像了，不用再写", "boot_a holds this image already: nothing to write"));
        }
        if (!p.before.equals(backupSha)) {
            long b = r.bundleOffset;
            p.update = shaRange(PART, 0, b).equals(shaRange(IMAGE, 0, b))
                    && shaRange(PART, size - DualBoot.PAGE, DualBoot.PAGE).equals(shaRange(IMAGE, size - DualBoot.PAGE, DualBoot.PAGE));
            if (!p.update) {
                throw new Exception(t("boot_a 现在既不是备份那份，也不是这个镜像的 Android 部分（Magisk 或系统更新改过 boot_a？）："
                                + "先「恢复 boot_a」，或者用现在的 boot_a 重新做镜像",
                        "boot_a is now neither the backup nor this image's Android part (did Magisk or a system update "
                                + "change it?): \"Restore boot_a\" first, or build the image again from boot_a as it is"));
            }
        }
        p.question = (p.update ? t("只换 boot_a 里的 iOS 包？", "Replace only the iOS bundle in boot_a?")
                : t("把双启动镜像写进 boot_a？", "Write the dual-boot image into boot_a?"))
                + t("\n\niOS 包「", "\n\niOS bundle \"") + r.bundle.label + t("」，", "\", ") + r.bundle.size + t(" 字节。\n", " bytes.\n")
                + t("写完以后每次开机照常是 Android；点「启动 iOS」才进 iOS 一次。\n",
                        "After that every start is still Android; \"Start iOS\" starts iOS once.\n")
                + t("随时可以用「恢复 boot_a」写回原样。万一 Android 起不来：关机后按住音量下 + 电源进 fastboot，"
                                + "在电脑上 fastboot flash boot_a 这份备份。",
                        "\"Restore boot_a\" writes the original back at any time. Should Android not start: from "
                                + "power-off hold vol-down + power for fastboot, and on a PC fastboot flash boot_a this backup.");
        return p;
    }

    String install(Plan p) throws Exception {
        // (the question may have stood open a while: boot_a must still be what was checked)
        if (!shaFile(PART).equals(p.before)) {
            throw new Exception(t("boot_a 在问你的时候变了：没写", "boot_a changed while the question was open: nothing written"));
        }
        // (a block device can be set read-only -- BLKROSET; Magisk clears it at start, this makes sure)
        sh("blockdev --setrw " + PART + "; dd if=" + IMAGE + " of=" + PART + " bs=4M conv=fsync 2>/dev/null; sync");
        String got = shaFile(PART);
        if (!got.equals(p.outSha)) {
            return t("!!! 读回来和镜像不一致：现在就点「恢复 boot_a」，恢复好之前不要重启\n",
                    "!!! boot_a read back differs from the image: tap \"Restore boot_a\" now, and do not restart before it is done\n");
        }
        return t("写好了，读回来和镜像一致：", "Written; read back, it is the image: ") + brief(got)
                + (p.update ? t("（只换了 iOS 包）", " (only the iOS bundle changed)") : "") + "\n"
                + t("Android 照常启动；要进 iOS 就点「启动 iOS」。\n", "Android starts as before; for iOS, tap \"Start iOS\".\n");
    }

    /* ---- starting iOS: what the loader will check, checked here first; then the one restart that means iOS ---- */

    String startCheck() throws Exception {
        requireSlotA();
        DualBootProbe.Result r = DualBootProbe.probe(reader(PART, true), true);
        if (!r.canStart()) {
            throw new Exception(r.whyNot);
        }
        String dsu = sh("gsi_tool status 2>&1").text;
        if (!dsu.contains("installed: system_gsi")) {
            throw new Exception(t("Android 里没有装 DSU 系统镜像（iOS 的系统在那里）：gsi_tool status 说「", "Android has no DSU system image installed (iOS's system is there): gsi_tool status says \"")
                    + firstLine(dsu) + t("」", "\""));
        }
        return t("重启一次进 iOS？\n\niOS 包「", "Restart into iOS once?\n\niOS bundle \"") + r.bundle.label
                + t("」（SHA-256 刚核对过）。\n", "\" (its SHA-256 just checked).\n")
                + t("在 iOS 里关机或重启，或者 iOS 起不来（加载器会在屏幕上说原因，10 秒后重启），都会回到 Android。",
                        "Shutting down or restarting in iOS gives Android again, and so does a start that fails (the "
                                + "loader then says why on the screen and restarts after 10 seconds).");
    }

    String start() throws Exception {
        say(t("3 秒后重启进 iOS…\n", "Restarting into iOS in 3 seconds...\n"));
        Thread.sleep(3000);
        // PixelOS writes restart reason 3 for "rtc"; the bootloader turns it into androidboot.alarmboot=true for this
        // one start, and boot_a's tail goes to iOS only then
        must("svc power reboot rtc", t("重启", "restarting"));
        return "";
    }

    /* ---- restoring a backup ---- */

    String restoreCheck(String backup, String part) throws Exception {
        if (!exists(backup)) {
            throw new Exception(t("没有备份 ", "no backup ") + backup);
        }
        long size = size(part, true);
        if (size(backup, false) != size) {
            throw new Exception(t("备份和分区不一样大", "the backup and the partition differ in size"));
        }
        String sum = shaFile(backup);
        if (!sum.equals(savedSum(backup))) {
            throw new Exception(t("备份文件和当时记下的 SHA-256 不一样了：备份坏了，不写",
                    "the backup no longer matches the SHA-256 saved with it: the backup is damaged, not written"));
        }
        if (sum.equals(shaFile(part))) {
            throw new Exception(t("分区里已经就是备份，不用写", "the partition holds the backup already: nothing to write"));
        }
        return sum;
    }

    String restore(String backup, String part, String sum) throws Exception {
        sh("blockdev --setrw " + part + "; dd if=" + backup + " of=" + part + " bs=4M conv=fsync 2>/dev/null; sync");
        String got = shaFile(part);
        if (!got.equals(sum)) {
            return t("!!! 写回去以后和备份不一致：再点一次恢复；不行就在 fastboot 里用电脑写这份备份，在那之前不要重启\n",
                    "!!! after the write the partition differs from the backup: tap Restore again; if that fails, write "
                            + "the backup from a PC in fastboot, and do not restart before\n");
        }
        return t("恢复好了，和备份一致：", "Restored, the same as the backup: ") + brief(got) + "\n";
    }

    /* ---- reading through su ---- */

    void requireSlotA() throws Exception {
        String slot = sh("getprop ro.boot.slot_suffix").text.trim();
        if (!"_a".equals(slot)) {
            throw new Exception(t("Android 现在从 " + slot + " 槽启动：双启动只在 a 槽上",
                    "Android runs from slot " + slot + " now: the dual boot is on slot a only"));
        }
    }

    static JSONObject manifest() throws Exception {
        return new JSONObject(must("cat " + MANIFEST, t("读清单", "reading the manifest")));
    }

    static DualBootProbe.Reader reader(final String path, final boolean block) {
        return new DualBootProbe.Reader() {
            public long size() throws Exception { return MainActivity.size(path, block); }

            public byte[] read(long off, int len) throws Exception { return readAt(path, off, len); }

            public String sha256(long off, long len) throws Exception { return shaRange(path, off, len); }
        };
    }

    static long size(String path, boolean block) throws Exception {
        return Long.parseLong(must((block ? "blockdev --getsize64 " : "stat -c %s ") + path,
                t("读 " + path + " 的大小", "reading the size of " + path)).trim());
    }

    static boolean exists(String path) {
        return sh("[ -f " + path + " ] && echo yes").text.contains("yes");
    }

    static byte[] readAt(String path, long off, int len) throws Exception {
        long first = off / DualBoot.PAGE, count = (off % DualBoot.PAGE + len + DualBoot.PAGE - 1) / DualBoot.PAGE;
        String b64 = must("dd if=" + path + " bs=4096 skip=" + first + " count=" + count + " 2>/dev/null | base64 -w 0",
                t("读 ", "reading ") + path);
        byte[] d = Base64.decode(b64.trim(), Base64.DEFAULT);
        int at = (int) (off % DualBoot.PAGE);
        if (d.length <= at) {
            return new byte[0];
        }
        return Arrays.copyOfRange(d, at, at + Math.min(len, d.length - at));
    }

    static String shaRange(String path, long off, long len) throws Exception {
        if (off % DualBoot.PAGE != 0) {
            throw new Exception(t("SHA-256 的起点要 4 KiB 对齐", "a SHA-256's start must be 4 KiB aligned"));
        }
        return sum(must("dd if=" + path + " bs=4096 skip=" + off / DualBoot.PAGE + " count="
                + (len + DualBoot.PAGE - 1) / DualBoot.PAGE + " 2>/dev/null | head -c " + len + " | sha256sum",
                t("读 ", "reading ") + path));
    }

    static String shaFile(String path) throws Exception {
        return sum(must("sha256sum " + path, t("读 ", "reading ") + path));
    }

    /** The SHA-256 saved next to a backup when it was made. */
    static String savedSum(String path) throws Exception {
        return sum(must("cat " + path + ".sha256", t("读 ", "reading ") + path + ".sha256"));
    }

    static String sum(String out) throws Exception {
        String s = out.trim().split("\\s+")[0];
        if (!s.matches("[0-9a-f]{64}")) {
            throw new Exception(t("不是 SHA-256：", "not a SHA-256: ") + out.trim());
        }
        return s;
    }

    static String brief(String sha) {
        return sha.length() > 16 ? sha.substring(0, 16) + "…" : sha;
    }

    static String firstLine(String s) {
        String t = s.trim();
        int n = t.indexOf('\n');
        return n < 0 ? t : t.substring(0, n);
    }

    static final class Out {
        final String text;
        final int rc;

        Out(String text, int rc) {
            this.text = text;
            this.rc = rc;
        }
    }

    static Out sh(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) {
                sb.append(l).append('\n');
            }
            return new Out(sb.toString(), p.waitFor());
        } catch (Exception e) {
            return new Out(t("没法执行 su（没有 root，或者 Magisk 拒绝了）：", "su could not run (no root, or Magisk refused): ") + e + "\n", -1);
        }
    }

    static String must(String cmd, String what) throws Exception {
        Out o = sh(cmd);
        if (o.rc != 0) {
            throw new Exception(what + t("失败（退出码 ", " failed (exit code ") + o.rc + t("）：", "): ") + o.text.trim());
        }
        return o.text;
    }
}
