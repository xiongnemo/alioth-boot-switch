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
 * iOS Boot (0.1): the Android side of booting this port's iOS from the phone itself (Redmi K40 / POCO F3).
 * Every action is a root shell command (Magisk su). It touches one partition, boot_b, Android's inactive boot slot:
 * a backup of it first (kept, never overwritten), the loader written into it, the backup written back.
 * Switching to slot b is not here yet: the loader that sets slot a back as it starts is still being written.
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
        title.setText("iOS Boot 0.1\n只动 boot_b（Android 不用的那个槽）。文件夹：" + DIR);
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
        Button sw = button("切换到 iOS（还没做好）", new Runnable() {
            public void run() {
                say("切换槽位要等新的加载器：它一启动就先把槽位切回 a，这样不管 iOS 那边发生什么，下次开机都回到 Android。"
                        + "做好之前这个按钮不动。\n");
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
