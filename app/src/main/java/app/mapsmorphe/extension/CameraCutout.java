package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

/**
 * When the front camera is at a side of the screen (a phone in landscape, or a tablet such as the Galaxy Tab S9
 * Ultra in portrait, whose camera is on its long edge), Maps keeps its whole screen clear of it, which leaves an
 * empty strip beside the map. Maps is told there is nothing at the sides instead, so it fills the screen.
 * <p>
 * Only the sides of the camera cutout are left out: the top and bottom, and the system's bars, stay as they are.
 */
@SuppressWarnings("unused")
public final class CameraCutout {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    /** Tag on the content view: the left and right padding this class added for the navigation bar. */
    private static final int TAG_PADDING_APPLIED = 0x4d4f0001;

    private static boolean registered;
    /** The cutout mode Maps had asked for, for activities whose camera is at a side now. */
    private static final java.util.Map<Activity, Integer> originalModes = new java.util.WeakHashMap<>();
    /** Activities that have the insets listener. It stays, and does nothing, once the camera is no longer at a side. */
    private static final java.util.Set<Activity> listening =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * The patch replaces this method to answer yes.
     */
    public static boolean patched() { return MorpheSettings.patched("CameraCutout"); }

    public static synchronized void register(Context context) {
        // Insets can't be rewritten before Android 11.
        if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !(context instanceof Application)
                || !patched()) return;
        registered = true;
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStarted(Activity activity) {
                fill(activity);
            }

            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
            @Override public void onActivityResumed(Activity activity) { }
            @Override public void onActivityPaused(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    private static void fill(Activity activity) {
        try {
            if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || !MorpheSettings.fillCameraCutout()) return;
            View content = activity.findViewById(android.R.id.content);
            if (content == null) return;

            // Only a camera at a side is touched. With it at the top (a phone in portrait) the window is left
            // exactly as Maps made it: with the cutout mode forced there, Android sized the window differently and
            // Maps lost the space for the navigation bar (the bottom of the navigation footer sat under it).
            update(activity, content, false);
            content.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                    update(activity, content, true));
        } catch (Throwable t) {
            Log.e(TAG, "Camera cutout: could not fill it", t);
        }
    }

    /** Fills the camera area while the camera is at a side, and puts everything back as Maps had it otherwise. */
    private static void update(Activity activity, View content, boolean afterStart) {
        try {
            boolean atSide = cameraAtSide(activity);
            Window window = activity.getWindow();
            WindowManager.LayoutParams attributes = window.getAttributes();
            boolean changed = false;
            if (atSide) {
                // Newer Android already lets Maps draw beside the camera; older versions need to be asked.
                if (attributes.layoutInDisplayCutoutMode
                        != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS) {
                    originalModes.put(activity, attributes.layoutInDisplayCutoutMode);
                    attributes.layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                    window.setAttributes(attributes);
                    changed = true;
                }
                if (!listening.contains(activity)) {
                    listening.add(activity);
                    // The views inside are given what this returns.
                    content.setOnApplyWindowInsetsListener((view, insets) -> view.onApplyWindowInsets(
                            keepClearOfNavigationBar(view, withoutSides(insets))));
                    content.requestApplyInsets();
                }
            } else {
                Integer original = originalModes.remove(activity);
                if (original != null && attributes.layoutInDisplayCutoutMode != original) {
                    attributes.layoutInDisplayCutoutMode = original;
                    window.setAttributes(attributes);
                    changed = true;
                }
            }
            // Maps sizes itself from the configuration Android worked out when the screen turned, which used the
            // old mode. Changing the mode after the screen has turned only counts once the screen is made again.
            if (changed && afterStart) activity.recreate();
        } catch (Throwable t) {
            Log.e(TAG, "Camera cutout: could not update it", t);
        }
    }

    /**
     * With the window filling the whole screen, the system's button bar (which sits beside the screen in landscape)
     * is drawn over the map and its controls. Stock Maps stops its window at that bar; here the content is padded by
     * the bar's width instead, and the views inside are told the bar takes no room at the sides so nothing is padded
     * twice. A bar at the bottom (gesture or buttons in portrait) is left as it was.
     */
    private static WindowInsets keepClearOfNavigationBar(View content, WindowInsets insets) {
        Insets bar = insets.getInsets(WindowInsets.Type.navigationBars());
        boolean landscape = content.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        int left = landscape ? bar.left : 0;
        int right = landscape ? bar.right : 0;
        Object appliedTag = content.getTag(TAG_PADDING_APPLIED);
        int[] applied = appliedTag instanceof int[] ? (int[]) appliedTag : new int[] {0, 0};
        if (applied[0] != left || applied[1] != right) {
            // Whatever padding Maps had set itself stays; only this class's share of it changes.
            content.setPadding(content.getPaddingLeft() - applied[0] + left, content.getPaddingTop(),
                    content.getPaddingRight() - applied[1] + right, content.getPaddingBottom());
            content.setTag(TAG_PADDING_APPLIED, new int[] {left, right});
        }
        if (left == 0 && right == 0) return insets;
        Insets rest = Insets.of(bar.left - left, bar.top, bar.right - right, bar.bottom);
        return new WindowInsets.Builder(insets)
                .setInsets(WindowInsets.Type.navigationBars(), rest)
                .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), rest)
                .build();
    }

    /** Whether the screen's cutout is at its left or right edge as the screen is turned now. */
    private static boolean cameraAtSide(Activity activity) {
        android.view.Display display = activity.getDisplay();
        android.view.DisplayCutout cutout = display == null ? null : display.getCutout();
        return cutout != null && (cutout.getSafeInsetLeft() > 0 || cutout.getSafeInsetRight() > 0);
    }

    private static WindowInsets withoutSides(WindowInsets insets) {
        Insets cutout = insets.getInsets(WindowInsets.Type.displayCutout());
        if (cutout.left == 0 && cutout.right == 0) return insets;
        Insets ends = Insets.of(0, cutout.top, 0, cutout.bottom);
        return new WindowInsets.Builder(insets)
                .setDisplayCutout(null)
                .setInsets(WindowInsets.Type.displayCutout(), ends)
                .setInsetsIgnoringVisibility(WindowInsets.Type.displayCutout(), ends)
                .build();
    }
}
