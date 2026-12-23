import com.anzupop.android.iosboot.DualBootProbe;

/**
 * DualBoot.java on a PC, against boot_a images (it writes nothing):
 *
 *   javac -encoding UTF-8 -d out/test src/com/anzupop/android/iosboot/DualBoot.java \
 *       src/com/anzupop/android/iosboot/DualBootProbe.java src/com/anzupop/android/iosboot/Lang.java test/DualBootTest.java
 *   java -cp out/test DualBootTest boot_a-stock.img:stock boot_a-dualboot.img:dual boot_a-forced.img:forced
 *
 * stock = no tail; dual = the tail with rules the app keeps, a bundle whose SHA-256 matches, no USB mode;
 * forced = a forced-iOS RAM test image (the app must refuse to keep or start it).
 */
public class DualBootTest {
    public static void main(String[] args) throws Exception {
        int bad = 0;
        for (String a : args) {
            int c = a.lastIndexOf(':');
            String file = c > 1 ? a.substring(0, c) : a, want = c > 1 ? a.substring(c + 1) : "";
            System.out.println("== " + file);
            DualBootProbe.Result r = DualBootProbe.probe(file);
            System.out.print(r.text);
            String got = r.kind;
            if (!want.isEmpty() && !want.equals(got)) {
                System.out.println("FAIL: expected " + want + ", got " + got);
                bad++;
            } else {
                System.out.println("ok: " + got);
            }
        }
        System.out.println(bad == 0 ? "all ok" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
