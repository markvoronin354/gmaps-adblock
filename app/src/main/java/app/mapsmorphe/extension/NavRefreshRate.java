package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;

/**
 * The refresh rate of the navigation screen. Maps' window asks for 60 Hz and the Highest refresh rate switch raises
 * that to the screen's fastest mode everywhere, navigation included, which is what drains the battery on a long drive.
 * While navigating this takes over: Highest refresh rate is left out, and the window asks for the rate chosen here
 * instead (60 Hz unless changed), which can be lower, down to 10 Hz, or higher.
 * <p>
 * The window only asks: Android picks the display mode nearest the request. A screen with no 30 Hz mode may still
 * run at 60, so the log says what the screen ended up with.
 */
public final class NavRefreshRate {
    private static final String TAG = "GMapsAdblock";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String CAP = "nav_refresh_cap";
    private static final String RATE = "morphe_nav_refresh_rate";
    private static final float BLACK_SCREEN_HZ = 30f;
    /**
     * The choices of the settings app, by index (the order of its list in Catalog): 0 follows the Highest refresh
     * rate switch. New rates go at the end, so a saved index keeps its meaning.
     */
    private static final int[] CHOICES_HZ = {0, 60, 30, 24, 15, 10, 144, 120, 90, 80, 72, 48, 40, 20};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean registered, ticking;
    private static WeakReference<Activity> current = new WeakReference<>(null);

    private static boolean navigating;
    private static long checkedAt;

    /** What Maps' window asked for before this changed it, put back when navigation ends. */
    private static float windowRate = -1f;
    private static int windowMode;
    private static WeakReference<Activity> changed = new WeakReference<>(null);
    private static float appliedHz;
    private static long appliedAt;
    private static boolean reported;

    private NavRefreshRate() {}

    private static float chosenHz() {
        int index = MorpheSettings.getInt(RATE);
        return index >= 0 && index < CHOICES_HZ.length ? CHOICES_HZ[index] : 60;
    }

    /** Called by the module when the switch is on. */
    public static synchronized void register(Application app) {
        if (registered || app == null) return;
        registered = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                current = new WeakReference<>(activity);
                tick(activity);
                if (!ticking) {
                    ticking = true;
                    MAIN.postDelayed(TICK, 1000);
                }
            }

            @Override
            public void onActivityPaused(Activity activity) {
                if (current.get() == activity) current = new WeakReference<>(null);
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
        Log.i(TAG, "Refresh rate in navigation: listening");
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            Activity activity = current.get();
            if (activity == null) {
                ticking = false;
                return;
            }
            tick(activity);
            MAIN.postDelayed(this, 1000);
        }
    };

    /**
     * Whether navigation holds the window's refresh rate now, so that the Highest refresh rate switch stays out of it.
     */
    public static boolean active(Activity activity) {
        return targetHz(activity) > 0;
    }

    /**
     * The rate navigation asks for, 0 for none. The black screens, the power saving screen and the OLED map, run at
     * 30 Hz at most, whatever the chosen rate is.
     */
    private static float targetHz(Activity activity) {
        try {
            if (!MorpheSettings.get(CAP)) return 0;
            String name = activity.getClass().getName();
            // A chosen rate below 30 Hz holds on the black screens too: 30 is only their ceiling.
            if (PowerSavingMode.isMinMode(activity)) return blackScreenHz();
            if (!MAPS_ACTIVITY.equals(name) || !navigating(activity)) return 0;
            // OledMap.on(), not just the switch: where the OLED map's hooks were not found nothing turns black.
            return OledMap.on() ? blackScreenHz() : chosenHz();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static float blackScreenHz() {
        float hz = chosenHz();
        return hz > 0 ? Math.min(hz, BLACK_SCREEN_HZ) : BLACK_SCREEN_HZ;
    }

    private static boolean navigating(Activity activity) {
        long now = SystemClock.uptimeMillis();
        if (now - checkedAt > 1500) {
            checkedAt = now;
            navigating = PowerSavingMode.isNavigating(activity);
        }
        return navigating;
    }

    private static void tick(Activity activity) {
        try {
            float hz = targetHz(activity);
            if (hz > 0) {
                apply(activity, hz);
            } else {
                restore();
            }
        } catch (Throwable t) {
            Log.e(TAG, "Refresh rate in navigation: failed", t);
        }
    }

    private static void apply(Activity activity, float hz) {
        Window window = activity.getWindow();
        WindowManager.LayoutParams attributes = window.getAttributes();
        Display display = activity.getDisplay();
        Display.Mode mode = nearest(display, hz);
        int modeId = mode != null && Math.abs(mode.getRefreshRate() - hz) < 1f ? mode.getModeId() : 0;
        if (changed.get() != activity) {
            restore();
            windowRate = attributes.preferredRefreshRate;
            windowMode = attributes.preferredDisplayModeId;
            changed = new WeakReference<>(activity);
            reported = false;
        }
        if (attributes.preferredRefreshRate != hz || attributes.preferredDisplayModeId != modeId) {
            attributes.preferredRefreshRate = hz;
            attributes.preferredDisplayModeId = modeId;
            window.setAttributes(attributes);
            appliedHz = hz;
            appliedAt = SystemClock.uptimeMillis();
            reported = false;
        }
        // A few seconds on, say what the screen made of it.
        if (!reported && display != null && SystemClock.uptimeMillis() - appliedAt > 4000) {
            reported = true;
            StringBuilder modes = new StringBuilder();
            for (Display.Mode m : display.getSupportedModes()) {
                if (modes.length() > 0) modes.append(' ');
                modes.append(Math.round(m.getRefreshRate()));
            }
            Log.i(TAG, "Refresh rate in navigation: asked " + appliedHz + " Hz, the screen runs at "
                    + display.getRefreshRate() + " Hz; its modes: " + modes);
        }
    }

    /** The mode nearest {@code hz} at the screen's current size, the lower one of two equally near. */
    private static Display.Mode nearest(Display display, float hz) {
        if (display == null) return null;
        Display.Mode now = display.getMode();
        Display.Mode best = null;
        for (Display.Mode m : display.getSupportedModes()) {
            if (m.getPhysicalWidth() != now.getPhysicalWidth() || m.getPhysicalHeight() != now.getPhysicalHeight()) continue;
            if (best == null) {
                best = m;
                continue;
            }
            float d = Math.abs(m.getRefreshRate() - hz), bd = Math.abs(best.getRefreshRate() - hz);
            if (d < bd || (d == bd && m.getRefreshRate() < best.getRefreshRate())) best = m;
        }
        return best;
    }

    private static void restore() {
        Activity was = changed.get();
        float rate = windowRate;
        int mode = windowMode;
        windowRate = -1f;
        changed = new WeakReference<>(null);
        if (rate < 0 || was == null) return;
        Window window = was.getWindow();
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.preferredRefreshRate = rate;
        attributes.preferredDisplayModeId = mode;
        window.setAttributes(attributes);
    }
}
