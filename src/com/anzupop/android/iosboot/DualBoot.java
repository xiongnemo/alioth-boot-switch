package com.anzupop.android.iosboot;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What iOS Boot reads out of boot_a's bytes for the untethered ("dual") boot -- no Android here, so that
 * test/DualBootTest.java runs the same code on a PC against real images. The layout is hakios-alioth's
 * devices/redmi-k40/tools/mkdualboot.py (docs/alioth/dualboot.md):
 *
 * <pre>
 * boot_a + 0x1000            the kernel slot: its first word "b 0x40" (CODE0) jumps to the tail at 0x40, whose
 *                            parameter block ("HKDTAIL1", version 1, rules, 9 x u64) says where the FD and the XNUP are
 * boot_a + 0x1000 + xnup_off XNUP container: loader.efi, handoff, "bundle" = "boot_a 4000000" (where the loader reads
 *                            the iOS bundle), and "usb" only in a test image (the loader waits for a PC first)
 * boot_a + 0x4000000         the bundle's 4 KiB header ("HKDBNDL1", size, SHA-256, label, FNV-1a 64 of those 80 bytes),
 *                            then the bundle (an XNUP with the kernel, the root disk and the arguments)
 * </pre>
 */
final class DualBoot {
    static final int PAGE = 4096;
    static final int CODE0 = 0x14000010;                 // b 0x40
    static final int XNUP_MAGIC = 0x50554E58;            // "XNUP"
    static final long XNUP_MAX = 0x03FFF000L;            // the boot shim's bound
    static final long BUNDLE_MAX = 0x03F00000L;          // the 64 MiB payload window less the panic log's MiB
    static final int BUNDLE_HDR = 4096, BUNDLE_HDR_USED = 88;
    static final int RULE_ALARM = 0x1, RULE_KEY = 0x2, RULE_FORCE_IOS = 0x100;
    static final byte[] PARAMS_MAGIC = "HKDTAIL1".getBytes(StandardCharsets.US_ASCII);
    static final byte[] BUNDLE_MAGIC = "HKDBNDL1".getBytes(StandardCharsets.US_ASCII);

    private DualBoot() {
    }

    /** The tail's parameter block. */
    static final class Tail {
        int rules;
        long fdOff, fdLen, xnupOff, xnupLen, imageSize;
    }

    /**
     * The kernel slot's first page (boot_a bytes 0x1000..0x2000): null if the kernel starts as stock (no tail);
     * throws if its first word jumps to a tail but the tail's parameter block is not there or not sound.
     */
    static Tail tail(byte[] page) throws Exception {
        if (page.length < PAGE) {
            throw new Exception("内核槽的第一页不完整（" + page.length + " 字节）");
        }
        if (le32(page, 0) != CODE0) {
            return null;
        }
        int at = -1;
        for (int i = 0x40; i + 16 + 9 * 8 <= PAGE; i += 8) {
            if (match(page, i, PARAMS_MAGIC)) {
                if (at >= 0) {
                    throw new Exception("尾巴里有两个参数块");
                }
                at = i;
            }
        }
        if (at < 0) {
            throw new Exception("内核第一个字跳到 0x40，但那里没有尾巴的参数块");
        }
        if (le32(page, at + 8) != 1) {
            throw new Exception("尾巴参数块的版本不是 1：" + le32(page, at + 8));
        }
        Tail t = new Tail();
        t.rules = le32(page, at + 12);
        long[] q = new long[9];
        for (int k = 0; k < 9; k++) {
            q[k] = le64(page, at + 16 + 8 * k);
        }
        t.fdOff = q[0];
        t.fdLen = q[1];
        t.xnupOff = q[3];
        t.xnupLen = q[4];
        t.imageSize = q[8];
        if (t.xnupLen <= 8 || t.xnupLen > XNUP_MAX || t.xnupOff <= 0 || t.xnupOff + t.xnupLen > t.imageSize) {
            throw new Exception("尾巴参数块里 XNUP 的位置不对：" + hex(t.xnupOff) + " + " + hex(t.xnupLen));
        }
        return t;
    }

    /** The kernel slot's XNUP container: its entries' names and the bundle's place. */
    static final class Slot {
        final List<String> names = new ArrayList<String>();
        String bundlePart;
        long bundleOffset = -1;

        boolean usb() {
            return names.contains("usb");
        }
    }

