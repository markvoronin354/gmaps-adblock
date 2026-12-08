package app.mapsmorphe.extension;

import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The speed cameras', Flock cameras' and Waze alerts' pins on Maps' own map. Maps draws the account's personal
 * places -- Home and Work, labels, each saved place with its list's icon -- through one label generator. The
 * patch routes that generator's place list through {@link #withLocal}, so the pins are drawn the same way, among
 * the map's own labels, and asks it to draw again whenever they change. Each kind of pin is a list of its own, with
 * an emoji as its icon.
 *
 * Maps hides the generator whenever a route is drawn, in directions and in navigation. While any of the pins can
 * be drawn, {@link #visible} keeps it shown and {@link #withLocal} hands it only the pins: Maps' own places stay
 * off the route, as Maps intends.
 *
 * Ported from bearinmindcat's morphe-patches (GPLv3), where this is org.ungoogled.ui.SavedOnMap, without the part
 * for Local saved. The route toggle hook is the same as in JohninNL's Dutch App Patches (GPLv3).
 */
public final class MapPins {
    private MapPins() {}

    private static WeakReference<Object> generator = new WeakReference<>(null);
    /** Our places in the generator's list now: taken out before the next ones go in. */
    private static final Set<Object> ours = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final String TAG = "MapsMorphe";
    /** Generators Maps wants hidden for a route, kept shown for the pins (weakly; generators keep identity). */
    private static final Set<Object> routeOnly = Collections.newSetFromMap(new WeakHashMap<>());
    /** Generators turned on now (weakly). */
    private static final Set<Object> generatorsOn = Collections.newSetFromMap(new WeakHashMap<>());
    /** Each generator's own places (Maps' list without ours), to draw again once the route is gone. */
    private static final Map<Object, Object> mapsPlaces = new WeakHashMap<>();

    /**
     * From the start of the generator's place setter: [places] (the account's) with the phone's added --
     * only the warning pins while a route is drawn.
     */
    public static Object withLocal(Object labels, Object places) {
        try {
            generator = new WeakReference<>(labels);
            boolean route;
            synchronized (routeOnly) {
                route = routeOnly.contains(labels);
            }
            List<Object> maps = new ArrayList<>();
            synchronized (ours) {
                if (places instanceof Iterable) for (Object o : (Iterable<?>) places) if (!ours.contains(o)) maps.add(o);
                ours.clear();
            }
            synchronized (routeOnly) {
                mapsPlaces.put(labels, immutable(new ArrayList<>(maps)));
            }
            if (debug()) android.util.Log.d("MapsMorphe", "map pins: draw, route " + route + ", " + maps.size() + " of Maps' places");
            List<Object> out = new ArrayList<>();
            if (!route) {
                boolean showLabels = MorpheSettings.get(MorpheSettings.LABELS_ON_MAP);
                for (Object o : maps) if (showLabels || !customLabel(o)) out.add(o);
            }
            List<Object> mine = new ArrayList<>(SpeedCameras.mapItems());
            mine.addAll(WazeAlerts.mapItems());
            synchronized (ours) {
                ours.addAll(mine);
            }
            out.addAll(mine);
            return immutable(out);
        } catch (Throwable t) {
            android.util.Log.w("MapsMorphe", "map pins", t);
            return places;
        }
    }

    /** A place with a label of the account's own (a blue flag), not Home, Work, a saved list's place or a pin. */
    private static boolean customLabel(Object place) {
        try {
            return "NICKNAME".equals(aliasName(place));
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * From the start of the route visibility toggle, with its generator (null while it is not created):
     * Maps [wanted] it shown, or hidden for a route. Hidden only when no pin could be drawn on the route.
     */
    public static boolean visible(Object labels, boolean wanted) {
        if (labels == null) return wanted;
        try {
            boolean changed;
            synchronized (routeOnly) {
                if (wanted) changed = routeOnly.remove(labels);
                else if (pinsOnRoute()) changed = routeOnly.add(labels);
                else {
                    routeOnly.remove(labels);    // hidden for real: it comes back with everything
                    return false;
                }
            }
            if (changed) {
                if (debug()) android.util.Log.d("MapsMorphe", "map pins: " + (wanted ? "route gone, all places" : "route drawn, pins only"));
                generator = new WeakReference<>(labels);
                refresh();
            }
            return true;
        } catch (Throwable t) {
            android.util.Log.w("MapsMorphe", "map pins", t);
            return wanted;
        }
    }

    private static boolean debug() {
        return android.util.Log.isLoggable("MapsMorphe", android.util.Log.DEBUG);
    }

    /** Whether a warning pin may be drawn: Waze alerts or cameras turned on for the map. */
    private static boolean pinsOnRoute() {
        return WazeAlerts.MAP || SpeedCameras.MAP || SpeedCameras.FLOCK_MAP;
    }

    /** From the generator's redraw: the list to draw again -- its own places, not a route's pins only. */
    public static Object placesFor(Object labels, Object current) {
        synchronized (routeOnly) {
            Object kept = mapsPlaces.get(labels);
            return kept != null ? kept : current;
        }
    }

    /** From the generator turning on or off, with the map: on, it draws the phone's places too. */
    public static void shown(Object labels, boolean on) {
        // Maps asks again and again while a route is drawn (kept on by visible()): draw only when it comes on.
        synchronized (routeOnly) {
            if (on ? !generatorsOn.add(labels) : !generatorsOn.remove(labels)) return;
        }
        if (debug()) android.util.Log.d("MapsMorphe", "map pins: generator " + (on ? "on" : "off"));
        if (!on) return;
        generator = new WeakReference<>(labels);
        refresh();
    }

    /** Draws the phone's places again: after any change to Local saved. */
    static void refresh() {
        Object labels = generator.get();
        if (labels == null) return;
        main.post(() -> {
            try {
                redraw(labels);
            } catch (Throwable t) {
                android.util.Log.w("MapsMorphe", "map pins", t);
            }
        });
    }

    /** Maps' side of the pins, written by the module against Maps' classes. */
    public interface Impl {
        void redraw(Object labels) throws Throwable;
        String aliasName(Object place) throws Throwable;
        Object immutable(List<Object> places) throws Throwable;
        Object listInfo(String id, String type, String name, String emoji) throws Throwable;
        Object item(long high, long low, double lat, double lng, String title, String subtitle, int alias, Object list, boolean starred) throws Throwable;
    }

    public static volatile Impl impl;

    /** The generator draws its place list again (through withLocal). */
    static void redraw(Object labels) throws Throwable { if (impl != null) impl.redraw(labels); }

    /** The name of a personal place's alias (HOME, WORK, NICKNAME), or null. */
    static String aliasName(Object place) {
        try { return impl == null ? null : impl.aliasName(place); } catch (Throwable t) { return null; }
    }

    /** Maps' own immutable list of [places]. */
    static Object immutable(List<Object> places) {
        try { return impl == null ? places : impl.immutable(places); } catch (Throwable t) { return places; }
    }

    /** Maps' description of the list [id] -- [type] is its kind's name; a CUSTOM list with an [emoji] is drawn with it. */
    static Object listInfo(String id, String type, String name, String emoji) {
        try { return impl == null ? null : impl.listInfo(id, type, name, emoji); } catch (Throwable t) {
            android.util.Log.w("MapsMorphe", "map pins: list", t);
            return null;
        }
    }

    /** One of Maps' personal places at [lat],[lng]; see Impl. */
    static Object item(long high, long low, double lat, double lng, String title, String subtitle, int alias, Object list, boolean starred) {
        try { return impl == null ? null : impl.item(high, low, lat, lng, title, subtitle, alias, list, starred); } catch (Throwable t) {
            android.util.Log.w("MapsMorphe", "map pins: item", t);
            return null;
        }
    }
}
