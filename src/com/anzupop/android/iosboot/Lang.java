package com.anzupop.android.iosboot;

import java.util.Locale;

/**
 * The screen's language: Chinese when the phone's language is Chinese, English otherwise -- looked at again on every
 * start of the screen (follow()) -- unless the top-right item switched it while the app runs (nothing is saved).
 * Every text is written in both, side by side, with t(chinese, english): the app is built without resources
 * (build.sh: aapt2 links the manifest only), and DualBoot / DualBootProbe run on a PC too.
 */
final class Lang {
    static volatile boolean zh = phoneIsChinese();
    static volatile boolean switched;

    private Lang() {
    }

    static boolean phoneIsChinese() {
        return "zh".equals(Locale.getDefault().getLanguage());
    }

    /** At a screen's start: the phone's language, unless switched in this run. */
    static void follow() {
        if (!switched) {
            zh = phoneIsChinese();
        }
    }

    static void toggle() {
        zh = !zh;
        switched = true;
    }

    static String t(String chinese, String english) {
        return zh ? chinese : english;
    }
}
