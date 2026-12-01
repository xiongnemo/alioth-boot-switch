package com.anzupop.android.iosboot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * iOS Boot (0.2): the Android side of booting this port's iOS from the phone itself (Redmi K40 / POCO F3).
 * Every action is a root shell command (Magisk su). It touches one partition, boot_b, Android's inactive boot slot:
 * a backup of it first (kept, never overwritten), the loader written into it, the backup written back.
 * 0.2: the switch to slot b (Gpt.java), then a restart: the loader in boot_b sets slot a back as it starts.
 */
public class MainActivity extends Activity {
    static final String DIR = "/sdcard/Documents/iOSBoot";
    static final String BACKUP = DIR + "/boot_b-original.img";
    static final String LOADER = DIR + "/loader.img";
    static final String PART = "/dev/block/by-name/boot_b";

    TextView log;
    final StringBuilder text = new StringBuilder();

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("iOS Boot 0.3\n动的只有 boot_b（Android 不用的那个槽），和切换时分区表里 boot_a / boot_b 两项的槽位标志。"
                + "文件夹：" + DIR);
        title.setTextSize(16);
        box.addView(title);

        // (anonymous classes, not lambdas: javac against android.jar alone has no LambdaMetafactory to link them to)
        box.addView(button("状态", new Runnable() {
            public void run() { MainActivity.this.run("状态", STATUS); }
        }));
        box.addView(button("备份 boot_b（只做一次，不会覆盖已有的备份）", new Runnable() {
            public void run() { MainActivity.this.run("备份 boot_b", BACKUP_CMD); }
        }));
        box.addView(button("把加载器写进 boot_b", new Runnable() {
            public void run() {
                confirm("把 " + LOADER + " 写进 boot_b？\n\nAndroid 现在从 a 槽启动，不受影响。随时可以用「恢复 boot_b」写回原样。",
                        "写入", new Runnable() {
                            public void run() { MainActivity.this.run("写入加载器", INSTALL_CMD); }
                        });
            }
        }));
        box.addView(button("恢复 boot_b（写回备份）", new Runnable() {
            public void run() {
                confirm("把备份写回 boot_b？", "恢复", new Runnable() {
                    public void run() { MainActivity.this.run("恢复 boot_b", RESTORE_CMD); }
                });
            }
        }));
        /*
         * (0.3, 12-02) OFF again. 0.2 changed only boot_a / boot_b's flag bits; this phone's ABL (Qualcomm, UFS) also
         * keeps the slot in every _a/_b pair's type GUIDs and the UFS boot LUN (SetActiveSlot -> SwitchPtnSlots), so it
         * refused slot b, and its own set_active to a then swapped the GUIDs the wrong way round: nothing booted until
         * the boot LUN's original GPT was written back (fastboot flash partition:4). A switch has to be ABL's whole one,
         * and slot b's firmware is not there on this phone. Until that is solved: no switch here.
         */
        Button sw = button("切换到 iOS（停用：见说明）", new Runnable() {
            public void run() {
                say("停用了。0.2 只改了槽位标志，但这台手机的引导程序还要求每对 _a/_b 分区的类型 GUID 和启动 LUN 一起换，"
                        + "结果两个槽都起不来，最后靠写回原来的分区表才恢复。要做就得整套切换，而 b 槽的固件在这台手机上不完整。\n");
            }
        });
        sw.setEnabled(false);
        box.addView(sw);

        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        log.setPadding(0, pad, 0, 0);
        box.addView(log);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
        run("状态", STATUS);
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

