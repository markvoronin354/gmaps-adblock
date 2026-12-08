package app.mapsmorphe.extension;

import android.app.AppOpsManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Location spoof: Maps becomes Android's mock location app (Developer options > Select mock location app) and feeds
 * Android's own gps, network and fused providers. Every app on the phone gets the spoofed location from Android, the
 * way it would get a real fix: MicroG-RE and Google Play services read it from those providers without knowing where
 * it comes from, and Maps reads it back from them like any other app. Nothing goes into Maps' location pipeline
 * directly.
 * <p>
 * Outside navigation the location holds still at a fixed point: one typed in the settings, the last place a drive
 * ended, or the spot of a long press on the map. While navigating the car waits on the active route until the drive
 * button starts it ({@link DriveButton}), then drives along it at the speed limit the speedometer shows, or over it
 * (slowing down for turns, and at 30 mph where the limit is unknown), and stops at the destination. A notification shows
 * while the spoof is on, with a Stop button. Google Play services' own fused location is mocked along with Android's
 * providers ({@link PlayServicesMock}).
 */
@SuppressWarnings({"deprecation", "unused"})
public final class LocationSpoof {
    private LocationSpoof() {}

    private static final String TAG = "MapsMorphe";

    /** The fixed point, "latitude,longitude". Not a switch. */
    static final String KEY_POINT = "morphe_location_spoof_point";
    /** The last real location the spoof knew, so the house knows it after a restart too. */
    private static final String KEY_HOME = "morphe_location_spoof_home";

    /** How often a fix is sent: once a second, as a GPS does. */
    private static final long TICK_MS = 1000;
    /**
     * While Maps' location engine runs, each fix goes this long after one of the motion updates its sensor listener
     * posts (about three a second), and the next at least {@link #NEXT_FIX_MS} later: after every third update. A fix
     * arriving within about 100 ms after an update made the picture-in-picture camera surge ahead and fall back, once a
     * second for as long as the two stayed that close.
     */
    private static final long AFTER_UPDATE_MS = 200, NEXT_FIX_MS = 900;
    /** Where the speed limit is unknown: 30 mph. */
    private static final double DEFAULT_SPEED = 13.4;
    private static final double ACCELERATION = 2.5;
    private static final double DECELERATION = 3.0;
    /** Firmer when the drive button stops the car, so it is not long in doing so. */
    private static final double BRAKING = 5.0;
    /**
     * The satellites and mean signal strength each GPS fix says it was made from, as this phone's own fixes carry them.
     * Maps turns away a fix from the gps provider that counts no satellites.
     */
    private static final int SATELLITES = 14, MEAN_SIGNAL = 30, MAX_SIGNAL = 40;
    /**
     * How fast the car drives: at the speed limit, or over it. Maps' location filter stops following a car much past
     * 90 mph, so there is no faster pace.
     */
    static final int PACE_LIMIT = 0, PACE_OVER = 1;
    /** How far ahead turns are looked for, and in what steps. */
    private static final double LOOK_AHEAD = 200, LOOK_STEP = 10;
    private static final double EARTH_RADIUS = 6371008.8;

    private static Context context;
    private static HandlerThread thread;
    private static Handler handler;
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;
    private static boolean providersAdded;

    /** Where the location is now; only touched on the spoof's thread, read by the settings page. */
    private static volatile double latitude = Double.NaN, longitude = Double.NaN;
    private static volatile double speed, bearing;
    private static volatile Route route;
    /** Set on Maps' thread when its navigation's route changes; taken up on the spoof's thread. */
    private static volatile Route pendingRoute;
    private static volatile boolean routeChanged;
    private static long lastTick;
    /** When the last fix timed from a motion update was due. Spoof thread. */
    private static long timedFix;

    /** Whether the drive button has the car driving; a new drive starts stopped. */
    private static volatile boolean driving;
    private static volatile int pace = PACE_LIMIT;
    /** The speedometer's speed limit, in meters per second, or 0 when it shows none. */
    private static volatile double speedLimit;
    /** The speedometer's units; until it has shown any, miles where Maps uses them by default. */
    private static volatile boolean kilometers = !Locale.getDefault().getCountry().matches("US|GB|LR|MM");

    // region Filled in by the patch

    /** The patch makes this return true. */
    static boolean patched() { return MorpheSettings.patched("LocationSpoof"); }

