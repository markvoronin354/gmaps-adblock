package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewTreeObserver;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Notices the windows Maps opens besides its main one (dialogs, bottom sheets and menus), which are not part of the
 * activity's views, and lets the restyle look at each one every time it is laid out.
 * <p>
 * While Maps is in front, every frame asks Android's window manager for its windows. A window that was not seen
 * before gets a layout listener, and is handed to {@link LayersMenu} once right away, before its first frame is drawn.
 * Only the Expressive theme's Layers menu, the Floating theme's Layers menu, the OLED map and the Flock and Labels
 * tiles of Map details make this do anything.
 */
public final class WindowWatcher {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    private WindowWatcher() {}

    private static boolean registered;
    private static boolean failed;
    private static boolean ticking;
    private static int resumed;
    private static Activity current;

    private static Object instance;
    private static Method names;
    private static Method rootView;

    /** Windows already being watched (weakly). */
    private static final Map<View, ViewTreeObserver.OnGlobalLayoutListener> watched = new WeakHashMap<>();

    private static final Choreographer.FrameCallback FRAME = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            ticking = false;
            if (resumed <= 0) return;
            scan();
            schedule();
        }
    };

    public static synchronized void register(Context context) {
        if (registered || !(context instanceof Application)) return;
        registered = true;
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
                current = activity;
                resumed++;
                schedule();
            }

            @Override
            public void onActivityPaused(Activity activity) {
                if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
                if (current == activity) current = null;
                resumed = Math.max(0, resumed - 1);
            }

            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    private static void schedule() {
        if (ticking || failed) return;
        ticking = true;
        Choreographer.getInstance().postFrameCallback(FRAME);
    }

    private static void scan() {
        LayersMenu.updateNavStrip(current);
        // Turned off: what was changed is given back. The windows are still watched for the OLED tile, the Flock and
        // Labels tiles of Map details and for the Floating theme's Layers menu.
        if (!MorpheSettings.expressiveLayersMenu()) {
            if (LayersMenu.styled()) LayersMenu.restoreAll();
            if (!OledMap.patched() && MapPins.impl == null && !MorpheSettings.floatingLayersMenu()) return;
        }
        try {
            if (instance == null) {
                Class<?> global = Class.forName("android.view.WindowManagerGlobal");
                instance = global.getMethod("getInstance").invoke(null);
                names = global.getMethod("getViewRootNames");
                rootView = global.getMethod("getRootView", String.class);
            }
            Activity activity = current;
            View decor = activity == null ? null : activity.getWindow().getDecorView();
            String[] all = (String[]) names.invoke(instance);
            if (all == null) return;
            for (String name : all) {
                Object found = rootView.invoke(instance, name);
                if (!(found instanceof View) || found == decor) continue;
                View root = (View) found;
                if (watched.containsKey(root) || !root.isAttachedToWindow()) continue;
                if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "window watcher: new window " + name + " " + root.getClass().getName());
                watch(root);
            }
        } catch (Throwable t) {
            failed = true;
            Log.w(TAG, "Window watcher: could not list the windows", t);
        }
    }

    /** Logs a window's views (class, id, place on the screen, padding), for finding Maps' views while developing. */
    private static void dump(View view, int depth) {
        if (depth > 40) return;
        String name = "";
        try {
            if (view.getId() != View.NO_ID) name = view.getResources().getResourceEntryName(view.getId());
        } catch (Throwable ignored) {
        }
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        StringBuilder indent = new StringBuilder();
        for (int i = 0; i < depth; i++) indent.append("  ");
        Log.v(TAG, "window dump: " + indent + view.getClass().getName() + " #" + name + " "
                + at[0] + "," + at[1] + " " + view.getWidth() + "x" + view.getHeight()
                + " pad=" + view.getPaddingLeft() + "," + view.getPaddingTop() + "," + view.getPaddingRight() + "," + view.getPaddingBottom()
                + (view.getVisibility() != View.VISIBLE ? " vis=" + view.getVisibility() : "")
                + (view.getBackground() != null ? " bg=" + view.getBackground().getClass().getSimpleName() : ""));
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) dump(group.getChildAt(i), depth + 1);
        }
    }

    private static void watch(View root) {
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
            try {
                LayersMenu.apply(root);
            } catch (Throwable t) {
                Log.w(TAG, "Layers menu", t);
            }
        };
        watched.put(root, listener);
        root.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        // With `adb shell setprop log.tag.MapsMorphe VERBOSE`, a new window's views are logged once it is laid out.
        if (Log.isLoggable(TAG, Log.VERBOSE)) root.postDelayed(() -> dump(root, 0), 1500);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }

            @Override
            public void onViewDetachedFromWindow(View v) {
                watched.remove(v);
                if (v.getViewTreeObserver().isAlive()) v.getViewTreeObserver().removeOnGlobalLayoutListener(listener);
            }
        });
        listener.onGlobalLayout();
    }
}