    static Slot slot(byte[] x) throws Exception {
        if (x.length < 8 || le32(x, 0) != XNUP_MAGIC) {
            throw new Exception("内核槽里的 XNUP 容器不对");
        }
        long size = le32(x, 4) & 0xffffffffL;
        if (size + 8 > x.length) {
            throw new Exception("内核槽里的 XNUP 容器不完整");
        }
        Slot s = new Slot();
        long o = 8;
        while (o + 24 <= 8 + size) {
            String name = cstr(x, (int) o, 16);
            if (name.isEmpty()) {
                break;
            }
            long n = le32(x, (int) o + 16) & 0xffffffffL;
            if (o + 24 + n > x.length) {
                throw new Exception("XNUP 的 " + name + " 超出了容器");
            }
            if (name.equals("bundle")) {
                String v = cstr(x, (int) o + 24, (int) n);
                int sp = v.indexOf(' ');
                if (sp <= 0) {
                    throw new Exception("XNUP 的 bundle 项看不懂：" + v);
                }
                s.bundlePart = v.substring(0, sp);
                s.bundleOffset = Long.parseLong(v.substring(sp + 1).trim(), 16);
            }
            s.names.add(name);
            o += 24 + (n + 15) / 16 * 16;
        }
        return s;
    }

    /** The bundle's header. */
    static final class Bundle {
        long size;
        byte[] sha256;
        String label;

        String sha256Hex() {
            return hex(sha256);
        }
    }

    /** The bundle's header (its first 88 bytes are enough): null when there is none; throws if it is torn. */
    static Bundle bundle(byte[] h) throws Exception {
        if (h.length < BUNDLE_HDR_USED || !match(h, 0, BUNDLE_MAGIC)) {
            return null;
        }
        if (fnv64(h, 80) != le64(h, 80)) {
            throw new Exception("iOS 包的头坏了（校验和不对）");
        }
        Bundle b = new Bundle();
        b.size = le64(h, 8);
        b.sha256 = Arrays.copyOfRange(h, 16, 48);
        b.label = cstr(h, 48, 32);
        if (b.size <= 16 || b.size > BUNDLE_MAX) {
            throw new Exception("iOS 包的大小不对：" + b.size);
        }
        return b;
    }

    /** Whether a bundle of this size at this offset leaves the partition's last page (the AVB footer) alone. */
    static boolean bundleFits(long offset, long size, long partSize) {
        long rounded = (size + PAGE - 1) / PAGE * PAGE;
        return offset % PAGE == 0 && offset + BUNDLE_HDR + rounded <= partSize - PAGE;
    }

    /** The rules a partition may carry: the restart signal, optionally with the key rule; never a forced one. */
    static boolean rulesOkToKeep(int rules) {
        return rules == RULE_ALARM || rules == (RULE_ALARM | RULE_KEY);
    }

    static String describeRules(int rules) {
        if ((rules & RULE_FORCE_IOS) != 0) {
            return "!!! 强制 iOS（只给 RAM 测试用，绝不能留在分区里：每次开机都会进 iOS）";
        }
        StringBuilder s = new StringBuilder();
        if ((rules & RULE_ALARM) != 0) {
            s.append("「reboot rtc」重启时进 iOS 一次");
        }
        if ((rules & RULE_KEY) != 0) {
            s.append(s.length() > 0 ? "；" : "").append("关机状态下按音量上 + 电源也进 iOS");
        }
        if ((rules & ~(RULE_ALARM | RULE_KEY)) != 0) {
            s.append(s.length() > 0 ? "；" : "").append("不认识的规则位 ").append(hex(rules));
        }
        return s.length() > 0 ? s.toString() : "没有规则（永远是 Android）";
    }

    static long fnv64(byte[] b, int n) {
        long h = 0xCBF29CE484222325L;
        for (int i = 0; i < n; i++) {
            h ^= b[i] & 0xff;
            h *= 0x100000001B3L;
        }
        return h;
    }

    static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    static long le64(byte[] b, int o) {
        return (le32(b, o) & 0xffffffffL) | (long) le32(b, o + 4) << 32;
    }

    static boolean match(byte[] b, int o, byte[] m) {
        if (o < 0 || o + m.length > b.length) {
            return false;
        }
        for (int i = 0; i < m.length; i++) {
            if (b[o + i] != m[i]) {
                return false;
            }
        }
        return true;
    }

    static String cstr(byte[] b, int o, int max) {
        int e = o;
        while (e < b.length && e < o + max && b[e] != 0) {
            e++;
        }
        return new String(b, o, e - o, StandardCharsets.US_ASCII);
    }

    static String hex(long v) {
        return "0x" + Long.toHexString(v);
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format("%02x", x & 0xff));
        }
        return s.toString();
    }
}
