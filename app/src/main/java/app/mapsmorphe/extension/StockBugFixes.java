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

    /** Injection point: whether Maps' parts are drawn without their outline, like the search box. */
    public static boolean hideOutlines() {
        return on();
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

    static synchronized void register(Context context) {
        if (registered || !(context instanceof Application) || !patched()) return;
        registered = true;
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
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
            if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || !on()) return;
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
                    if (list instanceof ViewGroup) widen(row, (ViewGroup) list, boxId == 0 ? null : activity.findViewById(boxId));
                } catch (Throwable t) {
                    Log.e(TAG, "Stock bug fixes: could not widen the search badges", t);
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "Stock bug fixes: could not start", t);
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
