package com.anzupop.android.iosboot;

import java.io.RandomAccessFile;
import java.security.MessageDigest;

import static com.anzupop.android.iosboot.Lang.t;

/**
 * What a boot_a holds and whether iOS can start from it -- the same checks for the partition (read through su, in the
 * app) and for an image file (test/DualBootTest.java on a PC). Nothing here writes.
 */
public final class DualBootProbe {
    /** Bytes of a boot_a: the partition or a file. */
    public interface Reader {
        long size() throws Exception;

        /** len bytes at off, or fewer at the end. */
        byte[] read(long off, int len) throws Exception;

        /** The SHA-256 (hex) of len bytes at off (off a multiple of 4096). */
        String sha256(long off, long len) throws Exception;
    }

    public static final class Result {
        /** stock (no tail), dual (iOS can start), nobundle (tail, no bundle: Android only), forced, test, broken */
        public String kind = "broken";
        public final StringBuilder text = new StringBuilder();
        public String whyNot;
        public int rules = -1;
        public DualBoot.Bundle bundle;
        public long bundleOffset = -1;

        public boolean canStart() {
            return "dual".equals(kind);
        }
    }

    private DualBootProbe() {
    }

    /** checkSum: also read the whole bundle and check its SHA-256 (what the loader does before iOS starts). */
    public static Result probe(Reader r, boolean checkSum) {
        Result res = new Result();
        StringBuilder t = res.text;
        try {
            long size = r.size();
            byte[] page = r.read(DualBoot.PAGE, DualBoot.PAGE);
            DualBoot.Tail tail = DualBoot.tail(page);
            if (tail == null) {
                res.kind = "stock";
                t.append(t("没有双启动：内核按原样启动（普通的 Android 启动镜像）\n", "no dual boot: the kernel starts as stock (a plain Android boot image)\n"));
                res.whyNot = t("boot_a 里没有双启动", "boot_a holds no dual boot");
                return res;
            }
            res.rules = tail.rules;
            t.append(t("双启动：", "dual boot: ")).append(DualBoot.describeRules(tail.rules)).append('\n');
            byte[] x = r.read(DualBoot.PAGE + tail.xnupOff, (int) tail.xnupLen);
            DualBoot.Slot slot = DualBoot.slot(x);
            t.append(t("内核槽里：", "in the kernel slot: ")).append(join(slot.names)).append('\n');
            if (!DualBoot.fdLooksRight(r.read(DualBoot.PAGE + tail.fdOff, 0x30), tail.fdLen)) {
                throw new Exception(t("尾巴参数块指的 " + DualBoot.hex(tail.fdOff) + " 处不是 UEFI（没有固件卷头）",
                        "what the tail's parameter block points at, " + DualBoot.hex(tail.fdOff) + ", is not the UEFI (no firmware volume header)"));
            }
            if ((tail.rules & DualBoot.RULE_FORCE_IOS) != 0) {
                res.kind = "forced";
                res.whyNot = t("这是强制 iOS 的测试镜像，不能留在分区里", "this is a forced-iOS test image; it must not stay in the partition");
                return res;
            }
            if (!DualBoot.rulesOkToKeep(tail.rules) || slot.usb()) {
                res.kind = "test";
                res.whyNot = slot.usb() ? t("这个镜像的加载器先等电脑（USB 模式）：测试用的", "this image's loader waits for a PC first (USB mode): a test image") : t("规则不是这个应用认识的", "its rules are not ones this app knows");
                t.append("!!! ").append(res.whyNot).append('\n');
                return res;
            }
            if (slot.bundleOffset < 0) {
                res.kind = "nobundle";
                res.whyNot = t("内核槽里没写 iOS 包在哪", "the kernel slot does not say where the iOS bundle is");
                t.append(res.whyNot).append('\n');
                return res;
            }
            res.bundleOffset = slot.bundleOffset;
            if (!"boot_a".equals(slot.bundlePart)) {
                res.kind = "test";
                res.whyNot = t("iOS 包写的位置在 " + slot.bundlePart + "，不是 boot_a", "the iOS bundle is named in " + slot.bundlePart + ", not boot_a");
                t.append("!!! ").append(res.whyNot).append('\n');
                return res;
            }
            byte[] h = slot.bundleOffset + DualBoot.BUNDLE_HDR_USED <= size
                    ? r.read(slot.bundleOffset, DualBoot.BUNDLE_HDR_USED) : new byte[0];
            DualBoot.Bundle b = DualBoot.bundle(h);
            if (b == null) {
                res.kind = "nobundle";
                res.whyNot = t("boot_a 的 " + DualBoot.hex(slot.bundleOffset) + " 处没有 iOS 包（Magisk 重新修补过 boot？）："
                        + "这时「reboot rtc」也只会进 Android", "no iOS bundle in boot_a at " + DualBoot.hex(slot.bundleOffset)
                        + " (Magisk patched boot again?): a \"reboot rtc\" gives Android then");
                t.append(res.whyNot).append('\n');
                return res;
            }
            res.bundle = b;
            t.append(t("iOS 包：「", "iOS bundle: \"")).append(b.label).append(t("」，", "\", ")).append(b.size).append(t(" 字节，在 ", " bytes, at "))
                    .append(DualBoot.hex(slot.bundleOffset)).append('\n');
            if (!DualBoot.bundleFits(slot.bundleOffset, b.size, size)) {
                res.kind = "broken";
                res.whyNot = t("iOS 包超出了分区", "the iOS bundle runs past the partition");
                t.append("!!! ").append(res.whyNot).append('\n');
                return res;
            }
            if (checkSum) {
                String got = r.sha256(slot.bundleOffset + DualBoot.BUNDLE_HDR, b.size);
                if (!got.equals(b.sha256Hex())) {
                    res.kind = "broken";
                    res.whyNot = t("iOS 包和它的 SHA-256 对不上（写坏了？）", "the iOS bundle does not match its SHA-256 (written badly?)");
                    t.append("!!! ").append(res.whyNot).append('\n');
                    return res;
                }
                t.append(t("iOS 包的 SHA-256 对得上：", "the iOS bundle's SHA-256 matches: ")).append(got, 0, 16).append("…\n");
            }
            res.kind = "dual";
            return res;
        } catch (Exception e) {
            res.kind = "broken";
            res.whyNot = String.valueOf(e.getMessage());
            t.append("!!! ").append(res.whyNot).append('\n');
            return res;
        }
    }

    /** A file on this computer (or phone). */
    public static Result probe(final String file) throws Exception {
        final RandomAccessFile f = new RandomAccessFile(file, "r");
        try {
            return probe(new Reader() {
                public long size() throws Exception {
                    return f.length();
                }

                public byte[] read(long off, int len) throws Exception {
                    long n = Math.max(0, Math.min(len, f.length() - off));
                    byte[] b = new byte[(int) n];
                    f.seek(off);
                    f.readFully(b);
                    return b;
                }

                public String sha256(long off, long len) throws Exception {
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    byte[] buf = new byte[1 << 20];
                    f.seek(off);
                    while (len > 0) {
                        int n = f.read(buf, 0, (int) Math.min(buf.length, len));
                        if (n <= 0) {
                            throw new Exception(t("文件在读 SHA-256 时结束了", "the file ended while its SHA-256 was read"));
                        }
                        md.update(buf, 0, n);
                        len -= n;
                    }
                    return DualBoot.hex(md.digest());
                }
            }, true);
        } finally {
            f.close();
        }
    }

    static String join(java.util.List<String> l) {
        StringBuilder s = new StringBuilder();
        for (String x : l) {
            s.append(s.length() > 0 ? ", " : "").append(x);
        }
        return s.toString();
    }
}
