package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps the "Side buttons" card of Maps' Navigation settings and Morphe's own settings screen in step.
 * <p>
 * The card's rows are Maps' own preference rows, which Maps saves in its settings file; everything else of Morphe is
 * kept in Morphe's file, which the Morphe screen and the navigation screen read. A change in one is copied to the
 * other, and at the start Morphe's values go to Maps' file so the card shows what is set.
 */
final class NavSettingsSync {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_PREFERENCES = "settings_preference";

    /** The card's switches, as Morphe keeps them. */
    private static final List<String> SWITCHES = Arrays.asList(
            MorpheSettings.SHOW_COMPASS_BUTTON,
            MorpheSettings.SHOW_SEARCH_BUTTON,
            MorpheSettings.SHOW_SOUND_BUTTON,
            MorpheSettings.SHOW_DRIVE_BUTTON,
            MorpheSettings.SHOW_ROUTE_PREVIEW_BUTTON,
            MorpheSettings.SHOW_REPORT_BUTTON,
            MorpheSettings.POWER_SAVING_BUTTON);

    private static boolean registered, started;
    /** Held here: a preferences file only keeps its listeners weakly. */
    private static SharedPreferences.OnSharedPreferenceChangeListener mapsListener, morpheListener;
    private static boolean copying;

    static synchronized void register(Context context) {
        if (registered || !(context instanceof Application)) return;
        registered = true;
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            /** Not done at registration: Maps' settings can't be read before the phone is first unlocked. */
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                start(activity.getApplicationContext());
            }

            @Override public void onActivityResumed(Activity activity) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityPaused(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    private static synchronized void start(Context context) {
        if (started) return;
        try {
            SharedPreferences maps = context.getSharedPreferences(MAPS_PREFERENCES, Context.MODE_PRIVATE);
            SharedPreferences morphe = MorpheSettings.preferences(context);
            if (morphe == null) return;
            started = true;
            // Morphe's values to Maps' file, so the card shows them.
            SharedPreferences.Editor edit = maps.edit();
            boolean changed = false;
            for (String key : SWITCHES) {
                boolean value = MorpheSettings.get(key);
                if (!maps.contains(key) || maps.getBoolean(key, !value) != value) {
                    edit.putBoolean(key, value);
                    changed = true;
                }
            }
            Set<String> types = MorpheSettings.quickReportTypes();
            if (!types.equals(maps.getStringSet(MorpheSettings.QUICK_REPORTS, null))) {
                edit.putStringSet(MorpheSettings.QUICK_REPORTS, new HashSet<>(types));
                changed = true;
            }
            if (changed) edit.apply();

            mapsListener = (preferences, key) -> copy(preferences, morphe, key);
            morpheListener = (preferences, key) -> copy(preferences, maps, key);
            maps.registerOnSharedPreferenceChangeListener(mapsListener);
            morphe.registerOnSharedPreferenceChangeListener(morpheListener);
        } catch (Throwable t) {
            Log.e(TAG, "Navigation settings sync: could not start", t);
        }
    }

    /** Copies the value of one of the card's settings from one file to the other, if it differs. */
    private static void copy(SharedPreferences from, SharedPreferences to, String key) {
        if (copying || key == null) return;
        try {
            if (SWITCHES.contains(key)) {
                if (!from.contains(key)) return;
                boolean value = from.getBoolean(key, true);
                if (!to.contains(key) || to.getBoolean(key, !value) != value) {
                    copying = true;
                    to.edit().putBoolean(key, value).apply();
                }
            } else if (MorpheSettings.QUICK_REPORTS.equals(key)) {
                Set<String> value = from.getStringSet(key, null);
                if (value == null) return;
                if (!value.equals(to.getStringSet(key, null))) {
                    copying = true;
                    to.edit().putStringSet(key, new HashSet<>(value)).apply();
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Navigation settings sync: could not copy " + key, t);
        } finally {
            copying = false;
        }
    }
}