    /** Rewritten by the patch: the route a navigation guider follows. */
    static Object guiderRoute(Object guider) { return null; }

    /** Rewritten by the patch: a route's line, its points in order. */
    static List<?> routePoints(Object route) { return null; }

    /** Rewritten by the patch: a point of that line's latitude. */
    static double pointLatitude(Object point) { return 0; }

    /** Rewritten by the patch: a point of that line's longitude. */
    static double pointLongitude(Object point) { return 0; }

    // endregion

    // region Settings

    static boolean enabled() {
        return patched() && MorpheSettings.get(MorpheSettings.LOCATION_SPOOF);
    }

    static boolean longPressMoves() {
        return MorpheSettings.get(MorpheSettings.LOCATION_SPOOF_LONG_PRESS);
    }

    /** Whether Maps is the mock location app chosen in Developer options. */
    static boolean isMockApp(Context context) {
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.getPackageName())
                    : ops.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Why the switch can't be used, or null. */
    static String unusable(Context context) {
        if (!patched()) return "Not included in this build";
        if (!isMockApp(context)) return "Choose Maps as the mock location app first (below)";
        return null;
    }

    static String mockAppSummary(Context context) {
        return isMockApp(context)
                ? "Maps is the mock location app"
                : "Not chosen. Tap, then pick this Maps under Select mock location app";
    }

    static Intent developerOptions() {
        return new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
    }

    /** The fixed point as saved, or null. */
    static double[] savedPoint() {
        SharedPreferences preferences = MorpheSettings.preferences(null);
        return parse(preferences == null ? null : preferences.getString(KEY_POINT, null));
    }

    static String pointSummary(Context context) {
        double[] point = savedPoint();
        return point == null
                ? "Not set: your real location when it is turned on"
                : format(point[0], point[1]);
    }