    void confirm(String message, String yes, final Runnable action) {
        new AlertDialog.Builder(this).setMessage(message)
                .setPositiveButton(yes, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { action.run(); }
                })
                .setNegativeButton("取消", null).show();
    }

    void say(final String s) {
        runOnUiThread(new Runnable() {
            public void run() {
                text.append(s);
                log.setText(text);
            }
        });
    }

    void run(String what, final String cmd) {
        say("== " + what + "\n");
        new Thread(new Runnable() {
            public void run() { say(su(cmd)); }
        }).start();
    }

    /* ---- the switch to slot b: only boot_a / boot_b's attribute bits, both GPT copies (Gpt.java) ---- */

    static final String GPT_PRIMARY_ORIG = DIR + "/gpt-primary-original.bin", GPT_BACKUP_ORIG = DIR + "/gpt-backup-original.bin";

    void switchToIos() {
        say("== 切换到 iOS\n");
        new Thread(new Runnable() {
            public void run() {
                try {
                    String r = doSwitch();
                    say(r);
                } catch (Exception e) {
                    say("!!! 没切换：" + e.getMessage() + "\n");
                }
            }
        }).start();
    }

    String doSwitch() throws Exception {
        // what must be so first: the DSU there, boot_b = loader.img, the boot unit's GPT sound and on slot a
        String dsu = su("gsi_tool status");
        if (!dsu.contains("installed")) throw new Exception("Android 里没有装 DSU 系统镜像");
        String same = su("n=$(stat -c %s " + LOADER + "); a=$(sha256sum " + LOADER + " | cut -d' ' -f1); "
                + "b=$(head -c $n " + PART + " | sha256sum | cut -d' ' -f1); [ \"$a\" = \"$b\" ] && echo SAME");
        if (!same.contains("SAME")) throw new Exception("boot_b 里不是 " + LOADER + "（先「写入加载器」）");
        String[] geo = su("d=$(readlink -f /dev/block/by-name/boot_a | sed 's/[0-9]*$//'); "
                + "echo $d $(blockdev --getss $d) $(blockdev --getsz $d)").trim().split("\\s+");
        if (geo.length != 3 || !geo[0].startsWith("/dev/block/")) throw new Exception("找不到 boot_a 所在的盘：" + String.join(" ", geo));
        String disk = geo[0];
        int bs = Integer.parseInt(geo[1]);
        long blocks = Long.parseLong(geo[2]) * 512 / bs;
        long backupAt = blocks - 5;
        byte[] p = readBlocks(disk, bs, 1, 5), b = readBlocks(disk, bs, backupAt, 5);
        String bad = Gpt.check(p, false, bs);
        if (bad == null) bad = Gpt.check(b, true, bs);
        if (bad != null) throw new Exception("分区表不对：" + bad);
        if (Gpt.active(p, false, bs) != 'a' || Gpt.active(b, true, bs) != 'a') throw new Exception("现在不是从 a 槽启动的，不动");
        // the originals, once (never overwritten), next to the boot_b backup
        su("[ -f " + GPT_PRIMARY_ORIG + " ] || { mkdir -p " + DIR + "; d=" + disk + "; "
                + "dd if=$d of=" + GPT_PRIMARY_ORIG + " bs=" + bs + " skip=1 count=5 2>/dev/null; "
                + "dd if=$d of=" + GPT_BACKUP_ORIG + " bs=" + bs + " skip=" + backupAt + " count=5 2>/dev/null; }");
        byte[] np = Gpt.switchTo(p, false, bs, 'b'), nb = Gpt.switchTo(b, true, bs, 'b');
        StringBuilder out = new StringBuilder();
        out.append("boot_a ").append(Gpt.describe(Gpt.attrs(np, Gpt.find(np, false, bs, "boot_a")))).append('\n');
        out.append("boot_b ").append(Gpt.describe(Gpt.attrs(np, Gpt.find(np, false, bs, "boot_b")))).append('\n');
        // each copy: its entries first, then its header (a copy cut short fails its own CRC; ABL takes the other)
        writeBlocks(disk, bs, 2, java.util.Arrays.copyOfRange(np, bs, 5 * bs));
        writeBlocks(disk, bs, 1, java.util.Arrays.copyOfRange(np, 0, bs));
        writeBlocks(disk, bs, backupAt, java.util.Arrays.copyOfRange(nb, 0, 4 * bs));
        writeBlocks(disk, bs, backupAt + 4, java.util.Arrays.copyOfRange(nb, 4 * bs, 5 * bs));
        su("sync");
        byte[] p2 = readBlocks(disk, bs, 1, 5), b2 = readBlocks(disk, bs, backupAt, 5);
        if (!java.util.Arrays.equals(p2, np) || !java.util.Arrays.equals(b2, nb)) {
            // not as written: the originals back, no restart
            writeBlocks(disk, bs, 2, java.util.Arrays.copyOfRange(p, bs, 5 * bs));
            writeBlocks(disk, bs, 1, java.util.Arrays.copyOfRange(p, 0, bs));
            writeBlocks(disk, bs, backupAt, java.util.Arrays.copyOfRange(b, 0, 4 * bs));
            writeBlocks(disk, bs, backupAt + 4, java.util.Arrays.copyOfRange(b, 4 * bs, 5 * bs));
            su("sync");
            throw new Exception("读回来和写的不一样：已经写回原样，没有重启");
        }
        out.append("分区表两份都写好了，读回来一致，下次从 b 启动。3 秒后重启。\n");
        say(out.toString());
        Thread.sleep(3000);
        su("reboot");
        return "";
    }

    static byte[] readBlocks(String disk, int bs, long at, int count) throws Exception {
        String b64 = su("dd if=" + disk + " bs=" + bs + " skip=" + at + " count=" + count + " 2>/dev/null | base64 -w 0");
        byte[] d = android.util.Base64.decode(b64.trim(), android.util.Base64.DEFAULT);
        if (d.length != bs * count) throw new Exception("读 " + disk + " 的第 " + at + " 块起 " + count + " 块：只读到 " + d.length + " 字节");
        return d;
    }

    /* through a file on the phone, not a pipe: dd reading a pipe may take short reads and write half blocks */
    static void writeBlocks(String disk, int bs, long at, byte[] data) throws Exception {
        if (data.length % bs != 0) throw new Exception("不是整块");
        String tmp = "/data/local/tmp/iosboot-gpt.bin";
        Process p = new ProcessBuilder("su", "-c", "base64 -d > " + tmp + " && dd if=" + tmp + " of=" + disk + " bs=" + bs
                + " seek=" + at + " count=" + (data.length / bs) + " 2>&1 | tail -1; rm -f " + tmp)
                .redirectErrorStream(true).start();
        java.io.OutputStream o = p.getOutputStream();
        o.write(android.util.Base64.encode(data, android.util.Base64.NO_WRAP));
        o.close();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
        StringBuilder sb = new StringBuilder();
        String l;
        while ((l = r.readLine()) != null) sb.append(l).append('\n');
        if (p.waitFor() != 0) throw new Exception("写 " + disk + " 第 " + at + " 块失败：" + sb);
    }

    static String su(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) {
                sb.append(l).append('\n');
            }
            int rc = p.waitFor();
            return sb + (rc != 0 ? "（退出码 " + rc + "）\n" : "");
        } catch (Exception e) {
            return "没法执行 su（没有 root，或者 Magisk 拒绝了）：" + e + "\n";
        }
    }

    static final String STATUS =
            "echo \"当前槽位：$(getprop ro.boot.slot_suffix)\"; "
            + "echo \"DSU：$(gsi_tool status 2>&1 | head -1)\"; "
            + "echo \"boot_b：$(blockdev --getsize64 " + PART + ") 字节\"; "
            + "if [ -f " + BACKUP + " ]; then echo \"boot_b 的备份：有，$(stat -c %s " + BACKUP + ") 字节\"; "
            + "else echo 'boot_b 的备份：还没有'; fi; "
            + "if [ -f " + LOADER + " ]; then n=$(stat -c %s " + LOADER + "); "
            + "  a=$(sha256sum " + LOADER + " | cut -d' ' -f1); b=$(head -c $n " + PART + " | sha256sum | cut -d' ' -f1); "
            + "  echo \"加载器文件：有，$n 字节；boot_b 里$([ \"$a\" = \"$b\" ] && echo 已经是它 || echo 不是它)\"; "
            + "else echo \"加载器文件：没有（放到 " + LOADER + "）\"; fi";

    static final String BACKUP_CMD =
            "mkdir -p " + DIR + "; "
            + "if [ -f " + BACKUP + " ]; then echo \"已经有备份了，不覆盖：" + BACKUP + "\"; exit 0; fi; "
            + "dd if=" + PART + " of=" + BACKUP + ".tmp bs=4M 2>&1 | tail -1 && mv " + BACKUP + ".tmp " + BACKUP + " && "
            + "a=$(sha256sum " + BACKUP + " | cut -d' ' -f1) && b=$(sha256sum " + PART + " | cut -d' ' -f1) && "
            + "echo $a > " + BACKUP + ".sha256 && "
            + "if [ \"$a\" = \"$b\" ]; then echo \"备份完成，和分区一致：$a\"; else echo '!!! 备份和分区不一致'; fi";

    static final String INSTALL_CMD =
            "[ -f " + BACKUP + " ] || { echo '先备份 boot_b'; exit 1; }; "
            + "[ -f " + LOADER + " ] || { echo \"没有 " + LOADER + "\"; exit 1; }; "
            + "n=$(stat -c %s " + LOADER + "); p=$(blockdev --getsize64 " + PART + "); "
            + "[ \"$n\" -le \"$p\" ] || { echo \"加载器 $n 字节，比 boot_b（$p 字节）大\"; exit 1; }; "
            + "head -c 8 " + LOADER + " | grep -q 'ANDROID!' || { echo '这个文件不是启动镜像（开头不是 ANDROID!）'; exit 1; }; "
            + "dd if=" + LOADER + " of=" + PART + " bs=4M conv=fsync 2>&1 | tail -1; sync; "
            + "a=$(sha256sum " + LOADER + " | cut -d' ' -f1); b=$(head -c $n " + PART + " | sha256sum | cut -d' ' -f1); "
            + "if [ \"$a\" = \"$b\" ]; then echo \"写好了，读回来校验一致：$a\"; else echo '!!! 读回来不一致：请点「恢复 boot_b」'; fi";

    static final String RESTORE_CMD =
            "[ -f " + BACKUP + " ] || { echo '没有备份'; exit 1; }; "
            + "dd if=" + BACKUP + " of=" + PART + " bs=4M conv=fsync 2>&1 | tail -1; sync; "
            + "a=$(cat " + BACKUP + ".sha256 2>/dev/null || sha256sum " + BACKUP + " | cut -d' ' -f1); "
            + "b=$(sha256sum " + PART + " | cut -d' ' -f1); "
            + "if [ \"$a\" = \"$b\" ]; then echo \"恢复好了，和备份一致：$b\"; else echo '!!! 和备份不一致'; fi";
}
