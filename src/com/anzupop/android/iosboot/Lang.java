package com.anzupop.android.iosboot;

import java.util.Locale;

/**
 * The screen's language: Chinese when the phone's language is Chinese, English otherwise, or what the button at the
 * top chose (kept in the app's preferences). Every text is written in both, side by side, with t(chinese, english):
 * the app is built without resources (build.sh: aapt2 links the manifest only), and DualBoot / DualBootProbe run on a
 * PC too.
 */
final class Lang {
    static volatile boolean zh = "zh".equals(Locale.getDefault().getLanguage());

    private Lang() {
    }

    static String t(String chinese, String english) {
        return zh ? chinese : english;
    }
}
