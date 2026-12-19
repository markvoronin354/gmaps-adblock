package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Hides the Ask Maps buttons that Maps builds as views from data this module can't reach: the one in the bar at the
 * bottom of the directions sheet (Start, Ask Maps, Add stops), and any other button named Ask Maps.
 * <p>
 * The buttons are found in the view tree, each time a screen resumes and then every few hundred milliseconds, as the
 * clickable buttons whose description is Maps' own label for Ask Maps (read from Maps' resources, so it matches in any
 * language). Each is made GONE together with the frames that wrap only it, so the other buttons of the bar close up,
 * and it stays GONE however often Maps shows it again. Runs while Hide Ask Maps (or Remove Gemini everywhere) is on.
 */
public final class AskMapsButtons {
    private static final String TAG = "GMapsAdblock";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final long SCAN_INTERVAL_MS = 300;
    /** Maps' strings for the label of an Ask Maps button. */
    private static final String[] LABELS = {"ASKMAPS_ENTRYPOINT_LABEL", "ASK_MAPS_LIST_ACTION_TEXT",
            "ASK_MAPS_MODE_ASSISTIVE_SHORTCUT"};

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener listener;
    private static final List<WeakReference<View>> hidden = new ArrayList<>();
    private static List<String> labels;
    private static long lastScan;

    private AskMapsButtons() {}

    /** Called by the module when Hide Ask Maps may apply. */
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
        Log.i(TAG, "Ask Maps buttons: listening");
    }

    private static void start(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
        stop(current);
        current = activity;
        lastScan = 0;
        labels = null;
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
            boolean on = MorpheSettings.hideAskMaps();
            // The buttons found before are kept hidden before every frame.
            for (Iterator<WeakReference<View>> it = hidden.iterator(); it.hasNext(); ) {
                View view = it.next().get();
                if (view == null || !view.isAttachedToWindow()) {
                    it.remove();
                    continue;
                }
                int wanted = on ? View.GONE : View.VISIBLE;
                if (view.getVisibility() != wanted) view.setVisibility(wanted);
                if (!on) it.remove();
            }
            if (!on) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastScan < SCAN_INTERVAL_MS) return;
            lastScan = now;
            if (labels == null) labels = labelsOf(activity);
            if (labels.isEmpty()) return;
            scan(activity.getWindow().getDecorView(), labels);
        } catch (Throwable t) {
            Log.e(TAG, "Ask Maps buttons: failed", t);
        }
    }

    private static List<String> labelsOf(Activity activity) {
        List<String> found = new ArrayList<>();
        Resources resources = activity.getResources();
        for (String name : LABELS) {
            int id = resources.getIdentifier(name, "string", activity.getPackageName());
            if (id == 0) continue;
            String label = activity.getString(id);
            if (!label.isEmpty() && !found.contains(label)) found.add(label);
        }
        return found;
    }

    private static void scan(View view, List<String> labels) {
        if (view.getVisibility() == View.GONE) return;
        if (view instanceof Button && view.isClickable() && matches(view, labels)) {
            hide(view);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) scan(group.getChildAt(i), labels);
        }
    }

    private static boolean matches(View view, List<String> labels) {
        CharSequence description = view.getContentDescription();
        if (description == null) return false;
        for (String label : labels) if (label.contentEquals(description)) return true;
        return false;
    }

    private static void hide(View button) {
        // Maps wraps the button in frames of its own, each holding only the next one: the outermost is hidden, so the
        // buttons beside it take its room.
        View target = button;
        while (target.getParent() instanceof FrameLayout && ((FrameLayout) target.getParent()).getChildCount() == 1
                && ((FrameLayout) target.getParent()).getId() == View.NO_ID
                && ((FrameLayout) target.getParent()).getParent() instanceof ViewGroup
                && !(((FrameLayout) target.getParent()).getParent() instanceof android.widget.ScrollView)
                && !(((FrameLayout) target.getParent()).getParent() instanceof android.widget.HorizontalScrollView)) {
            target = (View) target.getParent();
        }
        target.setVisibility(View.GONE);
        hidden.add(new WeakReference<>(target));
        Log.i(TAG, "Ask Maps buttons: hidden " + target.getClass().getName() + " " + target.getWidth() + "x"
                + target.getHeight());
    }
}
