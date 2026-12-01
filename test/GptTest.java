import com.anzupop.android.iosboot.Gpt;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * Gpt against a copy of the phone's boot LUN tables (tools/gpt-dump.sh: primary.bin = blocks 0..5, backup.bin = the
 * last 5 blocks), on a PC: to b and back to a, only boot_a / boot_b's attribute bytes changed, both copies sound, and
 * the round trip leaves boot_a as it was. Writes nothing but stdout.
 *   javac -d out/test src/com/anzupop/android/iosboot/Gpt.java test/GptTest.java && java -cp out/test GptTest DIR
 */
public class GptTest {
    public static void main(String[] args) throws Exception {
        int bs = 4096;
        byte[] p = Files.readAllBytes(Paths.get(args[0], "primary.bin")), b = Files.readAllBytes(Paths.get(args[0], "backup.bin"));
        byte[] p5 = Arrays.copyOfRange(p, bs, 6 * bs), b5 = Arrays.copyOfRange(b, 0, 5 * bs);
        for (Object[] t : new Object[][] {{"primary", p5, false}, {"backup", b5, true}}) {
            byte[] in = (byte[]) t[1];
            boolean backup = (Boolean) t[2];
            System.out.println(t[0] + ": " + (Gpt.check(in, backup, bs) == null ? "sound" : Gpt.check(in, backup, bs))
                    + ", ABL starts " + Gpt.active(in, backup, bs));
            byte[] toB = Gpt.switchTo(in, backup, bs, 'b'), backA = Gpt.switchTo(toB, backup, bs, 'a');
            int changed = 0;
            for (int i = 0; i < in.length; i++) if (in[i] != toB[i]) changed++;
            int a = find(toB, backup, bs, "boot_a"), bb = find(toB, backup, bs, "boot_b");
            System.out.println("  to b: " + changed + " bytes changed, ABL starts " + Gpt.active(toB, backup, bs));
            System.out.println("    boot_a " + Gpt.describe(attrs(toB, a)));
            System.out.println("    boot_b " + Gpt.describe(attrs(toB, bb)));
            System.out.println("  back to a: ABL starts " + Gpt.active(backA, backup, bs) + "; boot_a as before: "
                    + (attrs(backA, a) == attrs(in, a)));
            System.out.println("    boot_b " + Gpt.describe(attrs(backA, bb)));
            // every byte outside the two entries' attribute fields and the CRC fields is the same as before
            for (int i = 0; i < in.length; i++) {
                boolean attr = (i >= a + 48 && i < a + 56) || (i >= bb + 48 && i < bb + 56);
                int h = backup ? 4 * bs : 0;
                boolean crcs = (i >= h + 16 && i < h + 20) || (i >= h + 88 && i < h + 92);
                if (!attr && !crcs && in[i] != toB[i]) throw new AssertionError("byte " + i + " changed");
            }
        }
        System.out.println("PASS");
    }

    static int find(byte[] t, boolean backup, int bs, String name) throws Exception {
        java.lang.reflect.Method m = Gpt.class.getDeclaredMethod("find", byte[].class, boolean.class, int.class, String.class);
        m.setAccessible(true);
        return (Integer) m.invoke(null, t, backup, bs, name);
    }

    static long attrs(byte[] t, int e) throws Exception {
        java.lang.reflect.Method m = Gpt.class.getDeclaredMethod("attrs", byte[].class, int.class);
        m.setAccessible(true);
        return (Long) m.invoke(null, t, e);
    }
}
