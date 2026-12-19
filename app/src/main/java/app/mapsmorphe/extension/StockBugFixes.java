package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Fixes for bugs of Google Maps itself. All of them follow the "Stock Google Maps bug fixes" switch, read once when
 * Maps draws the part, so a change shows after a restart.
 * <p>
 * Outlines: Maps draws the search box without an outline, but the badges under it and its small round map buttons
 * (Layers, locate, compass) with a thin dark one. The patch lets {@link #outlineWidth} and {@link #hideOutlines} decide
 * those outlines, and the buttons Morphe adds (Report, Driving mode's) follow them. Without its server's parameters
 * (the first launch after installing or clearing data) Maps draws the search box in an older style with an outline too,
 * which {@link #searchBoxBackground} drops.
 * <p>
 * Dark theme on the first launch: {@link #setDarkModeEarly} sets Maps' dark state early in onCreate rather than in
 * onStart, so the map's container is not white until the map draws.
 * <p>
 * Speaker icons: the sound button's muted and volume up icons draw a small stray speck inside their outer sound wave,
 * as Maps draws the arcs of their SVG paths wrong. The patch adds copies whose arcs are written as curves, and
 * {@link #soundIcon} gives Maps those in place of its own.
 * <p>
 * Search badges: the list of badges starts a little in from the screen's edge. Its badges are drawn past that, up to
 * the edge, but not while the list is stretched: pulling past the end of the row cut the leftmost badge off in a
 * straight line, with a gap beside it. A badge scrolling out also disappeared before reaching the edge. The space is
 * moved into the list's own padding, so the list reaches the edge and the badges rest where they did.
 */
@SuppressWarnings("unused")
public final class StockBugFixes {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    private static boolean registered;
    /** Whether the module asked for the fixes that work on views alone (see {@link #registerViewFixes}). */
    private static boolean viewFixesOnly;
    private static final Map<Activity, Boolean> watched = new WeakHashMap<>();
    /** The left and right padding Maps gave each list of badges. */
    private static final Map<View, int[]> padding = new WeakHashMap<>();

    /**
     * The patch replaces this method to answer yes.
     */
    public static boolean patched() { return MorpheSettings.patched("StockBugFixes"); }

    /** Whether the fixes are on: patched in, and the switch on. */
    static boolean on() {
        return patched() && MorpheSettings.stockBugFixes();
    }

    /**
     * Whether the fixes that work on views are on: patched in, or asked for alone by the module, and the switch on.
     * That is the search badges' padding and outline, and the outlines of the buttons Morphe adds.
     */
    private static boolean viewFixesOn() {
        return (patched() || viewFixesOnly) && MorpheSettings.stockBugFixes();
    }

    /** For the module's own hooks: whether the fixes it has are on (patched in, or asked for, and the switch on). */
    public static boolean fixesOn() {
        return viewFixesOn();
    }

    /** Injection point: whether Maps' parts are drawn without their outline, like the search box. */
    public static boolean hideOutlines() {
        return viewFixesOn();
    }

    /**
     * Injection point: the width Maps gives a badge's outline, in dp.
     *
     * @return 0 while outlines are hidden, else Maps' own width.
     */
    public static int outlineWidth(int width) {
        return hideOutlines() ? 0 : width;
    }

    /**
     * Injection point: the search box's background in Maps' older style, a filled rounded shape with an outline 1 dp
     * wide (very dark grey in the dark theme). Maps picks that style while it has none of its server's parameters, as
     * on the first launch after installing or clearing its data, and from the next launch draws the box without one.
     * <p>
     * Maps' shape is made from the same fill, outline color and corner radius, with an outline 0 wide while outlines
     * are hidden.
     */
    public static Object searchBoxBackground(Object fill, Object outlineColor, Object outlineWidth, Object radius) {
        return roundedShape(fill, outlineColor, hideOutlines() ? dimension(outlineWidth, 0) : outlineWidth, radius);
    }

    /** The patch replaces this method: Maps' factory of a filled rounded shape with an outline. */
    public static Object roundedShape(Object fill, Object outlineColor, Object outlineWidth, Object radius) {
        return null;
    }

    /** The patch replaces this method: a new dimension of Maps, of the given dp, in place of the given one. */
    public static Object dimension(Object dimension, int dp) {
        return dimension;
    }

    /**
     * Injection point: in Maps' onCreate, right after its fields are injected, before it sets its layout, and again
     * right after it applies its theme.
     * <p>
     * Maps keeps whether an activity is dark in its own state, which its colors follow, but sets that state only in
     * onStart. Anything colored before then gets the light color: on the first launch after installing or clearing
     * Maps' data, the map's container, which is colored when the layout is set and shows until the map draws, was
     * white for about a sixth of a second before the dark map. The state is set here already, the way onStart sets
     * it, which then has nothing to change.
     */
    public static void setDarkModeEarly(Object controller, Activity activity) {
        if (!on() || controller == null) return;
        try {
            updateDarkMode(controller, activity);
        } catch (Throwable t) {
            Log.e(TAG, "Stock bug fixes: could not set the theme early", t);
        }
    }

    /**
     * The patch replaces this method: Maps' own update of whether the activity is dark.
     */
    public static void updateDarkMode(Object controller, Activity activity) {
    }

    /** The fixed copies of the speaker icons, by the id of Maps' own: 0 where there is none. */
    private static final Map<Integer, Integer> soundIcons = new java.util.HashMap<>();

    /**
     * Injection point: the id of a speaker icon Maps is about to draw.
     *
     * @return The id of the fixed copy while the fixes are on, else the same id.
     */
    public static int soundIcon(int id) {
        try {
            if (!on()) return id;
            Context context = MorpheSettings.context();
            if (context == null) return id;
            Integer fixed;
            synchronized (soundIcons) {
                fixed = soundIcons.get(id);
                if (fixed == null) {
                    String name = context.getResources().getResourceEntryName(id);
                    fixed = context.getResources().getIdentifier("morphe_" + name, "raw", context.getPackageName());
                    soundIcons.put(id, fixed);
                }
            }
            return fixed != 0 ? fixed : id;
        } catch (Throwable t) {
            Log.e(TAG, "Stock bug fixes: could not swap a speaker icon", t);
            return id;
        }
    }

    /**
     * The speaker icons' paths with the arcs written as curves, by the name of the icon's raw resource. Maps draws the
     * arcs of its own SVG paths wrong, which leaves a small stray speck inside the outer sound wave.
     */
    private static final Map<String, String> SOUND_ICON_PATHS = new java.util.HashMap<>();

    static {
        SOUND_ICON_PATHS.put("ic_mod_volume_off_32dp", "M3.75,3.75L1.85,5.63L8.23,12L4,12L4,20L9.33,20L16,26.67L16,19.78L20.43,24.21C19.87,24.52,19.3,24.77,18.67,24.96L18.67,27.71C20,27.4,21.24,26.86,22.36,26.15L26.37,30.16L28.25,28.28L3.75,3.75ZM13.33,20.23L10.44,17.34L6.67,17.34L6.67,14.67L10.9,14.67L13.34,17.11L13.34,20.23ZM16,5.33L16,12.22L12.55,8.78L16,5.33ZM22,16C22,16.67,21.88,17.31,21.68,17.91L18.67,14.9L18.67,10.63C20.711,11.641,22.001,13.722,22,16ZM25.33,16C25.33,11.77,22.52,8.2,18.66,7.05L18.66,4.31C24.01,5.52,28,10.29,28,16C28,18.35,27.32,20.53,26.16,22.39L24.21,20.44C24.945,19.075,25.329,17.55,25.33,16Z");
        SOUND_ICON_PATHS.put("ic_mod_volume_up_32dp", "M4,12L9.33,12L16,5.33L16,26.66L9.33,20L4,20L4,12ZM13.33,11.77L10.44,14.66L6.67,14.66L6.67,17.33L10.44,17.33L13.33,20.22L13.33,11.77ZM22,16C22,18.36,20.64,20.39,18.67,21.36L18.67,10.63C20.711,11.641,22.001,13.722,22,16ZM18.67,4.31C24.01,5.52,28,10.29,28,16C28,21.71,24.01,26.48,18.67,27.69L18.67,24.94C22.52,23.79,25.34,20.22,25.34,15.99C25.34,11.76,22.53,8.19,18.67,7.04L18.67,4.31Z");
    }

    /** The paths by the id of the icon's raw resource, once known. */
    private static final Map<Integer, String> soundIconIds = new java.util.HashMap<>();
    private static boolean soundIconIdsKnown;

    private static String soundIconPath(int id) {
        synchronized (soundIconIds) {
            if (!soundIconIdsKnown) {
                Context context = MorpheSettings.context();
                // Not known until the module hands its context over: asked again at the next resource.
                if (context == null) return null;
                soundIconIdsKnown = true;
                for (Map.Entry<String, String> icon : SOUND_ICON_PATHS.entrySet()) {
                    int found = context.getResources().getIdentifier(icon.getKey(), "raw", context.getPackageName());
                    if (found != 0) soundIconIds.put(found, icon.getValue());
                }
            }
            return soundIconIds.get(id);
        }
    }

    /**
     * For the Xposed module, which hooks the opening of a raw resource: the stream Maps gets for the speaker icons'
     * SVG, with the path that has arcs (the one with an "A") swapped for the fixed one.
     *
     * @return The stream to give Maps: the same one for any other resource, or while the fixes are off.
     */
    public static java.io.InputStream soundIconSvg(int id, java.io.InputStream original) {
        if (original == null || !fixesOn()) return original;
        String path = soundIconPath(id);
        if (path == null) return original;
        byte[] bytes;
        try {
            bytes = original.readAllBytes();
            original.close();
        } catch (Throwable t) {
            Log.e(TAG, "Stock bug fixes: could not read a speaker icon", t);
            return original;
        }
        try {
            String svg = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            String fixed = svg.replaceAll(" d=\"[^\"]*A[^\"]*\"",
                    java.util.regex.Matcher.quoteReplacement(" d=\"" + path + "\""));
            return new java.io.ByteArrayInputStream(fixed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.e(TAG, "Stock bug fixes: could not fix a speaker icon", t);
            return new java.io.ByteArrayInputStream(bytes);
        }
    }

    static synchronized void register(Context context) {
        if (registered || !(context instanceof Application) || !patched()) return;
        listen((Application) context);
    }

    /**
     * The Xposed module's entry: the fixes that work on views (the badges' padding and outline), none of those that
     * patch Maps' code, which it does not have the hooks for. Marking the whole class patched would also turn on
     * the speaker icons' and the dark theme's, which have nothing behind them here.
     */
    public static synchronized void registerViewFixes(Context context) {
        if (registered || !(context instanceof Application)) return;
        viewFixesOnly = true;
        listen((Application) context);
    }

    private static void listen(Application application) {
        registered = true;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStarted(Activity activity) {
                watch(activity);
            }

            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
            @Override public void onActivityResumed(Activity activity) { }
            @Override public void onActivityPaused(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    private static void watch(Activity activity) {
        try {
            if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || !viewFixesOn()) return;
            View content = activity.findViewById(android.R.id.content);
            if (content == null || watched.put(activity, Boolean.TRUE) != null) return;
            int rowId = id(activity, "below_search_omnibox_container");
            int listId = id(activity, "recycler_view");
            int boxId = id(activity, "mod_search_omnibox_layout");
            if (rowId == 0 || listId == 0) {
                Log.e(TAG, "Stock bug fixes: the search badges were not found");
                return;
            }
            // Maps adds the badges later, and may lay them out anew.
            content.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                try {
                    View row = activity.findViewById(rowId);
                    View list = row == null ? null : row.findViewById(listId);
                    if (list instanceof ViewGroup) {
                        widen(row, (ViewGroup) list, boxId == 0 ? null : activity.findViewById(boxId));
                        flattenBadges((ViewGroup) list);
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "Stock bug fixes: could not widen the search badges", t);
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "Stock bug fixes: could not start", t);
        }
    }

    /** The getter and setter of a chip's outline width, by the chip's class; empty where Maps has no such methods. */
    private static final Map<Class<?>, java.lang.reflect.Method[]> chipOutlines = new java.util.HashMap<>();
    private static final java.lang.reflect.Method[] NO_OUTLINE = new java.lang.reflect.Method[0];

    /**
     * Takes the outline off the badges, as the patch does by changing the width Maps gives it. Maps' badges are chips
     * of the Material library, whose own method sets the width of the outline: here it is set to 0, only where it is
     * not 0 already, which is also what a badge Maps binds anew comes with.
     */
    private static void flattenBadges(ViewGroup list) {
        if (!hideOutlines()) return;
        for (int i = 0; i < list.getChildCount(); i++) {
            View badge = list.getChildAt(i);
            Class<?> type = badge.getClass();
            if (!"com.google.android.material.chip.Chip".equals(type.getName())) continue;
            java.lang.reflect.Method[] outline;
            synchronized (chipOutlines) {
                outline = chipOutlines.get(type);
                if (outline == null) {
                    try {
                        outline = new java.lang.reflect.Method[] {
                                type.getMethod("getChipStrokeWidth"), type.getMethod("setChipStrokeWidth", float.class)};
                    } catch (Throwable t) {
                        Log.e(TAG, "Stock bug fixes: the badges' outline cannot be set in this Maps", t);
                        outline = NO_OUTLINE;
                    }
                    chipOutlines.put(type, outline);
                }
            }
            if (outline.length == 0) return;
            try {
                if ((float) outline[0].invoke(badge) != 0f) outline[1].invoke(badge, 0f);
            } catch (Throwable t) {
                Log.e(TAG, "Stock bug fixes: could not take the outline off a badge", t);
                synchronized (chipOutlines) {
                    chipOutlines.put(type, NO_OUTLINE);
                }
                return;
            }
        }
    }

    /**
     * Moves the space at the sides of the list, inside its row, into the list's padding.
     */
    private static void widen(View row, ViewGroup list, View box) {
        int left = 0;
        int right = 0;
        for (View view = list; view != row; view = (View) view.getParent()) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                if (margins.leftMargin != 0 || margins.rightMargin != 0) {
                    left += margins.leftMargin;
                    right += margins.rightMargin;
                    if (margins.isMarginRelative()) {
                        margins.setMarginStart(0);
                        margins.setMarginEnd(0);
                    }
                    margins.leftMargin = 0;
                    margins.rightMargin = 0;
                    view.setLayoutParams(margins);
                }
            }
            View parent = (View) view.getParent();
            if (parent.getPaddingLeft() != 0 || parent.getPaddingRight() != 0) {
                left += parent.getPaddingLeft();
                right += parent.getPaddingRight();
                parent.setPadding(0, parent.getPaddingTop(), 0, parent.getPaddingBottom());
            }
        }
        int beside = besideBox(row, box);
        if (left == 0 && right == 0 && beside < 0) return;

        // Added to what Maps gave the list, so doing this again does not add up.
        int[] original = padding.get(list);
        if (original == null) {
            original = new int[]{list.getPaddingLeft(), list.getPaddingRight()};
            padding.put(list, original);
        }
        int start = beside >= 0 ? beside : original[0] + left;
        // Beside the box this runs at every layout; its end is left to the search bar's evening of the ends.
        int end = beside >= 0 && left == 0 && right == 0 ? list.getPaddingRight() : original[1] + right;
        if (list.getPaddingLeft() == start && list.getPaddingRight() == end) return;
        list.setClipToPadding(false);
        // The list now starts at the edge: its badges, if already laid out, move by the space so they rest where they did.
        ListPadding.set(list, start, list.getPaddingTop(), end, list.getPaddingBottom());
    }

    /**
     * On a wide screen (a tablet) Maps puts the badges beside the search box instead of under it. The box's row ends
     * the box's own inset after it and the list starts with that inset again, so the gap between them was twice the
     * box's distance from the screen's edge. This answers the start padding that leaves the one inset, or -1 when
     * the badges are not beside the box.
     */
    private static int besideBox(View row, View box) {
        if (box == null || !box.isShown() || box.getWidth() == 0) return -1;
        int[] b = new int[2];
        int[] r = new int[2];
        box.getLocationOnScreen(b);
        row.getLocationOnScreen(r);
        int boxRight = b[0] + box.getWidth();
        boolean sameBand = r[1] < b[1] + box.getHeight() && r[1] + row.getHeight() > b[1];
        if (!sameBand || r[0] < boxRight) return -1;
        return Math.max(0, b[0] - (r[0] - boxRight));
    }

    private static int id(Activity activity, String name) {
        return activity.getResources().getIdentifier(name, "id", activity.getPackageName());
    }
}
