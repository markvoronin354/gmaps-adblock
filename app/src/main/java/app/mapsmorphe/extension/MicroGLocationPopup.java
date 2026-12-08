package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

/**
 * Asks for MicroG-RE's location permission when the map opens.
 * <p>
 * Maps gets its location through MicroG-RE, so the permission Maps itself has is not enough, and without it the
 * location button does nothing. Android only lets an app request its own permissions, and MicroG-RE's own request
 * does not reach the user, so this popup leads to MicroG-RE's page in Android's settings. It is shown once each
 * time Maps starts, until the permission is allowed.
 */
@SuppressWarnings("unused")
public final class MicroGLocationPopup {
    private static final String TAG = "MapsMorphe";
    private static final String MICROG_PACKAGE = "app.revanced.android.gms";
    private static final String MAP_ACTIVITY = "com.google.android.maps.MapsActivity";

    private static boolean checked;

    /**
     * Injection point: called at the start of Application.onCreate().
     */
    public static void watch(Context context) {
        try {
            if (context instanceof Application) {
                ((Application) context).registerActivityLifecycleCallbacks(new MapOpened());
            }
        } catch (Throwable t) {
            Log.e(TAG, "MicroG-RE location: could not watch for the map", t);
        }
    }

    private static void showIfNeeded(Activity activity) {
        PackageManager packages = activity.getPackageManager();
        try {
            packages.getPackageInfo(MICROG_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        // "Allow all the time" is the background permission on top of the precise one.
        if (isGranted(packages, "android.permission.ACCESS_FINE_LOCATION")
                && isGranted(packages, "android.permission.ACCESS_BACKGROUND_LOCATION")) {
            return;
        }

        // Maps' own theme setting, like the Morphe screens.
        boolean night = SettingsStyle.isDark(activity);
        int theme = activity.getResources().getIdentifier(
                night ? "MorpheMapsSettingsDarkDialog" : "MorpheMapsSettingsLightDialog",
                "style", activity.getPackageName());

        new SettingsStyle.DialogBuilder(activity, theme)
                .setTitle("Allow location for MicroG-RE")
                .setMessage("Maps gets your location through MicroG-RE, which is not allowed to use it yet.\n\n"
                        + "Open its settings, then choose Permissions > Location > Allow all the time.")
                .setPositiveButton("Open settings", (dialog, which) -> openMicroGSettings(activity))
                .setNegativeButton("Not now", null)
                .show();
    }

    private static boolean isGranted(PackageManager packages, String permission) {
        return packages.checkPermission(permission, MICROG_PACKAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private static void openMicroGSettings(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", MICROG_PACKAGE, null)));
        } catch (Throwable t) {
            Log.e(TAG, "Could not open MicroG-RE's settings", t);
        }
    }

    private static final class MapOpened implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityResumed(Activity activity) {
            if (checked || !MAP_ACTIVITY.equals(activity.getClass().getName())) return;
            checked = true;
            try {
                showIfNeeded(activity);
            } catch (Throwable t) {
                Log.e(TAG, "MicroG-RE location: could not ask for it", t);
            }
        }

        @Override
        public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
        }
    }
}
