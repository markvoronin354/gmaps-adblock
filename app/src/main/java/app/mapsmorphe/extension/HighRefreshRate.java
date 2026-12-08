package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;

/**
 * Maps asks Android for 60 Hz when it starts and its map draws no faster than that, so a 90 or 120 Hz screen never
 * goes past 60. With this on, Maps' window asks for the screen's fastest mode at its current size and the map's
 * frame limiter is raised to that rate (the hook is {@link PowerSavingOptions#map(long)}).
 * <p>
 * The power saving screen and the lower frame rate option of the power saving mode keep their own rates.
 */
@SuppressWarnings("unused")
public final class HighRefreshRate {
    private static final String TAG = "MapsMorphe";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean registered;
    private static volatile int mapFps;

    private static WeakReference<Activity> current = new WeakReference<>(null);
    private static boolean ticking;

    /**
     * The patch replaces this method to answer yes.
     */
    public static boolean patched() { return MorpheSettings.patched("HighRefreshRate"); }

    static boolean enabled() {
        return patched() && MorpheSettings.highRefreshRate();
    }

    /**
     * The map's frame rate: the screen's fastest rate while this is on, 0 otherwise.
     */
    static int mapFps() {
        return enabled() ? mapFps : 0;
    }

    public static synchronized void register(Context context) {
        // Choosing a display mode needs Android 6.
        if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.M || !(context instanceof Application)
                || !patched()) return;
        registered = true;
        try {
            Display display = ((DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE))
                    .getDisplay(Display.DEFAULT_DISPLAY);
            Display.Mode best = fastest(display);
            if (best != null) mapFps = Math.round(best.getRefreshRate());
        } catch (Throwable t) {
            Log.e(TAG, "High refresh rate: could not read the display's modes", t);
        }
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                current = new WeakReference<>(activity);
                apply(activity);
                if (!ticking) {
                    ticking = true;
                    MAIN.postDelayed(TICK, 1000);
                }
            }

            @Override
            public void onActivityPaused(Activity activity) {
                if (current.get() == activity) current = new WeakReference<>(null);
            }

            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    /** Maps sets its own rate after the screen opens, so the window's rate is checked again every second. */
    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            Activity activity = current.get();
            if (activity == null) {
                ticking = false;
                return;
            }
            apply(activity);
            MAIN.postDelayed(this, 1000);
        }
    };

    /** The display's fastest mode at the size it has now. */
    private static Display.Mode fastest(Display display) {
        if (display == null) return null;
        Display.Mode now = display.getMode();
        Display.Mode best = now;
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() == now.getPhysicalWidth()
                    && mode.getPhysicalHeight() == now.getPhysicalHeight()
                    && mode.getRefreshRate() > best.getRefreshRate()) {
                best = mode;
            }
        }
        return best;
    }

    private static void apply(Activity activity) {
        try {
            if (!enabled() || PowerSavingMode.isMinMode(activity) || PowerSavingOptions.capped()) return;
            Display.Mode best = fastest(activity.getWindowManager().getDefaultDisplay());
            if (best == null) return;
            Window window = activity.getWindow();
            WindowManager.LayoutParams attributes = window.getAttributes();
            if (attributes.preferredDisplayModeId == best.getModeId()
                    && attributes.preferredRefreshRate == best.getRefreshRate()) return;
            attributes.preferredDisplayModeId = best.getModeId();
            attributes.preferredRefreshRate = best.getRefreshRate();
            window.setAttributes(attributes);
        } catch (Throwable t) {
            Log.e(TAG, "High refresh rate: could not set the window's rate", t);
        }
    }

    private HighRefreshRate() { }
}
