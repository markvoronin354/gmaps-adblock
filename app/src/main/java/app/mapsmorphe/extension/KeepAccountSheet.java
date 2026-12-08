package app.mapsmorphe.extension;

import android.os.Handler;
import android.os.Looper;

/**
 * Brings the account sheet (the menu opened from your picture) back when you return from Settings, instead of
 * dropping back to the map. Ported from bearinmindcat's morphe-patches (GPLv3), where this is Keep account sheet
 * open.
 * <p>
 * Every time Maps shows the sheet it hands the object that shows it to {@link #menuShown}. A tap on the sheet's
 * Settings row sets a flag, and when a Settings page is closed it reports to {@link #fragmentDestroyed}, which shows
 * the sheet again if that flag was set.
 */
@SuppressWarnings("unused")
public final class KeepAccountSheet {
    /** How long the closing page gets before the sheet comes back over the map. */
    private static final long DELAY_MS = 250;

    /** The object that shows the account sheet, kept from the last time it was shown. */
    private static volatile Object menu;
    /** Set when the Settings row was tapped, until its page closes. */
    private static volatile boolean reopen;

    private KeepAccountSheet() {
    }

    /** Rewritten by the patch to return true. */
    static boolean patched() { return MorpheSettings.patched("KeepAccountSheet"); }

    /** Rewritten by the patch: the name of the method that shows the sheet. */
    public static volatile String showMethodName = "";

    static String showMethod() {
        return showMethodName;
    }

    /** Injection point: at the start of the method that shows the sheet. */
    public static void menuShown(Object shower) {
        menu = shower;
    }

    /** Injection point: the sheet's Settings row was tapped. */
    public static void rowClicked() {
        reopen = MorpheSettings.keepAccountSheetOpen();
    }

    /** Injection point: a Settings page was closed. */
    public static void fragmentDestroyed(Object fragment) {
        if (!reopen || fragment == null) return;
        reopen = false;
        Object shower = menu;
        if (shower == null) return;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                shower.getClass().getMethod(showMethod()).invoke(shower);
            } catch (Throwable ignored) {
            }
        }, DELAY_MS);
    }
}
