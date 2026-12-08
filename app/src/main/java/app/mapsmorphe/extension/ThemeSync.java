package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.app.UiModeManager;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.Log;

/**
 * Sets navigation's color scheme to match the theme of Maps.
 * <p>
 * Maps keeps the two apart: the theme (Settings &gt; App &amp; display) and the color scheme of navigation
 * (Settings &gt; Navigation). Both are saved by name in Maps' "settings_preference" file, and Maps picks up changes
 * to it right away, even during navigation.
 * <p>
 * The color scheme is only written when the theme changes, so choosing another one in the navigation settings
 * lasts until the next theme change.
 */
@SuppressWarnings("unused")
public final class ThemeSync {
    private static final String TAG = "MapsMorphe";

    private static final String MAPS_PREFERENCES = "settings_preference";
    /** FOLLOW_SYSTEM, ON (dark) or OFF (light). */
    private static final String THEME = "dark_mode";
    /** AUTO, FORCE_DAY or FORCE_NIGHT. */
    private static final String COLOR_SCHEME = "force_night_mode_2";
    /** In the Morphe settings: the color scheme written last. */
    private static final String SYNCED_COLOR_SCHEME = "morphe_synced_color_scheme";

    private static boolean registered;
    // Android only holds a weak reference to preference listeners.
    private static SharedPreferences.OnSharedPreferenceChangeListener themeListener;

    /**
     * Injection point: called at the start of Application.onCreate().
     */
    public static synchronized void register(Context appContext) {
        if (registered || appContext == null) return;
        try {
            Context context = appContext.getApplicationContext() != null ? appContext.getApplicationContext() : appContext;
            MorpheSettings.setContext(context);

            // Maps runs several processes. Only the main one writes the setting.
            if (!context.getPackageName().equals(Application.getProcessName())) return;
            if (!(context instanceof Application)) return;

            Application application = (Application) context;
            application.registerActivityLifecycleCallbacks(new ActivityListener());
            // The phone switching between light and dark, for a theme that follows it.
            application.registerComponentCallbacks(new ComponentCallbacks() {
                @Override
                public void onConfigurationChanged(Configuration configuration) {
                    sync(application, false);
                }

                @Override public void onLowMemory() { }
            });
            registered = true;
        } catch (Throwable t) {
            Log.e(TAG, "Theme sync: could not start", t);
        }
    }

    /**
     * @param themeChosen If the theme was just set, which applies it even if it leads to the same color scheme
     *                    as before.
     */
    private static void sync(Context context, boolean themeChosen) {
        try {
            SharedPreferences morphe = MorpheSettings.preferences(context);
            if (morphe == null) return;
            if (!MorpheSettings.matchNavigationTheme()) {
                // So turning the switch back on applies the theme again.
                if (morphe.contains(SYNCED_COLOR_SCHEME)) morphe.edit().remove(SYNCED_COLOR_SCHEME).apply();
                return;
            }

            SharedPreferences maps = context.getSharedPreferences(MAPS_PREFERENCES, Context.MODE_PRIVATE);
            String theme = maps.getString(THEME, null);
            // Never set: Maps' own default, which follows the phone with the Follow phone theme patch.
            if (theme == null) {
                if (!followsPhoneByDefault()) return;
                theme = "FOLLOW_SYSTEM";
            }
            final boolean dark;
            switch (theme) {
                case "ON": dark = true; break;
                case "OFF": dark = false; break;
                case "FOLLOW_SYSTEM": dark = isPhoneDark(context); break;
                default: return;
            }

            String colorScheme = dark ? "FORCE_NIGHT" : "FORCE_DAY";
            if (!themeChosen && colorScheme.equals(morphe.getString(SYNCED_COLOR_SCHEME, null))) return;
            maps.edit().putString(COLOR_SCHEME, colorScheme).apply();
            morphe.edit().putString(SYNCED_COLOR_SCHEME, colorScheme).apply();
            Log.d(TAG, "Theme sync: theme " + theme + ", navigation color scheme " + colorScheme);
        } catch (Throwable t) {
            Log.e(TAG, "Theme sync: could not set the navigation color scheme", t);
        }
    }

    /**
     * Whether Maps follows the phone's theme while none is saved. The Follow phone theme patch makes this return true.
     */
    public static boolean followsPhoneByDefault() {
        return MorpheSettings.patched("FollowPhoneTheme");
    }

    private static boolean isPhoneDark(Context context) {
        // The phone's own setting. Maps' configuration can differ, as Maps forces its theme on some screens.
        UiModeManager uiMode = context.getSystemService(UiModeManager.class);
        int mode = uiMode == null ? UiModeManager.MODE_NIGHT_AUTO : uiMode.getNightMode();
        if (mode == UiModeManager.MODE_NIGHT_YES) return true;
        if (mode == UiModeManager.MODE_NIGHT_NO) return false;
        // Scheduled: the configuration tells which it is now.
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static final class ActivityListener implements Application.ActivityLifecycleCallbacks {
        /**
         * Not done at registration: Maps' settings can't be read before the phone is first unlocked.
         */
        @Override
        public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
            watchTheme(activity.getApplicationContext());
        }

        @Override
        public void onActivityResumed(Activity activity) {
            // Also applies the switch after leaving the Morphe settings.
            sync(activity.getApplicationContext(), false);
        }

        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    private static synchronized void watchTheme(Context context) {
        if (themeListener != null) return;
        try {
            SharedPreferences maps = context.getSharedPreferences(MAPS_PREFERENCES, Context.MODE_PRIVATE);
            themeListener = (preferences, key) -> {
                if (THEME.equals(key)) sync(context, true);
            };
            maps.registerOnSharedPreferenceChangeListener(themeListener);
        } catch (Throwable t) {
            themeListener = null;
            Log.e(TAG, "Theme sync: could not watch the theme", t);
        }
    }
}
