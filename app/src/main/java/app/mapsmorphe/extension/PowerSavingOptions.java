package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

/**
 * The options of the power saving screen, besides the screen itself ({@link PowerSavingMode}): switching to it by
 * itself when idle, coming back to the normal screen near turns, and a lower frame rate.
 * <p>
 * The approach follows the Power Saving Options of bearinmindcat's morphe-patches
 * (https://github.com/bearinmindcat/morphe-patches), which is also GPLv3.
 * <p>
 * <b>Auto-switch when idle.</b> While navigating, a view on top of Maps' screen sees every finger that goes down.
 * Once the chosen time passes without one, the power saving screen opens, with the phone left unlocked.
 * <p>
 * <b>Normal screen near turns.</b> Maps' navigation state hands the distance to the next turn to
 * {@link #toNextStep}. When a turn is within {@link #WAKE_METERS} while the power saving screen shows on an unlocked
 * phone, it goes back to navigation the way a tap does. Once the chosen time has passed without a touch and no turn
 * is close, the power saving screen comes back.
 * <p>
 * <b>Lower frame rate.</b> The map draws no faster than the power saving screen does (15 fps) and Maps' window asks
 * for 30 Hz, while navigating or everywhere. The patch routes the map's target rate through {@link #map}.
 */
@SuppressWarnings("unused")
public final class PowerSavingOptions {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    static final int FRAME_RATE_OFF = 0;
    static final int FRAME_RATE_NAVIGATING = 1;
    static final int FRAME_RATE_EVERYWHERE = 2;
    /** The power saving screen's own rates: 15 fps drawn, on a 30 Hz window. */
    private static final int SAVER_FPS = 15;
    private static final float SAVER_HZ = 30f;
    /** The choices for auto-switch when idle, in seconds; 0 is off. */
    static final int[] IDLE_CHOICES = {0, 15, 30, 60, 120};
    /** The choices for how long the normal screen stays near a turn, in seconds; 0 is off. */
    static final int[] WAKE_CHOICES = {0, 30, 60, 120, 300};
    /** How close a turn is when the normal screen comes back for it. */
    static final int WAKE_METERS = 500;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The Maps screen showing now. */
    private static WeakReference<Activity> current = new WeakReference<>(null);
    private static boolean ticking;
    private static volatile boolean navigating;
    /** The last time a finger went down on the navigation screen, or it came back to the front. */
    private static volatile long lastTouch = SystemClock.uptimeMillis();
    private static boolean minModeLast;

    private PowerSavingOptions() { }

    // region Screens coming and going

    /** From the lifecycle: a Maps screen came to the front. */
    static void resumed(Activity activity) {
        boolean minMode = PowerSavingMode.isMinMode(activity);
        minModeLast = minMode;
        current = new WeakReference<>(activity);
        lastTouch = SystemClock.uptimeMillis();
        if (minMode) {
            minModeShown = new WeakReference<>(activity);
            minModeResumed = true;
            wokeAt = 0;
            // Opened with a turn already close: that turn is not a reason to leave again.
            if (nearTurn()) wokeFor = stepId;
        }
        if (!ticking) {
            ticking = true;
            MAIN.postDelayed(TICK, 1000);
        }
    }

