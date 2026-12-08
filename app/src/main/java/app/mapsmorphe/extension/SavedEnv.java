package app.mapsmorphe.extension;

import android.content.Context;
import android.view.WindowInsets;

/**
 * What the offline saved places and Timeline screens need from their surroundings: whether their patches
 * are in this build (rewritten by the patches), the preferences file and the app's context.
 */
public final class SavedEnv {
    /** The preferences file of these screens (Timeline's wish to record, when the account was last pulled). */
    public static final String PREFS = "maps_morphe_saved";
    /** Never the black theme: Morphe has its own OLED map type, not a screen theme. */
    public static volatile boolean BLACK = false;

    private SavedEnv() {}

    /** Offline timeline: rewritten to {@code true} by its patch. */
    public static boolean timelinePatched() { return false; }

    /** Offline saved places that save to the phone, not to the account: this build is microG, so never. */
    public static boolean localSavedPatched() { return false; }

    /** This is the microG build: Maps saves to the Google account, Local saved copies it. */
    public static boolean microgPatched() { return true; }

    public static boolean speedCamerasPatched() { return false; }

    public static boolean wazeAlertsPatched() { return false; }

    /** The Application, for code called from Maps without a Context of its own. */
    static Context appContext() {
        try {
            return (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The base context of every screen of ours: unchanged here. */
    public static Context wrap(Context base) {
        return base;
    }

    /**
     * {left, top, right, bottom} of the system bars, plus the keyboard when ime is set. WindowInsets.Type is
     * Android 11+; older systems carry the same sizes in the system-window insets.
     */
    static int[] barInsets(WindowInsets in, boolean ime) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            int types = WindowInsets.Type.systemBars();
            if (ime) types |= WindowInsets.Type.ime();
            android.graphics.Insets i = in.getInsets(types);
            return new int[] {i.left, i.top, i.right, i.bottom};
        }
        return new int[] {in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom()};
    }
}
