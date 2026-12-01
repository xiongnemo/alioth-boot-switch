package com.anzupop.android.iosboot;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * The boot LUN's GPT as the slot switch edits it (plain Java: tested on a PC against a copy of the phone's tables).
 * Only the attribute bits of boot_a and boot_b change -- Qualcomm's ABL (QcomModulePkg PartitionTableUpdate.h):
 * priority 48-49, active 50, retries 51-53, successful 54, unbootable 55. Nothing of the firmware's slots (xbl, tz,
 * abl ... stay on a), so slot a's ABL just loads boot_b.
 *
 *   to b (this app):    boot_b active, priority 3, retries 7, NOT successful, bootable -- if our loader never set a back,
 *                       ABL would count the retries down and fall back to a by itself; boot_a: its active bit only.
 *   to a (the loader):  boot_a active again; boot_b inactive + unbootable, as Android keeps a slot it does not use.
 *
 * A table is given as 5 blocks: the header block then the 4 entry blocks (primary: blocks 1..5 of the disk) or the 4
 * entry blocks then the header (backup: the disk's last 5 blocks).
 */
public final class Gpt {
    static final long PRIO = 3L << 48, ACTIVE = 1L << 50, RETRY = 7L << 51, SUCCESS = 1L << 54, UNBOOT = 1L << 55;
    static final long BOOT_BITS = PRIO | ACTIVE | RETRY | SUCCESS | UNBOOT;

    /** The header's offset in the 5 blocks and the entries' (primary: header first; backup: header last). */
    static int headerAt(byte[] t, boolean backup, int bs) { return backup ? 4 * bs : 0; }
    static int entriesAt(byte[] t, boolean backup, int bs) { return backup ? 0 : bs; }

    static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }

    static long crc(byte[] b, int off, int len) {
        CRC32 c = new CRC32();
        c.update(b, off, len);
        return c.getValue();
    }

    /** null if the table is sound; else why not. */
    public static String check(byte[] t, boolean backup, int bs) {
        int h = headerAt(t, backup, bs), e = entriesAt(t, backup, bs);
        ByteBuffer b = le(t);
        if (!new String(t, h, 8, StandardCharsets.US_ASCII).equals("EFI PART")) return "no GPT header";
        int hsize = b.getInt(h + 12), n = b.getInt(h + 80), esize = b.getInt(h + 84);
        if (hsize < 92 || hsize > bs || esize != 128 || n <= 0 || (long) n * esize > 4L * bs) return "unexpected header";
        byte[] hdr = new byte[hsize];
        System.arraycopy(t, h, hdr, 0, hsize);
        long want = b.getInt(h + 16) & 0xffffffffL;
        le(hdr).putInt(16, 0);
        if (crc(hdr, 0, hsize) != want) return "header CRC wrong";
        if (crc(t, e, n * esize) != (b.getInt(h + 88) & 0xffffffffL)) return "entries CRC wrong";
        return null;
    }

    public static int find(byte[] t, boolean backup, int bs, String name) {
        int h = headerAt(t, backup, bs), e = entriesAt(t, backup, bs);
        int n = le(t).getInt(h + 80);
        for (int i = 0; i < n; i++) {
            String s = new String(t, e + i * 128 + 56, 72, StandardCharsets.UTF_16LE);
            int z = s.indexOf('\0');
            if ((z < 0 ? s : s.substring(0, z)).equals(name)) return e + i * 128;
        }
        return -1;
    }

    public static long attrs(byte[] t, int entry) { return le(t).getLong(entry + 48); }

    /** The 5 blocks after a switch to `slot` ('a' or 'b'), CRCs made again; throws if the table is not as expected. */
    public static byte[] switchTo(byte[] in, boolean backup, int bs, char slot) {
        String bad = check(in, backup, bs);
        if (bad != null) throw new IllegalStateException((backup ? "backup" : "primary") + " GPT: " + bad);
        byte[] t = in.clone();
        int a = find(t, backup, bs, "boot_a"), b = find(t, backup, bs, "boot_b");
        if (a < 0 || b < 0) throw new IllegalStateException("no boot_a / boot_b in this GPT");
        long va = attrs(t, a), vb = attrs(t, b);
        if (slot == 'b') {
            vb = (vb & ~BOOT_BITS) | PRIO | ACTIVE | RETRY;
            va = va & ~ACTIVE;
        } else {
            va = va | ACTIVE;
            vb = (vb & ~BOOT_BITS) | PRIO | RETRY | SUCCESS | UNBOOT;
        }
        le(t).putLong(a + 48, va).putLong(b + 48, vb);
        int h = headerAt(t, backup, bs), e = entriesAt(t, backup, bs);
        ByteBuffer hb = le(t);
        int hsize = hb.getInt(h + 12), n = hb.getInt(h + 80);
        hb.putInt(h + 88, (int) crc(t, e, n * 128));
        hb.putInt(h + 16, 0);
        hb.putInt(h + 16, (int) crc(t, h, hsize));
        if (check(t, backup, bs) != null) throw new IllegalStateException("the new table does not check");
        return t;
    }

    public static String describe(long v) {
        return String.format("%016x (priority %d, active %d, retries %d, successful %d, unbootable %d)", v,
                (v >> 48) & 3, (v >> 50) & 1, (v >> 51) & 7, (v >> 54) & 1, (v >> 55) & 1);
    }

    /** Which slot ABL starts: the boot entry with the active bit ('?' if neither or both). */
    public static char active(byte[] t, boolean backup, int bs) {
        boolean a = (attrs(t, find(t, backup, bs, "boot_a")) & ACTIVE) != 0;
        boolean b = (attrs(t, find(t, backup, bs, "boot_b")) & ACTIVE) != 0;
        return a == b ? '?' : a ? 'a' : 'b';
    }
}