    /** From the lifecycle: a Maps screen left the front. */
    static void paused(Activity activity) {
        if (PowerSavingMode.isMinMode(activity)) minModeResumed = false;
        if (current.get() == activity) current = new WeakReference<>(null);
        TouchSpy.remove(activity);
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            Activity activity = current.get();
            if (activity == null) {
                ticking = false;
                return;
            }
            try {
                tick(activity);
            } catch (Throwable t) {
                Log.e(TAG, "Power saving options: tick failed", t);
            }
            MAIN.postDelayed(this, 1000);
        }
    };

    // endregion

    // region The tick: idle, coming back for a turn, the window's frame rate

    private static void tick(Activity activity) {
        Context app = activity.getApplicationContext();
        int idle = MorpheSettings.getInt(MorpheSettings.POWER_SAVING_IDLE_SECONDS);
        int wake = MorpheSettings.getInt(MorpheSettings.POWER_SAVING_WAKE_SECONDS);
        int frameRate = frameRate();
        boolean needsNavigation = (idle > 0 || wake > 0) && MorpheSettings.powerSavingMode()
                || frameRate == FRAME_RATE_NAVIGATING;
        boolean now = needsNavigation && PowerSavingMode.isNavigating(app);
        if (now != navigating) {
            navigating = now;
            lastTouch = SystemClock.uptimeMillis();
        }
        applyFrameRate(activity);

        boolean minMode = PowerSavingMode.isMinMode(activity);
        if (minMode || !MAPS_ACTIVITY.equals(activity.getClass().getName())) {
            TouchSpy.remove(activity);
            return;
        }
        boolean enabled = MorpheSettings.powerSavingMode();
        long time = SystemClock.uptimeMillis();
        // Navigation came back for a turn: once the screen has been back a while and navigation has stopped,
        // or the option is off, there is nothing to switch back from.
        if (wokeAt != 0 && (wake <= 0 || !enabled || (!navigating && time - wokeAt > 10_000))) wokeAt = 0;
        boolean back = wokeAt != 0;
        if (!enabled || !navigating || (idle <= 0 && !back)) {
            TouchSpy.remove(activity);
            return;
        }
        TouchSpy.attach(activity);
        if (back) {
            if (time - Math.max(wokeAt, lastTouch) < wake * 1000L || nearTurn()) return;
        } else {
            if (time - lastTouch < idle * 1000L) return;
            // A turn is coming up and the normal screen is wanted for it: not now.
            if (wake > 0 && nearTurn()) return;
        }
        if (!free(activity)) return;
        wokeAt = 0;
        lastTouch = time;
        Log.d(TAG, "Power saving options: back to the power saving screen");
        PowerSavingMode.openScreen(activity);
    }

    /** Nothing else has the screen: no dialog or menu has the focus, no keyboard, Maps not sharing the screen. */
    private static boolean free(Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            if (!decor.hasWindowFocus() || activity.isInMultiWindowMode()) return false;
            WindowInsets insets = decor.getRootWindowInsets();
            if (insets != null && insets.isVisible(WindowInsets.Type.ime())) return false;
            PowerManager power = activity.getSystemService(PowerManager.class);
            return power != null && power.isInteractive();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Sees each finger that goes down anywhere on the navigation screen, and lets it through. It sits on top of the
     * window and answers "not mine" to the first touch, so Android offers that touch to the views underneath as
     * usual and the rest of the gesture never comes here.
     */
    private static final class TouchSpy extends View {
        private static WeakReference<TouchSpy> spy = new WeakReference<>(null);

        TouchSpy(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setFocusable(false);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            lastTouch = SystemClock.uptimeMillis();
            return false;
        }

        static void attach(Activity activity) {
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            TouchSpy existing = spy.get();
            if (existing != null && existing.getParent() == decor) {
                if (decor.getChildAt(decor.getChildCount() - 1) != existing) existing.bringToFront();
                return;
            }
            remove(null);
            TouchSpy created = new TouchSpy(activity);
            decor.addView(created, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            spy = new WeakReference<>(created);
        }

        /** Takes the view off its window, if it is on this activity's window (or on any, for null). */
        static void remove(Activity activity) {
            TouchSpy existing = spy.get();
            if (existing == null) return;
            ViewParent parent = existing.getParent();
            if (activity != null && parent != activity.getWindow().getDecorView()) return;
            spy = new WeakReference<>(null);
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(existing);
        }
    }

    // endregion

    // region Normal screen near turns

    /** The guided route's distance to its next turn (-1: not known, or off the route), the step, and when. */
    private static volatile int toTurn = -1;
    private static volatile int stepId;
    private static volatile long toTurnAt = -100_000;
    /** The step the normal screen already came back for, or that was close when the power saving screen opened. */
    private static volatile int wokeFor;
    /** When navigation came back for a turn; 0 when it did not, or power saving is back. */
    private static volatile long wokeAt;
    private static volatile boolean minModeResumed;
    private static WeakReference<Activity> minModeShown = new WeakReference<>(null);

    /**
     * Injection point: every navigation state Maps makes while guiding (a location update), from any thread.
     *
     * @param meters  The distance to the next turn.
     * @param step    The step being driven, or null while navigation starts or the route changes.
     * @param onRoute Whether the car is on the route.
     */
    public static void toNextStep(int meters, Object step, boolean onRoute) {
        // No step yet, or the car has not started: the distance reads 0 and means nothing.
        toTurn = onRoute && step != null && meters > 0 ? meters : -1;
        stepId = step == null ? 0 : System.identityHashCode(step);
        toTurnAt = SystemClock.uptimeMillis();
        if (minModeResumed && nearTurn() && stepId != wokeFor
                && MorpheSettings.getInt(MorpheSettings.POWER_SAVING_WAKE_SECONDS) > 0) {
            MAIN.post(PowerSavingOptions::wakeForTurn);
        }
    }

    /** A turn within {@link #WAKE_METERS}, as of a navigation state from the last few seconds. */
    private static boolean nearTurn() {
        int meters = toTurn;
        return meters >= 0 && meters <= WAKE_METERS && SystemClock.uptimeMillis() - toTurnAt < 5000;
    }

    /**
     * A turn is close while the power saving screen shows: back to navigation the way a tap on it goes. Only while
     * the phone is awake and unlocked: over the lock screen navigation would be behind it.
     */
    private static void wakeForTurn() {
        Activity activity = minModeShown.get();
        int step = stepId;
        int wake = MorpheSettings.getInt(MorpheSettings.POWER_SAVING_WAKE_SECONDS);
        if (activity == null || !minModeResumed || !nearTurn() || step == wokeFor || wake <= 0
                || !MorpheSettings.powerSavingMode()) {
            return;
        }
        try {
            PowerManager power = activity.getSystemService(PowerManager.class);
            KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
            if (power == null || !power.isInteractive() || (keyguard != null && keyguard.isKeyguardLocked())) return;
            wokeFor = step;
            wokeAt = SystemClock.uptimeMillis();
            Log.d(TAG, "Power saving options: turn in " + toTurn + " m, back to navigation");
            // Maps' own handler for a tap on the power saving screen.
            int id = activity.getResources().getIdentifier("gesture_detector_view", "id", activity.getPackageName());
            View tap = id == 0 ? null : activity.findViewById(id);
            if (tap != null && tap.performClick()) return;
            activity.startActivity(new Intent().setClassName(activity.getPackageName(), MAPS_ACTIVITY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (Throwable t) {
            Log.e(TAG, "Power saving options: could not go back to navigation", t);
        }
    }

    // endregion

    // region Lower frame rate

    static int frameRate() {
        return MorpheSettings.getInt(MorpheSettings.POWER_SAVING_FRAME_RATE);
    }

    /** The map's frame rate ceiling now, 0 for none. */
    private static int fpsCap() {
        int mode = frameRate();
        return mode == FRAME_RATE_EVERYWHERE || (mode == FRAME_RATE_NAVIGATING && navigating) ? SAVER_FPS : 0;
    }

    /** The map's frame rate controller and the last target Maps gave it, to apply it again with a new ceiling. */
    private static volatile WeakReference<Object> controller = new WeakReference<>(null);
    private static volatile int asked;
    private static int appliedCap;

    /** Whether the lower frame rate option holds the map down now. */
    static boolean capped() {
        return fpsCap() > 0;
    }

    private static long cap(long fps) {
        int cap = fpsCap();
        if (cap > 0) return fps == 0 || fps > cap ? cap : fps;
        // The 120 Hz switch: the map draws as fast as the screen goes.
        int boost = HighRefreshRate.mapFps();
        return boost > 0 && fps < boost ? boost : fps;
    }

    /**
     * Injection point: the map renderer's frame limiter gets its target rate, 0 meaning Maps' default of 30.
     */
    /** Set by the Xposed module: the controller's target setter, which stands in for morpheTarget(). */
    public static volatile java.lang.reflect.Method targetMethod;

    public static long map(long fps) {
        return cap(fps);
    }

    /**
     * Injection point: the frame rate controller gets a target for either map renderer, 0 meaning the renderer's
     * default.
     */
    public static int map(Object controller, int fps) {
        if (controller != null) {
            if (PowerSavingOptions.controller.get() != controller) {
                PowerSavingOptions.controller = new WeakReference<>(controller);
            }
            asked = fps;
        }
        return (int) cap(fps);
    }

    /** The window's own rate, put back on that same window when the ceiling goes. */
    private static float windowWas = -1f;
    private static WeakReference<Activity> windowOf = new WeakReference<>(null);

    private static void applyFrameRate(Activity activity) {
        // The map: give the controller its last target again when the ceiling changes.
        int cap = fpsCap();
        if (cap != appliedCap) {
            appliedCap = cap;
            Object target = controller.get();
            if (target != null) {
                try {
                    (targetMethod != null ? targetMethod : target.getClass().getMethod("morpheTarget", int.class)).invoke(target, asked);
                } catch (Throwable t) {
                    Log.e(TAG, "Power saving options: could not apply the frame rate again", t);
                }
            }
        }

        // The window: Maps asks for 60 Hz when it starts. The power saving screen sets 30 Hz itself.
        try {
            boolean lower = cap > 0 && !PowerSavingMode.isMinMode(activity);
            if (!lower || windowOf.get() != activity) restoreWindow();
            if (!lower) return;
            Window window = activity.getWindow();
            WindowManager.LayoutParams attributes = window.getAttributes();
            if (attributes.preferredRefreshRate == SAVER_HZ) return;
            if (windowWas < 0) {
                windowWas = attributes.preferredRefreshRate;
                windowOf = new WeakReference<>(activity);
            }
            attributes.preferredRefreshRate = SAVER_HZ;
            window.setAttributes(attributes);
        } catch (Throwable t) {
            Log.e(TAG, "Power saving options: could not set the window's frame rate", t);
        }
    }

    private static void restoreWindow() {
        Activity was = windowOf.get();
        float rate = windowWas;
        windowWas = -1f;
        windowOf = new WeakReference<>(null);
        if (rate < 0 || was == null) return;
        Window window = was.getWindow();
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.preferredRefreshRate = rate;
        window.setAttributes(attributes);
    }

    // endregion
}
