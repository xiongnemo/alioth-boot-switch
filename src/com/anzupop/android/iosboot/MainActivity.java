package com.anzupop.android.iosboot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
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

/**
 * iOS Boot 0.4: the Android side of hakios-alioth's untethered ("dual") boot from boot_a (docs/alioth/dualboot.md).
 * boot_a keeps Android's own boot image -- the same header, Magisk ramdisk and kernel -- with a small tail in the
 * kernel's unused first page, the UEFI and the port's loader inside the kernel's slot, and the iOS bundle in the
 * partition's free space. Every start is Android as before; a restart with reason "rtc" (svc power reboot rtc) starts
 * iOS once, and restarting iOS gives Android again.
 *
 * Every action is a root shell command (Magisk su). The only partition written is boot_a: the dual-boot image a PC
 * built from this very boot_a (its manifest names the input's SHA-256, which must be the backup's), or the backup
 * written back. 0.1-0.3's boot_b way is gone (README); a boot_b backup they left can still be written back.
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
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("iOS Boot 0.4（免电脑启动）\n只写 boot_a 一个分区：电脑上用这台手机的 boot_a 做好的双启动镜像，或者写回备份。"
                + "装上以后每次开机照常是 Android，点「启动 iOS」才进 iOS 一次。文件夹：" + DIR);
        title.setTextSize(16);
        box.addView(title);

        // (anonymous classes, not lambdas: javac against android.jar alone has no LambdaMetafactory to link them to)
        box.addView(button("状态", new Runnable() {
            public void run() {
                work("状态", new Step() {
                    public String run() throws Exception { return status(); }
                });
            }
        }));
        box.addView(button("备份 boot_a（只做一次，不会覆盖已有的备份）", new Runnable() {
            public void run() {
                work("备份 boot_a", new Step() {
                    public String run() throws Exception { return backup(); }
                });
            }
        }));
        box.addView(button("装上双启动（把 boot_a-dualboot.img 写进 boot_a）", new Runnable() {
            public void run() {
                final Plan[] plan = new Plan[1];
                checkThen("装上双启动", new Step() {
                    public String run() throws Exception {
                        plan[0] = installCheck();
                        return plan[0].question;
                    }
                }, "写入", new Step() {
                    public String run() throws Exception { return install(plan[0]); }
                });
            }
        }));
        box.addView(button("启动 iOS（重启一次进 iOS）", new Runnable() {
            public void run() {
                checkThen("启动 iOS", new Step() {
                    public String run() throws Exception { return startCheck(); }
                }, "重启进 iOS", new Step() {
                    public String run() throws Exception { return start(); }
                });
            }
        }));
        box.addView(button("恢复 boot_a（写回备份，去掉双启动）", new Runnable() {
            public void run() {
                final String[] sum = new String[1];
                checkThen("恢复 boot_a", new Step() {
                    public String run() throws Exception {
                        sum[0] = restoreCheck(BACKUP, PART);
                        return "把备份写回 boot_a？\n\n写回以后就是装双启动之前的样子：只有 Android。";
                    }
                }, "恢复", new Step() {
                    public String run() throws Exception { return restore(BACKUP, PART, sum[0]); }
                });
            }
        }));
        box.addView(button("恢复 boot_b（0.1–0.3 留下的备份）", new Runnable() {
            public void run() {
                final String[] sum = new String[1];
                checkThen("恢复 boot_b", new Step() {
                    public String run() throws Exception {
                        sum[0] = restoreCheck(BACKUP_B, PART_B);
                        return "把 0.1–0.3 留下的备份写回 boot_b？（0.4 不再用 boot_b）";
                    }
                }, "恢复", new Step() {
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
        work("状态", new Step() {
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
                // (the newest lines in view: the log is below six buttons)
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
                say("（「" + what + "」没开始：上一个操作还没做完）\n");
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
                    say("!!! 没做：" + e.getMessage() + "\n");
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
        say("== " + what + "（先检查）\n");
        new Thread(new Runnable() {
            public void run() {
                final String q;
                try {
                    q = check.run();
                } catch (Exception e) {
                    say("!!! 没做：" + e.getMessage() + "\n");
                    busy = false;
                    return;
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        new AlertDialog.Builder(MainActivity.this).setMessage(q).setCancelable(false)
                                .setPositiveButton(yes, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) { runStep(act); }
                                })
                                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) {
                                        say("（取消了，什么都没写）\n");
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
        o.append("当前槽位：").append(slot).append("_a".equals(slot) ? "\n" : "（双启动只在 a 槽上：这里什么都不能做）\n");
        String dsu = sh("gsi_tool status 2>&1").text;
        o.append("DSU（iOS 的系统镜像在里面）：").append(dsu.contains("installed: system_gsi") ? "装了" : "没装")
                .append("（").append(firstLine(dsu)).append("）\n");
        long size = size(PART, true);
        o.append("boot_a：").append(size).append(" 字节\n");
        DualBootProbe.Result r = DualBootProbe.probe(reader(PART, true), true);
        o.append(r.text);
        o.append(r.canStart() ? "→ 可以启动 iOS\n" : "→ 现在不能启动 iOS：" + r.whyNot + "\n");
        if (exists(BACKUP)) {
            String want = savedSum(BACKUP);
            o.append("boot_a 的备份：有，SHA-256 ").append(brief(want));
            o.append(want.equals(shaFile(PART)) ? "；boot_a 现在就是它（原样）\n" : "；boot_a 现在和它不一样\n");
        } else {
            o.append("boot_a 的备份：还没有（先点「备份 boot_a」）\n");
        }
        if (exists(IMAGE) && exists(MANIFEST)) {
            JSONObject m = manifest();
            o.append("双启动镜像：有，用 SHA-256 ").append(brief(m.getJSONObject("input").optString("sha256")))
                    .append(" 的 boot_a 做的");
            if (m.has("bundle")) {
                o.append("，iOS 包「").append(m.getJSONObject("bundle").optString("label")).append("」");
            }
            o.append('\n');
        } else {
            o.append("双启动镜像：没有（电脑上做好以后，把 boot_a-dualboot.img 和 boot_a-dualboot.json 放进 ")
                    .append(DIR).append("）\n");
        }
        if (exists(BACKUP_B)) {
            o.append("（0.1–0.3 留下的 boot_b 备份还在，可以「恢复 boot_b」）\n");
        }
        return o.toString();
    }

    /* ---- the backup: once, only of a boot_a that is not dual-boot already ---- */

    String backup() throws Exception {
        requireSlotA();
        if (exists(BACKUP)) {
            return "已经有备份了，不覆盖：" + BACKUP + "\n";
        }
        if (!"ANDROID!".equals(new String(readAt(PART, 0, 8), "US-ASCII"))) {
            throw new Exception("boot_a 开头不是 ANDROID!，不是启动镜像：不备份");
        }
        if (DualBoot.tail(readAt(PART, DualBoot.PAGE, DualBoot.PAGE)) != null) {
            throw new Exception("boot_a 里已经是双启动了，这时备份的就不是原来的 boot_a（原来的那份是电脑上做镜像用的那份）");
        }
        must("mkdir -p " + DIR, "建文件夹");
        must("dd if=" + PART + " of=" + BACKUP + ".tmp bs=4M 2>/dev/null", "复制 boot_a");
        String a = shaFile(BACKUP + ".tmp"), b = shaFile(PART);
        if (!a.equals(b)) {
            sh("rm -f " + BACKUP + ".tmp");
            throw new Exception("备份和分区不一致，已删掉，再试一次");
        }
        must("echo " + a + " > " + BACKUP + ".sha256 && mv " + BACKUP + ".tmp " + BACKUP, "保存备份");
        return "备份完成，和分区一致：" + a + "\n电脑上用它做双启动镜像（mkdualboot.py --boot 这个文件）：adb pull " + BACKUP + "\n";
    }

    /* ---- installing: the image must be built from the backup, and boot_a must still be the backup ---- */

    static final class Plan {
        String question, before, outSha;
        boolean update;
    }

    Plan installCheck() throws Exception {
        requireSlotA();
        if (!exists(IMAGE) || !exists(MANIFEST)) {
            throw new Exception("没有 " + IMAGE + " 和 " + MANIFEST + "（电脑上 mkdualboot.py 做的镜像和清单）");
        }
        JSONObject m = manifest();
        long size = size(PART, true);
        if (!"boot_a".equals(m.optString("part"))) {
            throw new Exception("清单说这个镜像是给 " + m.optString("part") + " 的");
        }
        int rules = m.optInt("rules", -1);
        if (!DualBoot.rulesOkToKeep(rules)) {
            throw new Exception("清单里的规则：" + DualBoot.describeRules(rules) + "——这种镜像不能写进分区");
        }
        JSONArray names = m.optJSONArray("xnup_entries");
        String entries = names == null ? "" : names.toString();
        if (entries.contains("\"usb\"")) {
            throw new Exception("这个镜像的加载器先等电脑（USB 模式）：测试用的，不写");
        }
        if (!m.has("bundle") || !entries.contains("\"bundle\"")) {
            throw new Exception("镜像里没有 iOS 包（做的时候没给 --bundle）");
        }
        JSONObject out = m.getJSONObject("output"), in = m.getJSONObject("input");
        long imgSize = size(IMAGE, false);
        if (out.getLong("size") != size || imgSize != size) {
            throw new Exception("镜像 " + imgSize + " 字节，boot_a " + size + " 字节：不一样大");
        }
        // the image itself: the same checks as the partition gets before iOS starts
        DualBootProbe.Result r = DualBootProbe.probe(reader(IMAGE, false), true);
        if (!r.canStart() || r.rules != rules) {
            throw new Exception("镜像本身不对：" + (r.whyNot != null ? r.whyNot : "规则和清单不一样"));
        }
        String imgSha = shaFile(IMAGE);
        if (!imgSha.equals(out.getString("sha256"))) {
            throw new Exception("镜像文件的 SHA-256 和清单不一样（没传完整？）");
        }
        if (!exists(BACKUP)) {
            throw new Exception("先「备份 boot_a」（镜像要用这份备份来做）");
        }
        String backupSha = shaFile(BACKUP);
        if (!backupSha.equals(savedSum(BACKUP))) {
            throw new Exception("备份文件和当时记下的 SHA-256 不一样了：备份坏了，不动");
        }
        if (!backupSha.equals(in.getString("sha256"))) {
            throw new Exception("镜像不是用这份备份做的（清单的输入 " + brief(in.getString("sha256")) + "，备份 "
                    + brief(backupSha) + "）");
        }
        // boot_a now: the backup (the first time), or this image's Android part already (only the iOS bundle changes)
        Plan p = new Plan();
        p.before = shaFile(PART);
        p.outSha = imgSha;
        if (p.before.equals(imgSha)) {
            throw new Exception("boot_a 里已经就是这个镜像了，不用再写");
        }
        if (!p.before.equals(backupSha)) {
            long b = r.bundleOffset;
            p.update = shaRange(PART, 0, b).equals(shaRange(IMAGE, 0, b))
                    && shaRange(PART, size - DualBoot.PAGE, DualBoot.PAGE).equals(shaRange(IMAGE, size - DualBoot.PAGE, DualBoot.PAGE));
            if (!p.update) {
                throw new Exception("boot_a 现在既不是备份那份，也不是这个镜像的 Android 部分（Magisk 或系统更新改过 boot_a？）："
                        + "先「恢复 boot_a」，或者用现在的 boot_a 重新做镜像");
            }
        }
        p.question = (p.update ? "只换 boot_a 里的 iOS 包？" : "把双启动镜像写进 boot_a？")
                + "\n\niOS 包「" + r.bundle.label + "」，" + r.bundle.size + " 字节。\n"
                + "写完以后每次开机照常是 Android；点「启动 iOS」才进 iOS 一次。\n"
                + "随时可以用「恢复 boot_a」写回原样。万一 Android 起不来：关机后按住音量下 + 电源进 fastboot，"
                + "在电脑上 fastboot flash boot_a 这份备份。";
        return p;
    }

    String install(Plan p) throws Exception {
        // (the question may have stood open a while: boot_a must still be what was checked)
        if (!shaFile(PART).equals(p.before)) {
            throw new Exception("boot_a 在问你的时候变了：没写");
        }
        // (a block device can be set read-only -- BLKROSET; Magisk clears it at start, this makes sure)
        sh("blockdev --setrw " + PART + "; dd if=" + IMAGE + " of=" + PART + " bs=4M conv=fsync 2>/dev/null; sync");
        String got = shaFile(PART);
        if (!got.equals(p.outSha)) {
            return "!!! 读回来和镜像不一致：现在就点「恢复 boot_a」，恢复好之前不要重启\n";
        }
        return "写好了，读回来和镜像一致：" + brief(got) + (p.update ? "（只换了 iOS 包）" : "") + "\n"
                + "Android 照常启动；要进 iOS 就点「启动 iOS」。\n";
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
            throw new Exception("Android 里没有装 DSU 系统镜像（iOS 的系统在那里）：gsi_tool status 说「" + firstLine(dsu) + "」");
        }
        return "重启一次进 iOS？\n\niOS 包「" + r.bundle.label + "」（SHA-256 刚核对过）。\n"
                + "在 iOS 里重启，或者 iOS 起不来（加载器会在屏幕上说原因，10 秒后重启），都会回到 Android。";
    }

    String start() throws Exception {
        say("3 秒后重启进 iOS…\n");
        Thread.sleep(3000);
        // PixelOS writes restart reason 3 for "rtc"; the bootloader turns it into androidboot.alarmboot=true for this
        // one start, and boot_a's tail goes to iOS only then
        must("svc power reboot rtc", "重启");
        return "";
    }

    /* ---- restoring a backup ---- */

    String restoreCheck(String backup, String part) throws Exception {
        if (!exists(backup)) {
            throw new Exception("没有备份 " + backup);
        }
        long size = size(part, true);
        if (size(backup, false) != size) {
            throw new Exception("备份和分区不一样大");
        }
        String sum = shaFile(backup);
        if (!sum.equals(savedSum(backup))) {
            throw new Exception("备份文件和当时记下的 SHA-256 不一样了：备份坏了，不写");
        }
        if (sum.equals(shaFile(part))) {
            throw new Exception("分区里已经就是备份，不用写");
        }
        return sum;
    }

    String restore(String backup, String part, String sum) throws Exception {
        sh("blockdev --setrw " + part + "; dd if=" + backup + " of=" + part + " bs=4M conv=fsync 2>/dev/null; sync");
        String got = shaFile(part);
        if (!got.equals(sum)) {
            return "!!! 写回去以后和备份不一致：再点一次恢复；不行就在 fastboot 里用电脑写这份备份，在那之前不要重启\n";
        }
        return "恢复好了，和备份一致：" + brief(got) + "\n";
    }

    /* ---- reading through su ---- */

    void requireSlotA() throws Exception {
        String slot = sh("getprop ro.boot.slot_suffix").text.trim();
        if (!"_a".equals(slot)) {
            throw new Exception("Android 现在从 " + slot + " 槽启动：双启动只在 a 槽上");
        }
    }

    static JSONObject manifest() throws Exception {
        return new JSONObject(must("cat " + MANIFEST, "读清单"));
    }

    static DualBootProbe.Reader reader(final String path, final boolean block) {
        return new DualBootProbe.Reader() {
            public long size() throws Exception { return MainActivity.size(path, block); }

            public byte[] read(long off, int len) throws Exception { return readAt(path, off, len); }

            public String sha256(long off, long len) throws Exception { return shaRange(path, off, len); }
        };
    }

    static long size(String path, boolean block) throws Exception {
        return Long.parseLong(must((block ? "blockdev --getsize64 " : "stat -c %s ") + path, "读 " + path + " 的大小").trim());
    }

    static boolean exists(String path) {
        return sh("[ -f " + path + " ] && echo yes").text.contains("yes");
    }

    static byte[] readAt(String path, long off, int len) throws Exception {
        long first = off / DualBoot.PAGE, count = (off % DualBoot.PAGE + len + DualBoot.PAGE - 1) / DualBoot.PAGE;
        String b64 = must("dd if=" + path + " bs=4096 skip=" + first + " count=" + count + " 2>/dev/null | base64 -w 0",
                "读 " + path);
        byte[] d = Base64.decode(b64.trim(), Base64.DEFAULT);
        int at = (int) (off % DualBoot.PAGE);
        if (d.length <= at) {
            return new byte[0];
        }
        return Arrays.copyOfRange(d, at, at + Math.min(len, d.length - at));
    }

    static String shaRange(String path, long off, long len) throws Exception {
        if (off % DualBoot.PAGE != 0) {
            throw new Exception("SHA-256 的起点要 4 KiB 对齐");
        }
        return sum(must("dd if=" + path + " bs=4096 skip=" + off / DualBoot.PAGE + " count="
                + (len + DualBoot.PAGE - 1) / DualBoot.PAGE + " 2>/dev/null | head -c " + len + " | sha256sum", "读 " + path));
    }

    static String shaFile(String path) throws Exception {
        return sum(must("sha256sum " + path, "读 " + path));
    }

    /** The SHA-256 saved next to a backup when it was made. */
    static String savedSum(String path) throws Exception {
        return sum(must("cat " + path + ".sha256", "读 " + path + ".sha256"));
    }

    static String sum(String out) throws Exception {
        String s = out.trim().split("\\s+")[0];
        if (!s.matches("[0-9a-f]{64}")) {
            throw new Exception("不是 SHA-256：" + out.trim());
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
            return new Out("没法执行 su（没有 root，或者 Magisk 拒绝了）：" + e + "\n", -1);
        }
    }

    static String must(String cmd, String what) throws Exception {
        Out o = sh(cmd);
        if (o.rc != 0) {
            throw new Exception(what + "失败（退出码 " + o.rc + "）：" + o.text.trim());
        }
        return o.text;
    }
}
