package app.mapsmorphe.extension;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * Waze & external data source: the speed cameras and Flock cameras from OpenStreetMap, the alerts of a Waze on the
 * same phone, their pins on the map, the way around Flock cameras and the speeding chime. This class sets them up,
 * and keeps them up to date with the settings and with whether Maps is navigating.
 * <p>
 * The features are ported from bearinmindcat's morphe-patches (https://github.com/bearinmindcat/morphe-patches), which
 * is also GPLv3: {@link SpeedCameras}, {@link WazeAlerts}, {@link Steer}, {@link SpeedAlerts}, {@link Chime},
 * {@link NavMute} and {@link MapPins}. This project already knew when navigation runs and had its own settings and
 * lifecycle hooks, so those are used instead of the other project's.
 */
@SuppressWarnings("unused")
public final class ExternalData {
    private static final String TAG = "MapsMorphe";
    /** How often navigation is looked for while a feature is on. */
    private static final long NAVIGATION_POLL_MS = 3000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean registered;
    private static boolean polling;
    /** Kept, because the preferences only hold on to a listener weakly. */
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;

    private ExternalData() { }

    /**
     * Rewritten by the Waze & external data source patch to return true: the hooks that draw the pins are in. Without
     * it none of the features turns on.
     */
    static boolean patched() { return MorpheSettings.patched("ExternalData"); }

    /**
     * Injection point: called from {@link MorpheSettings#setContext} in every process of Maps. Only the main one
     * downloads and listens.
     */
    public static synchronized void register(Context context) {
        if (registered || context == null || !patched()) return;
        try {
            if (!context.getPackageName().equals(Application.getProcessName())) return;
            SharedPreferences preferences = MorpheSettings.preferences(context);
            if (preferences == null) return;
            registered = true;
            listener = (changed, key) -> {
                if (key != null && key.startsWith("morphe_")) MAIN.post(() -> changed(context));
            };
            preferences.registerOnSharedPreferenceChangeListener(listener);
            // After Application.onCreate() has finished.
            MAIN.post(() -> changed(context));
        } catch (Throwable t) {
            Log.e(TAG, "Waze & external data source: could not start", t);
        }
    }

    /** Main thread: a setting changed, or the start. Each feature reads what it needs and does what is now wanted. */
    private static void changed(Context context) {
        try {
            SpeedCameras.settingsChanged(context);
            WazeAlerts.refresh(context);
            poll();
        } catch (Throwable t) {
            Log.e(TAG, "Waze & external data source: could not apply the settings", t);
        }
    }

    /**
     * While something is on, looks for navigation every few seconds: the cameras and alerts keep their GPS updates on
     * while navigating with Maps in the background, and the way around Flock cameras keeps its points.
     */
    private static void poll() {
        MAIN.removeCallbacks(POLL);
        boolean wanted = SpeedCameras.active() || WazeAlerts.ON;
        if (!wanted) {
            polling = false;
            SpeedCameras.navigating(false);
            WazeAlerts.navigating(false);
            return;
        }
        polling = true;
        POLL.run();
    }

    private static final Runnable POLL = new Runnable() {
        @Override
        public void run() {
            Context context = MorpheSettings.context();
            if (context == null || !polling) return;
            try {
                boolean navigating = PowerSavingMode.isNavigating(context);
                SpeedCameras.navigating(navigating);
                WazeAlerts.navigating(navigating);
            } catch (Throwable t) {
                Log.w(TAG, "Waze & external data source: could not look for navigation", t);
            }
            MAIN.postDelayed(this, NAVIGATION_POLL_MS);
        }
    };
}
