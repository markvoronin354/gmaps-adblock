package app.mapsmorphe.extension;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.location.LocationManager;
import android.provider.Settings;
import android.util.Log;

/**
 * Where Maps gets its location from: Android's own location providers, MicroG-RE, or Google Play services.
 * <p>
 * Maps has two location strategies and takes the first that says it is available: Play services' fused provider,
 * then Android's own LocationManager. The GmsCore patch makes the availability check always succeed, so choosing
 * Android means leaving the fused provider without anything behind it: every location service connection is pointed
 * at a package that does not exist, and the strategy choice gives the platform strategy. A source that is missing or
 * disabled is never used, so location keeps working without it. Ported from bearinmindcat's morphe-patches (GPLv3),
 * where this is Location provider toggle.
 */
@SuppressWarnings("unused")
public final class LocationSource {
    private static final String TAG = "MapsMorphe";
    /** The chosen source, one of the constants below. A text setting, not a switch. */
    static final String KEY = "morphe_location_source";
    static final String ANDROID = "android";
    static final String MICROG = "microg";
    static final String GOOGLE = "google";

    private static final String MICROG_PACKAGE = "app.revanced.android.gms";
    // Built at run time: the GmsCore patch renames every such string constant in the app, this class included, and
    // Google's own names are what these two stand for.
    private static final String PLAY_SERVICES = String.join(".", "com", "google", "android", "gms");
    private static final String GOOGLE_ACTION = String.join(".", "com", "google", "android", "location", "internal",
            "GoogleLocationManagerService", "START");
    private static final String GOOGLE_LOCATION_PREFIX = String.join(".", "com", "google", "android", "location") + ".";
    private static final String MICROG_ACTION = "app.revanced.android.location.internal.GoogleLocationManagerService.START";
    /** A package that is not installed, for the connections of a source that is not used. */
    private static final String NOWHERE = "app.mapsmorphe.no.location.source";

    /** The source in use, until the setting changes. */
    private static volatile String inUse;

    private LocationSource() {
    }

    /** Rewritten by the patch to return true. */
    static boolean patched() { return MorpheSettings.patched("LocationSource"); }

    // region The setting

    /** @return The user's choice, whether or not it can be honoured right now. MicroG-RE until one is made. */
    static String chosen() {
        try {
            SharedPreferences preferences = MorpheSettings.preferences(null);
            String source = preferences == null ? null : preferences.getString(KEY, null);
            if (ANDROID.equals(source) || MICROG.equals(source) || GOOGLE.equals(source)) return source;
        } catch (Throwable ignored) {
        }
        return MICROG;
    }

    static void choose(Context context, String source) {
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences == null) return;
        preferences.edit().putString(KEY, source).commit();
        inUse = null;
    }

    /** @return Whether [source] can give Maps a location: Android always, the others when installed and enabled. */
    static boolean usable(Context context, String source) {
        if (MICROG.equals(source)) return microgAnswers(context);
        if (GOOGLE.equals(source)) {
            try {
                return context.getPackageManager().getApplicationInfo(PLAY_SERVICES, 0).enabled;
            } catch (Throwable t) {
                return false;
            }
        }
        return true;
    }

    /** The source Maps uses: the chosen one, or Android's own while the chosen one cannot answer. */
    static String inUse(Context context) {
        String source = chosen();
        return usable(context, source) ? source : ANDROID;
    }

    static String label(String source) {
        if (ANDROID.equals(source)) return "Android's location providers";
        if (GOOGLE.equals(source)) return "Google Play services";
        return "MicroG-RE";
    }

    static String summary(Context context) {
        if (!patched()) return "Not in this build";
        String chosen = chosen();
        String used = inUse(context);
        return chosen.equals(used) ? label(chosen) : label(chosen) + " is not available: using " + label(used);
    }

    private static boolean microgAnswers(Context context) {
        try {
            PackageManager packages = context.getPackageManager();
            if (!packages.getApplicationInfo(MICROG_PACKAGE, 0).enabled) return false;
            return answers(packages, MICROG_ACTION) || answers(packages, GOOGLE_ACTION);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean answers(PackageManager packages, String action) {
        ResolveInfo info = packages.resolveService(new Intent(action).setPackage(MICROG_PACKAGE), 0);
        return info != null && info.serviceInfo != null && info.serviceInfo.exported && info.serviceInfo.enabled;
    }

    // endregion

    // region Injection points

    private static String source() {
        String source = inUse;
        if (source == null) {
            Context context = MorpheSettings.context();
            // Not known yet: Android's own providers always work.
            if (context == null) return ANDROID;
            source = inUse(context);
            inUse = source;
        }
        return source;
    }

    private static boolean fused() {
        return !ANDROID.equals(source());
    }

    /** Where Maps' location controller picks its fused strategy: none unless the source is a fused one. */
    public static Object fusedStrategy(Object strategy) {
        return fused() ? strategy : null;
    }

    /**
     * Maps' choice of heading source: Play services' fused orientation, unless the source is Android, whose
     * connection would go nowhere (no beam on the blue dot, and a calibration prompt that never cleared). Maps' own
     * fusion of the phone's sensors is used instead then.
     */
    public static boolean playOrientation() {
        return fused();
    }

    /**
     * Maps' location-settings check, which a tap on the my-location button waits for. While the source is Android,
     * Play services is never asked, so the check is answered here from Android's own location switch: on means
     * optimized, off opens Android's location settings. Nothing is returned for the other sources, which are asked
     * as usual.
     *
     * @param results Maps' enum of answers, looked up by its constants' names.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object locationSettingsAnswer(Context context, Class<?> results) {
        if (!patched() || fused()) return null;
        try {
            LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            boolean on = manager != null && manager.isLocationEnabled();
            if (!on) {
                Intent settings = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
                if (!(context instanceof Activity)) settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(settings);
            }
            return Enum.valueOf((Class) results, on ? "OPTIMIZED" : "NOT_OPTIMIZED_OR_DISABLED");
        } catch (Throwable t) {
            Log.w(TAG, "Location source: could not answer the location settings check", t);
            return null;
        }
    }

    private static boolean isLocationService(String action) {
        return GOOGLE_ACTION.equals(action) || MICROG_ACTION.equals(action);
    }

    /** Called with the package and service action of every Play services connection Maps opens. */
    public static String locationPackage(String pkg, String action) {
        if (!patched() || action == null || !(action.startsWith(GOOGLE_LOCATION_PREFIX)
                || action.startsWith("app.revanced.android.location."))) {
            return pkg;
        }
        if (!fused()) return NOWHERE;
        if (!isLocationService(action)) return pkg;
        return GOOGLE.equals(source()) ? PLAY_SERVICES : MICROG_PACKAGE;
    }

    /** Called just before {@link #locationPackage}: the location service's name, as the source in use answers it. */
    public static String locationAction(String pkg, String action) {
        if (!patched() || !isLocationService(action) || !fused()) return action;
        return GOOGLE.equals(source()) ? GOOGLE_ACTION : action;
    }

    // endregion
}