    /** Saves a new fixed point and, while holding still, moves there. */
    static void setPoint(Context context, double lat, double lng) {
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences != null) preferences.edit().putString(KEY_POINT, format(lat, lng)).apply();
        Handler h = handler;
        if (h != null) {
            h.post(() -> {
                if (route == null) {
                    latitude = lat;
                    longitude = lng;
                    speed = 0;
                    tick();
                    SpoofDrag.homeChanged();
                }
            });
        }
    }

    /** Whether the spoof is feeding Android's location now, not only switched on. */
    static boolean isSpoofing() {
        return handler != null && providersAdded;
    }

    /** Whether the dot can be picked up from the locate button: holding still, not driving a route. */
    static boolean canMoveByHand() {
        return enabled() && handler != null && providersAdded && route == null && pendingRoute == null;
    }

    /** The dot was dropped at (lat, lng) by hand. */
    static void dropAt(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isNaN(lng)) return;
        Context c = context;
        if (c != null) setPoint(c, lat, lng);
        Log.i(TAG, "location spoof: dropped at " + format(lat, lng));
    }

    // region The drive, for the drive button

    /** Whether the car on the screen is the spoof's: it feeds the location and Maps navigates a route. */
    static boolean onDrive() {
        return enabled() && handler != null && providersAdded && (route != null || pendingRoute != null);
    }

    static boolean isDriving() {
        return driving;
    }

    static int pace() {
        return pace;
    }

    /** How much over the limit {@link #PACE_OVER} drives, as the speedometer would count it. */
    static String overLabel() {
        return kilometers ? "+25" : "+15";
    }

    static void setDriving(boolean on) {
        driving = on;
        Log.i(TAG, "location spoof: drive " + (on ? "started" : "stopped"));
        tickNow();
    }

    static void setPace(int value) {
        pace = value;
        Log.i(TAG, "location spoof: pace " + value);
    }

    /** Runs the next tick at once, so a button answers without the wait of up to a tick. */
    private static void tickNow() {
        Handler h = handler;
        if (h == null) return;
        h.post(() -> {
            h.removeCallbacks(LOOP);
            loop();
        });
    }

    // endregion

    /** What the spoof is doing, for the settings page. */
    static String status(Context context) {
        if (!enabled() || handler == null) return "Off";
        if (!providersAdded) return "Not running: Maps is not the mock location app";
        Route r = route;
        double lat = latitude, lng = longitude;
        if (Double.isNaN(lat)) return "Waiting for a location";
        if (r != null) {
            boolean metric = kilometers;
            String shown = metric
                    ? Math.round(speed * 3.6) + " km/h"
                    : Math.round(speed * 2.2369363) + " mph";
            String left = metric
                    ? String.format(Locale.US, "%.1f km", (r.length - r.distance) / 1000)
                    : String.format(Locale.US, "%.1f mi", (r.length - r.distance) / 1609.344);
            if (r.distance >= r.length) return "Arrived at " + format(lat, lng);
            if (speed < 0.1) return "Stopped on the route, " + left + " to go";
            return "Driving the route at " + shown + ", " + left + " to go";
        }
        return "Holding at " + format(lat, lng);
    }

    /**
     * Reads "lat,lng" from coordinates as typed or pasted: "28.0089, -82.2757", a geo: link, or a Google Maps link
     * with the place's coordinates in it.
     */
    static double[] parse(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("(-?\\d{1,2}(?:\\.\\d+)?)\\s*,\\s*(-?\\d{1,3}(?:\\.\\d+)?)").matcher(text);
        while (m.find()) {
            try {
                double lat = Double.parseDouble(m.group(1)), lng = Double.parseDouble(m.group(2));
                if (Math.abs(lat) <= 90 && Math.abs(lng) <= 180) return new double[]{lat, lng};
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static String format(double lat, double lng) {
        return String.format(Locale.US, "%.6f, %.6f", lat, lng);
    }

    // endregion

    // region Starting and stopping

    /** Called when Maps starts: follows the switch from now on. */
    static synchronized void register(Context appContext) {
        if (context != null || !patched() || !(appContext instanceof Application)) return;
        // One process feeds the providers: Maps' main one.
        if (!appContext.getPackageName().equals(Application.getProcessName())) return;
        context = appContext;
        SharedPreferences preferences = MorpheSettings.preferences(appContext);
        if (preferences == null) return;
        listener = (p, key) -> {
            if (MorpheSettings.LOCATION_SPOOF.equals(key)) update();
        };
        preferences.registerOnSharedPreferenceChangeListener(listener);
        // Android lets a foreground service start only while Maps is in front: when Maps was started in the
        // background, its notification waits for a Maps screen.
        ((Application) appContext).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(android.app.Activity activity) {
                if (handler != null && !LocationSpoofService.running) startService(appContext);
                SpoofDrag.attach(activity);
            }
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityStarted(android.app.Activity a) {}
            @Override public void onActivityPaused(android.app.Activity a) {}
            @Override public void onActivityStopped(android.app.Activity a) {}
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
        update();
    }

    /** Starts or stops by the switch. */
    static synchronized void update() {
        Context c = context;
        if (c == null) return;
        if (enabled()) {
            start(c);
        } else {
            stop(c);
        }
    }

    private static void start(Context c) {
        if (handler != null) return;
        thread = new HandlerThread("MorpheLocationSpoof");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> {
            // Before the test providers replace the real ones. Android often has only the spoof's own fixes left,
            // so the one the spoof saved last is kept then.
            double[] real = realLocation(c);
            if (real != null) saveHome(c, real);
            else {
                SharedPreferences preferences = MorpheSettings.preferences(c);
                home = parse(preferences == null ? null : preferences.getString(KEY_HOME, null));
            }
            if (!addProviders(c)) return;
            PlayServicesMock.start(c, handler);
            double[] point = savedPoint();
            if (point == null) point = realLocation(c);
            if (point != null) {
                latitude = point[0];
                longitude = point[1];
                if (savedPoint() == null) setPoint(c, point[0], point[1]);
            }
            lastTick = SystemClock.elapsedRealtime();
            loop();
        });
        startService(c);
        Log.i(TAG, "location spoof: on");
    }

    private static void startService(Context c) {
        try {
            Intent service = new Intent(c, LocationSpoofService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(service);
            else c.startService(service);
        } catch (Throwable t) {
            // Maps is in the background: the spoof runs meanwhile, and the notification waits for a Maps screen.
            Log.w(TAG, "location spoof: no notification yet", t);
        }
    }

    private static void stop(Context c) {
        Handler h = handler;
        if (h == null) {
            // Left over from a run that ended without cleaning up (Maps was stopped).
            if (isMockApp(c)) new Thread(() -> removeProviders(c)).start();
            return;
        }
        HandlerThread t = thread;
        handler = null;
        thread = null;
        SpoofDrag.homeChanged();
        h.removeCallbacksAndMessages(null);
        // At once, not on the thread that is ending: a spoof turned straight back on connects anew.
        PlayServicesMock.stop(c);
        h.post(() -> {
            removeProviders(c);
            t.quitSafely();
        });
        route = null;
        pendingRoute = null;
        speed = 0;
        driving = false;
        pace = PACE_LIMIT;
        homing = false;
        try {
            c.stopService(new Intent(c, LocationSpoofService.class));
        } catch (Throwable ignored) {
        }
        Log.i(TAG, "location spoof: off");
    }

    /** Turns the switch off, from the notification's Stop button. */
    static void turnOff(Context c) {
        SharedPreferences preferences = MorpheSettings.preferences(c);
        if (preferences != null) preferences.edit().putBoolean(MorpheSettings.LOCATION_SPOOF, false).apply();
        update();
    }

    /** Whether a tap on the locate button's house is fetching the real location. */
    private static volatile boolean homing;

    /** The last real location known: read when the spoof starts, and fetched by the house. */
    private static volatile double[] home;

    /** How near the real location the spoof counts as there, so the house is not shown. */
    private static final double HOME_METERS = 25;

    private static void saveHome(Context c, double[] point) {
        home = point;
        SharedPreferences preferences = MorpheSettings.preferences(c);
        if (preferences != null) preferences.edit().putString(KEY_HOME, format(point[0], point[1])).apply();
    }

    static boolean isHoming() {
        return homing;
    }

    /** Whether the spoof holds at the real location (as last known). */
    static boolean atHome() {
        double[] h = home;
        double lat = latitude, lng = longitude;
        return h != null && !Double.isNaN(lat) && route == null && meters(lat, lng, h[0], h[1]) < HOME_METERS;
    }

    private static final long HOME_TIMEOUT_MS = 15000;

    /**
     * Moves the spoofed point to where the phone really is, from the locate button's house. The test providers are
     * taken away for a moment so Android's own ones answer again, one fresh fix is asked for (the newest last known one
     * if none comes in time), and the spoof holds there.
     */
    static void toRealLocation(Context c) {
        Handler h = handler;
        if (h == null || homing || c == null) return;
        homing = true;
        SpoofDrag.homeChanged();
        Log.i(TAG, "location spoof: moving to the real location");
        h.post(() -> {
            LocationManager manager = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            providersAdded = false; // publish() pauses; the button spins meanwhile
            for (String provider : providers()) {
                try {
                    manager.removeTestProvider(provider);
                } catch (Throwable ignored) {
                }
            }
            boolean[] finished = {false};
            Runnable[] timeout = {null};
            java.util.function.Consumer<Location> finish = location -> {
                if (finished[0]) return;
                finished[0] = true;
                h.removeCallbacks(timeout[0]);
                double[] point = location != null
                        ? new double[]{location.getLatitude(), location.getLongitude()}
                        : realLocation(c);
                // Android often has only the spoof's own fixes left: then the real location the spoof saw last.
                if (point == null) point = home;
                if (point != null) {
                    // There before the button is drawn again, so it goes from the spinner straight to Maps' own image.
                    saveHome(c, point);
                    latitude = point[0];
                    longitude = point[1];
                }
                homing = false;
                if (handler != h) return; // turned off meanwhile
                addProviders(c); // the button shows Maps' own image again once the spoof is there
                if (point != null) {
                    setPoint(c, point[0], point[1]);
                    Log.i(TAG, "location spoof: moved to the real location " + format(point[0], point[1]));
                } else {
                    tick();
                    new Handler(Looper.getMainLooper()).post(() ->
                            Toast.makeText(c, "No real location yet", Toast.LENGTH_SHORT).show());
                }
            };
            timeout[0] = () -> finish.accept(null);
            h.postDelayed(timeout[0], HOME_TIMEOUT_MS);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Not fused: it answers at once with the spoofed fix it still has.
                for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                    try {
                        manager.getCurrentLocation(provider, null, h::post, location -> {
                            if (location != null && !mock(location)) finish.accept(location);
                        });
                    } catch (Throwable t) {
                        Log.w(TAG, "location spoof: real fix from " + provider, t);
                    }
                }
            } else {
                finish.accept(null);
            }
        });
    }

    private static String[] providers() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER}
                : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
    }

    private static boolean addProviders(Context c) {
        LocationManager manager = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        providersAdded = false;
        try {
            for (String provider : providers()) {
                try {
                    manager.removeTestProvider(provider);
                } catch (IllegalArgumentException ignored) {
                    // Wasn't there.
                }
                boolean gps = LocationManager.GPS_PROVIDER.equals(provider);
                manager.addTestProvider(provider, !gps, gps, false, false, true, true, true,
                        android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE);
                manager.setTestProviderEnabled(provider, true);
            }
            providersAdded = true;
            SpoofDrag.homeChanged();
            return true;
        } catch (SecurityException e) {
            Log.w(TAG, "location spoof: Maps is not the mock location app", e);
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "location spoof: providers", t);
            return false;
        }
    }

    private static void removeProviders(Context c) {
        LocationManager manager = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        for (String provider : providers()) {
            try {
                manager.removeTestProvider(provider);
            } catch (Throwable ignored) {
            }
        }
        providersAdded = false;
        SpoofDrag.homeChanged();
    }

    @SuppressWarnings("deprecation")
    private static boolean mock(Location location) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? location.isMock() : location.isFromMockProvider();
    }

    /** The newest real fix Android has (none of the spoof's own). */
    private static double[] realLocation(Context c) {
        try {
            LocationManager manager = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            Location best = null;
            for (String provider : manager.getAllProviders()) {
                Location location = manager.getLastKnownLocation(provider);
                if (location != null && !mock(location) && (best == null || location.getTime() > best.getTime())) best = location;
            }
            return best == null ? null : new double[]{best.getLatitude(), best.getLongitude()};
        } catch (Throwable t) {
            return null;
        }
    }

    // endregion

    // region Maps' hooks

    /**
     * Injection point: Maps' navigation has a new active guider, which follows one route (navigation started, a new
     * route was chosen or found), or none (navigation ended).
     */
    public static void onGuider(Object guider) {
        if (handler == null) return;
        try {
            Object selected = guider == null ? null : guiderRoute(guider);
            Route current = route, pending = pendingRoute;
            if (selected != null && ((current != null && current.source == selected)
                    || (pending != null && pending.source == selected))) {
                return;
            }
            Route next = selected == null ? null : Route.of(selected);
            pendingRoute = next;
            routeChanged = true;
            Log.i(TAG, next == null ? "location spoof: no route"
                    : "location spoof: route of " + next.lat.length + " points, " + Math.round(next.length) + " m");
        } catch (Throwable t) {
            Log.w(TAG, "location spoof: route", t);
        }
    }

    /**
     * Injection point: the map was tapped or long pressed ([kind] 1 is a tap, 2 a long press) at [latLng], Maps' LatLng, which
     * prints as "lat/lng: (lat,lng)".
     */
    public static void onMapPressed(int kind, Object latLng) {
        if (handler == null) return;
        Log.d(TAG, "location spoof: press " + kind + " " + latLng + (route != null ? " while driving" : ""));
        if (kind != 2 || !longPressMoves() || route != null) return;
        double[] point = latLng == null ? null : parse(latLng.toString());
        if (point == null) return;
        setPoint(context, point[0], point[1]);
        Context c = context;
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(c, "Spoofed location moved here", Toast.LENGTH_SHORT).show());
    }

    /** Called with each speed limit the navigation speedometer shows: [limit] in its units, or 0 or less for none. */
    static void onSpeedLimit(int limit, boolean kmh) {
        speedLimit = limit <= 0 ? 0 : kmh ? limit / 3.6 : limit * 0.44704;
        kilometers = kmh;
    }

    // endregion

    // region Moving

    /** Injection point: Maps' motion sensor listener is about to post its update. Any thread. */
    public static void onMotionUpdate() {
        Handler h = handler;
        if (h == null) return;
        long due = SystemClock.uptimeMillis() + AFTER_UPDATE_MS;
        h.post(() -> {
            if (due - timedFix < NEXT_FIX_MS) return;
            timedFix = due;
            h.removeCallbacks(LOOP);
            h.postAtTime(LOOP, due);
        });
    }

    /** One instance, so a tick run early can take the waiting one back. */
    private static final Runnable LOOP = LocationSpoof::loop;

    private static void loop() {
        Handler h = handler;
        if (h == null) return;
        try {
            tick();
        } catch (Throwable t) {
            Log.w(TAG, "location spoof: tick", t);
        }
        // Without Maps' motion updates (outside navigation, or its location engine idle) this is what keeps the fixes
        // coming; one timed from an update takes its place.
        h.postDelayed(LOOP, TICK_MS);
    }

    private static void tick() {
        long now = SystemClock.elapsedRealtime();
        double seconds = Math.min(3, Math.max(0, (now - lastTick) / 1000.0));
        lastTick = now;

        if (routeChanged) {
            routeChanged = false;
            Route next = pendingRoute;
            pendingRoute = null;
            if (next != null && !Double.isNaN(latitude)) next.distance = next.project(latitude, longitude);
            if (next == null && route != null && !Double.isNaN(latitude)) {
                // The drive ended: hold still where it got to.
                setPoint(context, latitude, longitude);
            }
            // A new drive waits for the drive button; another route on the same drive carries on as before.
            if (next == null || route == null) {
                driving = false;
                pace = PACE_LIMIT;
            }
            route = next;
            speed = next == null ? 0 : speed;
        }

        Route r = route;
        if (r != null) {
            // Without its button the drive starts by itself, at the limit.
            boolean button = MorpheSettings.showDriveButton();
            step(r, driving || !button, button ? pace : PACE_LIMIT, seconds);
            double[] at = r.at(r.distance);
            latitude = at[0];
            longitude = at[1];
            bearing = r.bearing(r.distance);
            if (r.distance >= r.length) driving = false;
        }

        if (!Double.isNaN(latitude)) publish();
    }

    /** Drives [seconds] along the route, or brakes to a stop when [go] is off. */
    private static void step(Route r, boolean go, int chosen, double seconds) {
        double target = 0;
        if (go && r.distance < r.length) {
            target = speedLimit > 0 ? speedLimit : DEFAULT_SPEED;
            if (chosen == PACE_OVER) target += kilometers ? 25 / 3.6 : 15 * 0.44704;
            target = Math.min(target, r.safeSpeed(r.distance));
            target = Math.min(target, Math.sqrt(2 * DECELERATION * (r.length - r.distance)) + 1);
        }
        double v = speed;
        v = target > v
                ? Math.min(target, v + ACCELERATION * seconds)
                : Math.max(target, v - (go ? DECELERATION : BRAKING) * seconds);
        r.distance = Math.min(r.length, r.distance + (v + speed) / 2 * seconds);
        speed = r.distance >= r.length ? 0 : v;
    }

    private static void publish() {
        if (!providersAdded) return;
        LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        boolean moving = speed > 0.1;
        for (String provider : providers()) {
            Location location = new Location(provider);
            location.setLatitude(latitude);
            location.setLongitude(longitude);
            location.setAccuracy(LocationManager.NETWORK_PROVIDER.equals(provider) ? 20 : 4);
            location.setTime(System.currentTimeMillis());
            location.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            location.setSpeed((float) speed);
            if (moving) location.setBearing((float) bearing);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                location.setSpeedAccuracyMetersPerSecond(0.5f);
                if (moving) location.setBearingAccuracyDegrees(5);
                location.setVerticalAccuracyMeters(6);
            }
            location.setAltitude(30);
            if (LocationManager.GPS_PROVIDER.equals(provider)) {
                // The extras Android's own GPS provider adds to its fixes.
                Bundle extras = new Bundle();
                extras.putInt("satellites", SATELLITES);
                extras.putInt("meanCn0", MEAN_SIGNAL);
                extras.putInt("maxCn0", MAX_SIGNAL);
                location.setExtras(extras);
            }
            try {
                manager.setTestProviderLocation(provider, location);
                if (LocationManager.GPS_PROVIDER.equals(provider)) {
                    Location fused = new Location(location);
                    fused.setProvider("fused");
                    PlayServicesMock.set(fused);
                }
            } catch (SecurityException e) {
                // No longer the mock location app.
                Log.w(TAG, "location spoof: mock location app changed", e);
                providersAdded = false;
                PlayServicesMock.stop(context);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "location spoof: " + provider, t);
            }
        }
    }

    /** A route's line, with the distance from its start to each point and how far along it the location is. */
    private static final class Route {
        final Object source;
        final double[] lat, lng, along;
        final double length;
        double distance;

        private Route(Object source, double[] lat, double[] lng) {
            this.source = source;
            this.lat = lat;
            this.lng = lng;
            along = new double[lat.length];
            for (int i = 1; i < lat.length; i++) along[i] = along[i - 1] + meters(lat[i - 1], lng[i - 1], lat[i], lng[i]);
            length = along[along.length - 1];
        }

        static Route of(Object source) {
            List<?> points = routePoints(source);
            if (points == null || points.size() < 2) return null;
            List<double[]> kept = new ArrayList<>(points.size());
            for (Object point : points) {
                double[] p = {pointLatitude(point), pointLongitude(point)};
                if (kept.isEmpty() || !java.util.Arrays.equals(kept.get(kept.size() - 1), p)) kept.add(p);
            }
            if (kept.size() < 2) return null;
            double[] lat = new double[kept.size()], lng = new double[kept.size()];
            for (int i = 0; i < kept.size(); i++) {
                lat[i] = kept.get(i)[0];
                lng[i] = kept.get(i)[1];
            }
            return new Route(source, lat, lng);
        }

        /** The segment [i, i+1] that [d] meters along falls in. */
        private int segment(double d) {
            int low = 0, high = along.length - 2;
            while (low < high) {
                int mid = (low + high + 1) >>> 1;
                if (along[mid] <= d) low = mid;
                else high = mid - 1;
            }
            return low;
        }

        double[] at(double d) {
            d = Math.max(0, Math.min(length, d));
            int i = segment(d);
            double span = along[i + 1] - along[i];
            double f = span <= 0 ? 0 : (d - along[i]) / span;
            return new double[]{lat[i] + (lat[i + 1] - lat[i]) * f, lng[i] + (lng[i + 1] - lng[i]) * f};
        }

        /** The heading at [d], from a few meters before to a few after. */
        double bearing(double d) {
            double[] a = at(d - 5), b = at(d + 5);
            if (a[0] == b[0] && a[1] == b[1]) return bearing;
            return heading(a[0], a[1], b[0], b[1]);
        }

        /** How fast it can go at [d] and still slow down in time for the turns ahead. */
        double safeSpeed(double d) {
            double safe = Double.MAX_VALUE;
            for (double ahead = 0; ahead <= LOOK_AHEAD && d + ahead < length; ahead += LOOK_STEP) {
                double s = d + ahead;
                double[] before = at(s - 15), here = at(s), after = at(s + 15);
                if (same(before, here) || same(here, after)) continue;
                double turn = Math.abs(angle(heading(before[0], before[1], here[0], here[1]),
                        heading(here[0], here[1], after[0], after[1])));
                double corner = turn > 100 ? 4.5 : turn > 60 ? 6.5 : turn > 35 ? 10 : turn > 20 ? 16 : Double.MAX_VALUE;
                if (corner == Double.MAX_VALUE) continue;
                safe = Math.min(safe, Math.sqrt(corner * corner + 2 * DECELERATION * ahead));
            }
            return safe;
        }

        /** How far along the line the point nearest to (la, ln) is. */
        double project(double la, double ln) {
            double bestDistance = Double.MAX_VALUE, best = 0;
            double cos = Math.cos(Math.toRadians(la));
            for (int i = 0; i + 1 < lat.length; i++) {
                // On a flat map around the location, in meters.
                double ax = (lng[i] - ln) * cos, ay = lat[i] - la;
                double bx = (lng[i + 1] - ln) * cos, by = lat[i + 1] - la;
                double dx = bx - ax, dy = by - ay;
                double len2 = dx * dx + dy * dy;
                double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
                double px = ax + dx * t, py = ay + dy * t;
                double off = px * px + py * py;
                if (off < bestDistance) {
                    bestDistance = off;
                    best = along[i] + (along[i + 1] - along[i]) * t;
                }
            }
            return best;
        }
    }

    private static boolean same(double[] a, double[] b) {
        return a[0] == b[0] && a[1] == b[1];
    }

    static double meters(double lat1, double lng1, double lat2, double lng2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    static double heading(double lat1, double lng1, double lat2, double lng2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dl = Math.toRadians(lng2 - lng1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    /** The turn from heading [a] to heading [b], -180 to 180 degrees. */
    static double angle(double a, double b) {
        return (b - a + 540) % 360 - 180;
    }

    // endregion
}
