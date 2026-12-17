package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Hides the Gemini button (the blue sparkle in a ring) at the right of the navigation footer, opposite the exit button.
 * <p>
 * Maps shows it from a view of its own, which the footer lays out like the exit button on the other side. The button
 * is found in the view tree, each time a screen resumes and then every few hundred milliseconds: by the name of its
 * resource id or its description when those mention Gemini or Ask Maps, and otherwise as the clickable round button at
 * the right of the footer that mirrors the exit button at the left. It is made invisible rather than gone, so the trip
 * summary between the two keeps its place, and it stays invisible however often Maps shows it again.
 */
public final class NavGeminiButton {
    private static final String TAG = "GMapsAdblock";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final long SCAN_INTERVAL_MS = 400;
    private static final long DUMP_AFTER_MS = 6000;

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener listener;
    private static WeakReference<View> hidden = new WeakReference<>(null);
    private static long lastScan, startedAt, navigatingAt;
    private static boolean dumped, navigating;

    private NavGeminiButton() {}

    /** Called by the module when the switch is on. */
    public static synchronized void register(Application app) {
        if (registered || app == null) return;
        registered = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) { start(activity); }
            @Override public void onActivityPaused(Activity activity) { stop(activity); }
            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
        Log.i(TAG, "Gemini button in navigation: listening");
    }

    private static void start(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
        stop(current);
        current = activity;
        startedAt = SystemClock.uptimeMillis();
        dumped = false;
        lastScan = 0;
        navigatingAt = 0;
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        listener = () -> {
            if (current == activity) update(activity);
            return true;
        };
        observer = content.getViewTreeObserver();
        observer.addOnPreDrawListener(listener);
    }

    private static void stop(Activity activity) {
        if (activity == null || activity != current) return;
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(listener);
        observer = null;
        listener = null;
        current = null;
    }

    private static void update(Activity activity) {
        try {
            View button = hidden.get();
            if (!MorpheSettings.hideNavGemini()) {
                if (button != null) {
                    button.setVisibility(View.VISIBLE);
                    hidden.clear();
                }
                return;
            }
            long now = SystemClock.uptimeMillis();
            // The button Maps made once is the one it keeps, and it is hidden again before every frame.
            if (button != null && button.isAttachedToWindow()) {
                if (button.getVisibility() != View.INVISIBLE) button.setVisibility(View.INVISIBLE);
            } else if (button != null) {
                hidden.clear();
            }
            if (now - lastScan < SCAN_INTERVAL_MS) return;
            lastScan = now;
            if (button != null && button.isAttachedToWindow()) return;
            View found = find(activity);
            if (found != null) {
                found.setVisibility(View.INVISIBLE);
                hidden = new WeakReference<>(found);
                Log.i(TAG, "Gemini button in navigation: hidden " + describe(found));
            } else if (!dumped && now - startedAt > DUMP_AFTER_MS && navigating(activity)) {
                dumped = true;
                dump(activity);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Gemini button in navigation: failed", t);
        }
    }

    // ---- finding the button ----

    private static View find(Activity activity) {
        View root = activity.getWindow().getDecorView();
        Rect window = new Rect();
        root.getWindowVisibleDisplayFrame(window);
        // Maps 26.40: the sparkle is the clickable at the right of the navigation sheet's header (described as "Voice
        // search"), opposite "Close navigation".
        View inHeader = inNavHeader(activity, window);
        if (inHeader != null) return inHeader;
        // The searches below walk the whole view tree: only while navigating, not on every idle map screen.
        if (!navigating(activity)) return null;
        int bottomEdge = window.bottom - (int) (window.height() * 0.28f);
        List<View> clickable = new ArrayList<>();
        View[] named = new View[1];
        walk(root, activity.getResources(), bottomEdge, named, clickable);
        if (named[0] != null) return named[0];
        return mirror(activity, clickable, window);
    }

    private static boolean navigating(Activity activity) {
        long now = SystemClock.uptimeMillis();
        if (now - navigatingAt > 1500) {
            navigatingAt = now;
            navigating = PowerSavingMode.isNavigating(activity);
        }
        return navigating;
    }

    private static View inNavHeader(Activity activity, Rect window) {
        Resources resources = activity.getResources();
        int sheetId = resources.getIdentifier("nav_sheet", "id", activity.getPackageName());
        View sheet = sheetId == 0 ? null : activity.findViewById(sheetId);
        if (sheet == null || !sheet.isShown()) return null;
        int headerId = resources.getIdentifier("header", "id", activity.getPackageName());
        View header = headerId == 0 ? null : sheet.findViewById(headerId);
        if (header == null) return null;
        float density = resources.getDisplayMetrics().density;
        View[] best = new View[1];
        rightmostButton(header, window, density, best);
        View target = best[0];
        if (target == null) return null;
        // Maps wraps the button in frames of its own, each holding only the next one: the outermost is hidden.
        while (target.getParent() instanceof android.widget.FrameLayout) {
            android.widget.FrameLayout parent = (android.widget.FrameLayout) target.getParent();
            if (parent.getChildCount() != 1 || parent.getId() != View.NO_ID || parent.getWidth() > 90 * density) break;
            target = parent;
        }
        return target;
    }

    private static void rightmostButton(View view, Rect window, float density, View[] best) {
        if (view.getVisibility() == View.GONE) return;
        if (view.isClickable() && view.isShown() && view.getWidth() > 0 && view.getWidth() <= 100 * density
                && view.getHeight() <= 100 * density) {
            if (center(view) > window.left + window.width() * 0.75f && (best[0] == null || center(view) > center(best[0]))) {
                best[0] = view;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) rightmostButton(group.getChildAt(i), window, density, best);
        }
    }

    private static void walk(View view, Resources resources, int bottomEdge, View[] named, List<View> clickable) {
        if (named[0] != null || view.getVisibility() == View.GONE) return;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        // Only the bottom of the screen matters: the footer.
        if (at[1] + view.getHeight() < bottomEdge) return;
        if (view.getWidth() > 0 && view.getHeight() > 0 && at[1] >= bottomEdge - view.getHeight() / 2) {
            if (mentionsGemini(view, resources)) {
                named[0] = view;
                return;
            }
            if (view.isClickable() && view.isShown()) clickable.add(view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) walk(group.getChildAt(i), resources, bottomEdge, named, clickable);
        }
    }

    private static boolean mentionsGemini(View view, Resources resources) {
        int id = view.getId();
        if (id != View.NO_ID && id > 0x00FFFFFF) {
            try {
                String name = resources.getResourceEntryName(id).toLowerCase();
                if (name.contains("gemini") || name.contains("ask_maps") || name.contains("askmaps")
                        || name.contains("assistant") || name.contains("ask_button") || name.contains("ask_fab")) {
                    return true;
                }
            } catch (Resources.NotFoundException ignored) {
            }
        }
        CharSequence description = view.getContentDescription();
        if (description != null) {
            String text = description.toString().toLowerCase();
            return text.contains("gemini") || text.contains("ask maps") || text.equals("ask");
        }
        return false;
    }

    /**
     * The footer is symmetric: the exit button at the left, the trip summary in the middle and the Gemini button at the
     * right, the same size as the exit button. A round clickable at the right with a twin at the left is the one.
     */
    private static View mirror(Activity activity, List<View> clickable, Rect window) {
        float density = activity.getResources().getDisplayMetrics().density;
        View left = null, right = null;
        for (View v : clickable) {
            int w = v.getWidth(), h = v.getHeight();
            if (Math.abs(w - h) > 4 * density || w < 36 * density || w > 80 * density) continue;
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            float centerX = at[0] + w / 2f;
            if (centerX < window.left + window.width() * 0.25f) {
                if (left == null || centerX < center(left)) left = v;
            } else if (centerX > window.left + window.width() * 0.75f) {
                if (right == null || centerX > center(right)) right = v;
            }
        }
        if (left == null || right == null) return null;
        int[] a = new int[2], b = new int[2];
        left.getLocationOnScreen(a);
        right.getLocationOnScreen(b);
        boolean sameSize = Math.abs(left.getWidth() - right.getWidth()) <= 3 * density;
        boolean sameRow = Math.abs((a[1] + left.getHeight() / 2) - (b[1] + right.getHeight() / 2)) <= 6 * density;
        if (!sameSize || !sameRow) return null;
        // The ring may be a wrapper around the clickable: hide the outermost view that is just the button.
        View target = right;
        while (target.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) target.getParent();
            if (parent.getChildCount() != 1 || parent.getWidth() > target.getWidth() + 8 * density
                    || parent.getHeight() > target.getHeight() + 8 * density) {
                break;
            }
            target = parent;
        }
        return target;
    }

    private static float center(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return at[0] + v.getWidth() / 2f;
    }

    // ---- diagnostics ----

    private static String describe(View v) {
        String id = "";
        if (v.getId() != View.NO_ID && v.getId() > 0x00FFFFFF) {
            try {
                id = v.getResources().getResourceEntryName(v.getId());
            } catch (Resources.NotFoundException ignored) {
            }
        }
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return v.getClass().getName() + " id=" + id + " desc=" + v.getContentDescription() + " at=" + at[0] + ","
                + at[1] + " " + v.getWidth() + "x" + v.getHeight();
    }

    /** The button was not found: log the clickable views of the footer so the next build can name it. */
    private static void dump(Activity activity) {
        View root = activity.getWindow().getDecorView();
        Rect window = new Rect();
        root.getWindowVisibleDisplayFrame(window);
        Log.i(TAG, "Gemini button in navigation: not found, footer views follow");
        dumpTree(root, window.bottom - (int) (window.height() * 0.28f), 0);
    }

    private static void dumpTree(View view, int bottomEdge, int depth) {
        if (view.getVisibility() != View.VISIBLE || depth > 24) return;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        if (at[1] + view.getHeight() < bottomEdge) return;
        Log.i(TAG, "  footer view: " + "-".repeat(Math.min(depth, 24)) + " " + describe(view)
                + (view.isClickable() ? " clickable" : ""));
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) dumpTree(group.getChildAt(i), bottomEdge, depth + 1);
        }
    }
}
