package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.TextView;

/**
 * Opens Maps' power saving navigation screen when the screen turns off during navigation.
 * <p>
 * On Pixels the system opens this screen. Other phones don't, so Maps opens it itself.
 */
@SuppressWarnings("unused")
public final class PowerSavingMode {
    private static final String TAG = "MapsMorphe";
    private static final String NAVIGATION_SERVICE = "com.google.android.libraries.geo.navcore.service.base.NavigationService";
    private static final String MIN_MODE_ACTIVITY = "com.google.android.apps.gmm.features.minmode.MinModeActivity";

    private static boolean registered;

    /**
     * Injection point: called at the start of Application.onCreate().
     */
    public static synchronized void register(Context appContext) {
        if (registered || appContext == null) return;
        try {
            Context context = appContext.getApplicationContext() != null ? appContext.getApplicationContext() : appContext;
            MorpheSettings.setContext(context);

            // Maps runs several processes. Only the main one listens.
            if (!context.getPackageName().equals(Application.getProcessName())) return;

            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) onScreenOff(c);
                }
            };
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            // The screen off broadcast comes after Maps' screens are hidden, too late for Android to let Maps
            // open a screen. Maps' screen is paused first, while it still counts as visible.
            if (context instanceof Application) {
                ((Application) context).registerActivityLifecycleCallbacks(new ActivityListener());
            }
            registered = true;
            Log.d(TAG, "Power saving mode: listening for the screen turning off");
        } catch (Throwable t) {
            Log.e(TAG, "Power saving mode: could not listen for the screen turning off", t);
        }
    }

    private static void onScreenOff(Context context) {
        open(context, "screen off");
    }

    private static void open(Context context, String reason) {
        try {
            boolean enabled = MorpheSettings.powerSavingMode();
            boolean navigating = enabled && isNavigating(context);
            Log.d(TAG, "Power saving mode: " + reason + ", enabled=" + enabled + ", navigating=" + navigating);
            if (navigating) openScreen(context);
        } catch (Throwable t) {
            Log.e(TAG, "Power saving mode: could not open the power saving screen", t);
        }
    }

    /**
     * Opens the power saving screen.
     */
    static void openScreen(Context context) {
        Intent intent = new Intent()
                .setComponent(new ComponentName(context.getPackageName(), MIN_MODE_ACTIVITY))
                // Not a user action: otherwise Maps thinks the user is leaving and shrinks navigation into a
                // picture-in-picture window over the power saving screen.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        context.startActivity(intent);
    }

    static boolean isMinMode(Activity activity) {
        return MIN_MODE_ACTIVITY.equals(activity.getClass().getName());
    }

    /** Marks the power saving screen as watched, and the panels hidden here. */
    private static final int TAG_WATCHED = 0x4d4d0021;
    private static final int TAG_HIDDEN = 0x4d4d0022;

    /**
     * The power saving screen has a card for the next turn at the top and the arrival time at the bottom. Driving mode
     * has no route, so the card keeps a loading spinner that never ends and the bottom stays an empty black strip
     * over the map. Both are left out while the screen has nothing to say.
     */
    private static void hideEmptyPanels(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (decor.getTag(TAG_WATCHED) != null) return;
        decor.setTag(TAG_WATCHED, Boolean.TRUE);
        decor.getViewTreeObserver().addOnPreDrawListener(() -> {
            try {
                // Again before a frame, as Maps or a new window focus can bring the bars back.
                hideBars(activity);
                updatePanels(activity);
            } catch (Throwable t) {
                Log.e(TAG, "Power saving mode: could not hide the empty panels", t);
            }
            return true;
        });
    }

    /** Immersive mode: no status or navigation bar. A swipe from an edge shows them for a moment. */
    private static void hideBars(Activity activity) {
        if (!MorpheSettings.powerSavingImmersive()) return;
        View decor = activity.getWindow().getDecorView();
        WindowInsets insets = decor.getRootWindowInsets();
        WindowInsetsController controller = decor.getWindowInsetsController();
        // Bars shown by a swipe don't count as visible here, so they are left to go away by themselves.
        if (insets == null || controller == null || !(insets.isVisible(WindowInsets.Type.statusBars())
                || insets.isVisible(WindowInsets.Type.navigationBars()))) return;
        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsets.Type.systemBars());
    }

    private static void updatePanels(Activity activity) {
        View screen = find(activity, "min_mode_guided_nav_view");
        // In order: the turn card, the room between, and the arrival time.
        if (!(screen instanceof ViewGroup) || ((ViewGroup) screen).getChildCount() < 3) return;
        ViewGroup panels = (ViewGroup) screen;
        // The card's other face, a status with a spinner, shows with a text while a route starts or changes. Without
        // one it is waiting for a route that is not coming.
        View status = find(activity, "status_container");
        View text = find(activity, "status_text");
        boolean empty = status != null && status.getVisibility() == View.VISIBLE && text instanceof TextView
                && ((TextView) text).getText().toString().trim().isEmpty();
        for (View panel : new View[]{panels.getChildAt(0), panels.getChildAt(panels.getChildCount() - 1)}) {
            if (empty && panel.getVisibility() == View.VISIBLE) {
                panel.setTag(TAG_HIDDEN, Boolean.TRUE);
                // Invisible, not gone: the layout stays as it is.
                panel.setVisibility(View.INVISIBLE);
            } else if (!empty && panel.getTag(TAG_HIDDEN) != null) {
                panel.setTag(TAG_HIDDEN, null);
                panel.setVisibility(View.VISIBLE);
            }
        }
    }

    /** Resource ids by name: this runs before every frame of the power saving screen, so the lookup is made once. */
    private static final java.util.Map<String, Integer> IDS = new java.util.HashMap<>();

    private static View find(Activity activity, String name) {
        Integer cached = IDS.get(name);
        if (cached == null) {
            cached = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
            IDS.put(name, cached);
        }
        return cached == 0 ? null : activity.findViewById(cached);
    }

    private static final class ActivityListener implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityPaused(Activity activity) {
            PowerSavingOptions.paused(activity);
            NavigationButtons.stop(activity);
            NavigationSpeed.hide(activity);
            if (MIN_MODE_ACTIVITY.equals(activity.getClass().getName())) return;
            PowerManager power = activity.getSystemService(PowerManager.class);
            // Paused because the screen is turning off, not because another screen opened.
            if (power == null || power.isInteractive()) return;
            open(activity, "paused by screen off");
        }

        @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
        @Override public void onActivityStarted(Activity activity) { }
        @Override
        public void onActivityResumed(Activity activity) {
            PowerSavingOptions.resumed(activity);
            NavigationButtons.start(activity);
            if (MIN_MODE_ACTIVITY.equals(activity.getClass().getName())) {
                NavigationSpeed.show(activity);
                hideEmptyPanels(activity);
            }
        }

        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    /**
     * Navigation is running while Maps' navigation service runs in the foreground. This works even when Maps
     * may not post notifications, unlike checking for the navigation notification.
     */
    @SuppressWarnings("deprecation")
    static boolean isNavigating(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return false;
        // Apps can always see their own services.
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (service.foreground && NAVIGATION_SERVICE.equals(service.service.getClassName())) return true;
        }
        return false;
    }
}
