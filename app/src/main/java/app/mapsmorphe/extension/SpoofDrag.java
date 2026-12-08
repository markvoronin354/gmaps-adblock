package app.mapsmorphe.extension;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.ActionMode;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.PathInterpolator;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Moving the spoofed location by hand: hold the locate button until the phone vibrates, and the blue dot lifts off
 * the map and glides to just above your finger. It follows the finger, and where you let go it settles back onto the
 * map, and the spoofed location moves there.
 * <p>
 * The dot is Maps' own: each frame Maps copies its location marker's state (where the dot is, its accuracy circle,
 * its size) before drawing it, and the patch hands that copy to {@link #onMarker} first. While the dot is held, this
 * class puts the copy where the finger is, with the accuracy circle shrunk away and the dot a little larger, and keeps
 * Maps drawing every frame. Maps' own location state is not touched. After the drop, the dot is held at the drop point
 * until Maps' own marker, fed by the spoofed location, has arrived there, so the hand-over shows no jump.
 * <p>
 * The patch tells this class where the locate button is (Compose's onGloballyPositioned on the button), and the touch
 * goes through the map screen's window: a hold on the button that does not move becomes the drag, and the button is
 * sent a cancel, so it neither stays pressed nor re-centers the map.
 */
@SuppressWarnings("unused")
public final class SpoofDrag {
    private SpoofDrag() {}

    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    /** How long the dot takes to glide from where it was to the finger, and to settle after the drop. */
    private static final long LIFT_MS = 450, DROP_MS = 260, RETURN_MS = 400, HANDOVER_MS = 220;
    /** How much larger the dot is while held. */
    private static final float LIFTED_SCALE = 1.35f;
    /** Where the held dot sits from the fingertip, in dp: up, and a little to the left, so the finger and the
     *  buttons above the locate button do not cover it. */
    private static final float HOLD_DX_DP = -30, HOLD_DY_DP = -42;
    /** The longest the dot is held at the drop point waiting for Maps' own marker to get there. */
    private static final long HOLD_TIMEOUT_MS = 8000;

    /** Moving across the screen: Material's standard easing, which speeds up and slows down gently. */
    private static final PathInterpolator STANDARD = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    /** Settling in place: decelerating. */
    private static final PathInterpolator DECELERATE = new PathInterpolator(0f, 0f, 0.2f, 1f);

    private enum Phase { IDLE, LIFTED, DROPPING, HOLDING, HANDOVER, RETURNING }

    // Written on the main thread (the touch), read on Maps' render thread (the marker), and the other way round.
    private static volatile Phase phase = Phase.IDLE;
    private static volatile long phaseStart;
    private static volatile float fingerX, fingerY;
    private static volatile float holdDx, holdDy;
    /** The window's size: a dot outside it at the pick-up grows under the finger instead of flying in. */
    private static volatile int windowWidth, windowHeight;

    // Only touched on the render thread.
    /** Where the glide starts on screen, or NaN when the dot was not on the screen (it then grows in place). */
    private static float startX = Float.NaN, startY = Float.NaN;
    private static boolean started;
    /** The last point the dot was drawn at, its place on screen, scale and accuracy, for what follows. */
    private static Object lastPoint;
    private static float lastX, lastY, lastScale = 1;
    private static int lastAccuracy;
    private static float fromScale;
    /** Maps' own scale for the dot when it was picked up, which the drop returns to. */
    private static float restScale = 1;
    /** Maps' own scale on the last frame, and for how many frames it has stayed the same. */
    private static float realScale;
    private static int steadyFrames;
    private static Object dropPoint;
    private static boolean dropSent;

    /** The latest marker update runnable, to ask Maps for a frame. */
    private static volatile Object markerRunnable;
    /** The locate button's layout coordinates, from its onGloballyPositioned. */
    private static volatile WeakReference<Object> locateCoordinates;

    // region Filled in by the patch

    /** Rewritten by the patch: the map's current projection, from its camera. */
    static Object projection(Object camera) { return null; }

    /** Rewritten by the patch: the map point under screen point (x, y), or null (the sky, when tilted). */
    static Object unproject(Object projection, float x, float y) { return null; }

    /** Rewritten by the patch: where a map point is on the screen, {x, y}, or null. */
    static float[] project(Object projection, Object point) { return null; }

    /** Rewritten by the patch: where the marker is drawn. */
    static Object markerPoint(Object marker) { return null; }

    /** Rewritten by the patch: the radius of the marker's accuracy circle, in meters. */
    static int markerAccuracy(Object marker) { return 0; }

    /** Rewritten by the patch: the marker's size, 1 at rest. */
    static float markerScale(Object marker) { return 1; }

    /** Rewritten by the patch: draws the marker at [point], fresh (not stale grey). */
    static void setMarker(Object marker, Object point, int accuracy, float scale) {}

    /** Rewritten by the patch: asks Maps to run the marker update again on its next frame. */
    static void requestFrame(Object runnable) {}

    /** Rewritten by the patch: modifier.onGloballyPositioned(callback). */
    static Object onPositioned(Object modifier, Object callback) { return modifier; }

    /** Rewritten by the patch: {position in window (Offset), size (IntSize)} of layout coordinates, or null. */
    static long[] windowBounds(Object coordinates) { return null; }

    /** Rewritten by the patch: a new Compose MutableState holding [value]. */
    static Object newState(Object value) { return null; }

    /** Rewritten by the patch: a MutableState's value; read while composing, a change composes the reader again. */
    static Object stateValue(Object state) { return null; }

    /** Rewritten by the patch: sets a MutableState's value. */
    static void setStateValue(Object state, Object value) {}

    // endregion

    // region The locate button's image

    /**
     * Whether the locate button shows the dot's empty place, a dashed ring, instead of its image: from the pick-up
     * until the dot is back on the map. A Compose state, created and read where the button's image is chosen, and
     * written on the main thread.
     */
    private static volatile Object emptyState;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static Object emptyState() {
        Object state = emptyState;
        if (state == null) {
            synchronized (SpoofDrag.class) {
                state = emptyState;
                if (state == null) emptyState = state = newState(Boolean.FALSE);
            }
        }
        return state;
    }

    /** Shows the ring in the locate button, or its own image again. */
    private static void showEmpty(boolean empty) {
        Runnable set = () -> {
            try {
                Object state = emptyState;
                if (state == null) return; // the button has not been drawn yet
                if (Boolean.valueOf(empty).equals(stateValue(state))) return;
                setStateValue(state, empty);
            } catch (Throwable t) {
                Log.w(TAG, "spoof drag: button image", t);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) set.run();
        else main.post(set);
    }

    /**
     * The image the button shows in place of the compass for the spoof: the house, a frame of its turning ring, or ""
     * for Maps' own. A Compose state read where the button's image is chosen, so it changes as the spoof does.
     */
    private static volatile Object homeState;

    private static Object homeState() {
        Object state = homeState;
        if (state == null) {
            synchronized (SpoofDrag.class) {
                state = homeState;
                if (state == null) homeState = state = newState(homeImage());
            }
        }
        return state;
    }

    private static final int SPIN_FRAMES = 9;
    private static final long SPIN_FRAME_MS = 33;
    private static int spinFrame;

    /** The image for the spoof as it is now. */
    private static String homeImage() {
        // First: the spoof's providers are away while the real location is fetched.
        if (LocationSpoof.isHoming()) return "morphe_ic_location_spoof_home_" + spinFrame;
        if (!LocationSpoof.isSpoofing()) return "";
        if (LocationSpoof.atHome()) return "";
        return "morphe_ic_location_spoof_home";
    }

    /** Turns the ring while the real location is fetched. */
    private static final Runnable spin = new Runnable() {
        @Override
        public void run() {
            main.removeCallbacks(this);
            if (!LocationSpoof.isHoming()) return;
            spinFrame = (spinFrame + 1) % SPIN_FRAMES;
            setHomeImage();
            main.postDelayed(this, SPIN_FRAME_MS);
        }
    };

    /** Whether the button shows the house or its spinner now, so a tap on it is the spoof's. Main thread. */
    private static boolean homeShown;

    private static void setHomeImage() {
        try {
            Object state = homeState;
            if (state == null) return; // the button has not been drawn yet; it reads the spoof when it is
            String image = homeImage();
            if (!image.equals(stateValue(state))) setStateValue(state, image);
        } catch (Throwable t) {
            Log.w(TAG, "spoof drag: home state", t);
        }
    }

    /** The spoof started or stopped, began or ended fetching the real location, or moved. Any thread. */
    static void homeChanged() {
        main.post(() -> {
            if (LocationSpoof.isHoming()) {
                main.removeCallbacks(spin);
                main.postDelayed(spin, SPIN_FRAME_MS);
            } else {
                spinFrame = 0;
            }
            setHomeImage();
        });
    }

    /**
     * Injection point: the id of each image the locate button is about to draw (both ids where Maps picks a light or a
     * dark one). While the dot is held it is the ring: drawn in color for the dot's own image, which Maps shows 32dp
     * large with its colors, or tinted by the button for the 24dp ones (follow me, the compass, the car arrow). While
     * the map is centered on a spoofed location, the compass (follow_me) is a house in the dot's dashed ring instead,
     * whose tap moves the spoof to the real location; the ring turns until it is there, and then Maps' own image is
     * back.
     */
    public static int icon(int id) {
        try {
            boolean held = Boolean.TRUE.equals(stateValue(emptyState()));
            Object home = stateValue(homeState());
            Context context = MorpheSettings.context();
            if (context == null) return id;
            Resources resources = context.getResources();
            String name = resources.getResourceEntryName(id);
            if (!held) {
                homeShown = home instanceof String && !((String) home).isEmpty() && name.equals("follow_me");
                if (!homeShown) return id;
                int homeId = resources.getIdentifier((String) home, "drawable", context.getPackageName());
                if (homeId == 0) homeShown = false;
                return homeId == 0 ? id : homeId;
            }
            String ring = name.equals("follow_me") || name.equals("exit_follow_me") || name.startsWith("morphe_")
                    ? "morphe_ic_location_lifted_small"
                    : name.endsWith("_dark") ? "morphe_ic_location_lifted_dark" : "morphe_ic_location_lifted";
            int ringId = resources.getIdentifier(ring, "drawable", context.getPackageName());
            return ringId == 0 ? id : ringId;
        } catch (Throwable t) {
            Log.w(TAG, "spoof drag: button image id", t);
            return id;
        }
    }

    // endregion

    // region Maps' hooks

    /** The locate button's onGloballyPositioned; the patch adds Compose's Function1 to its interfaces. */
    public static final class Placed {
        static final Placed INSTANCE = new Placed();

        /** Function1.invoke, as Maps names it. */
        public Object a(Object coordinates) {
            locateCoordinates = new WeakReference<>(coordinates);
            return null;
        }
    }

    /** Injection point: the locate button's modifier, before the button is drawn with it. */
    public static Object locateModifier(Object modifier) {
        try {
            return onPositioned(modifier, Placed.INSTANCE);
        } catch (Throwable t) {
            Log.w(TAG, "spoof drag: locate modifier", t);
            return modifier;
        }
    }

    /** Injection point: Maps asks whether the marker is still animating, to draw another frame. */
    public static boolean keepAnimating(boolean animating) {
        return animating || phase != Phase.IDLE;
    }

    /**
     * Injection point: Maps' location marker is about to be drawn from [marker], its copy of the marker's state, with
     * [camera] the map's camera; [runnable] is the marker update itself.
     */
    public static void onMarker(Object marker, Object camera, Object runnable) {
        markerRunnable = runnable;
        Phase p = phase;
        if (p == Phase.IDLE) return;
        try {
            Object projection = camera == null ? null : projection(camera);
            if (projection == null) return;
            draw(p, marker, projection);
        } catch (Throwable t) {
            Log.w(TAG, "spoof drag: marker", t);
            setPhase(Phase.IDLE);
        }
    }

    /**
     * Injection point: Maps' camera update is about to draw the location marker from [marker], its own copy of the
     * marker's state. It draws the marker each frame too, so whichever of the two runs last in a frame is what shows:
     * the dot is put here where the marker update put it.
     */
    public static void onCameraMarker(Object marker) {
        if (phase == Phase.IDLE) return;
        Object point = shownPoint;
        if (point == null) return;
        try {
            setMarker(marker, point, shownAccuracy, shownScale);
        } catch (Throwable t) {
            Log.w(TAG, "spoof drag: camera marker", t);
        }
    }

    // endregion

    // region Drawing (render thread)

    /** What the marker update drew last, for the camera update to draw the same. */
    private static volatile Object shownPoint;
    private static volatile int shownAccuracy;
    private static volatile float shownScale = 1;

    private static void show(Object marker, Object point, int accuracy, float scale) {
        setMarker(marker, point, accuracy, scale);
        shownAccuracy = accuracy;
        shownScale = scale;
        shownPoint = point;
    }

    private static void draw(Phase p, Object marker, Object projection) {
        long now = SystemClock.uptimeMillis();
        float t = (now - phaseStart);
        // Maps' own values, read before this frame overwrites them.
        Object real = markerPoint(marker);
        float realNow = markerScale(marker);
        switch (p) {
            case LIFTED: {
                if (!started) {
                    started = true;
                    // Picked up again before Maps caught up with the last drop: from where it was drawn.
                    boolean again = lastPoint != null;
                    Object from = again ? lastPoint : real;
                    float[] at = from == null ? null : project(projection, from);
                    boolean onScreen = at != null && at[0] >= 0 && at[1] >= 0
                            && at[0] <= windowWidth && at[1] <= windowHeight;
                    startX = onScreen ? at[0] : Float.NaN;
                    startY = onScreen ? at[1] : Float.NaN;
                    lastAccuracy = again ? 0 : markerAccuracy(marker);
                    fromScale = again ? lastScale : Math.max(0.01f, markerScale(marker));
                    if (!again) restScale = fromScale;
                    dropPoint = null;
                    dropSent = false;
                }
                float e = Float.isNaN(startX)
                        ? DECELERATE.getInterpolation(Math.min(1, t / DROP_MS))
                        : STANDARD.getInterpolation(Math.min(1, t / LIFT_MS));
                float hx = fingerX + holdDx, hy = fingerY + holdDy;
                float x, y, scale;
                if (Float.isNaN(startX)) {
                    // The dot was off the screen: it grows where the finger holds it.
                    x = hx;
                    y = hy;
                    scale = LIFTED_SCALE * e;
                } else {
                    x = startX + (hx - startX) * e;
                    y = startY + (hy - startY) * e;
                    scale = fromScale + (LIFTED_SCALE - fromScale) * e;
                }
                int accuracy = Math.round(lastAccuracy * (1 - e));
                place(marker, projection, x, y, accuracy, scale);
                break;
            }
            case DROPPING:
            case HOLDING: {
                if (dropPoint == null) {
                    dropPoint = lastPoint;
                    fromScale = lastScale;
                }
                if (dropPoint == null) {
                    setPhase(Phase.IDLE);
                    return;
                }
                if (!dropSent) {
                    dropSent = true;
                    LocationSpoof.dropAt(LocationSpoof.pointLatitude(dropPoint), LocationSpoof.pointLongitude(dropPoint));
                }
                float scale = restScale;
                if (p == Phase.DROPPING) {
                    float e = DECELERATE.getInterpolation(Math.min(1, t / DROP_MS));
                    scale = fromScale + (restScale - fromScale) * e;
                    if (t >= DROP_MS) enter(Phase.HOLDING);
                }
                show(marker, dropPoint, 0, scale);
                lastPoint = dropPoint;
                lastScale = scale;
                if (p == Phase.HOLDING) {
                    // Hand over once Maps' own marker, fed by the spoofed location, is where the dot was dropped, and
                    // has finished its own jump animation: Maps shrinks the dot away from the old place and grows it
                    // back at the new one, and that would show as the dot snapping small.
                    float[] a = real == null ? null : project(projection, real);
                    float[] b = project(projection, dropPoint);
                    boolean there = a != null && b != null && Math.hypot(a[0] - b[0], a[1] - b[1]) < 0.75;
                    steadyFrames = there && realNow == realScale ? steadyFrames + 1 : 0;
                    realScale = realNow;
                    if (steadyFrames >= 3 || t > HOLD_TIMEOUT_MS) enter(Phase.HANDOVER);
                }
                break;
            }
            case HANDOVER: {
                // Maps' own marker again: its accuracy circle grows back, and the dot eases to Maps' own size.
                float e = DECELERATE.getInterpolation(Math.min(1, t / HANDOVER_MS));
                float scale = lastScale + (markerScale(marker) - lastScale) * e;
                if (real != null) show(marker, real, Math.round(markerAccuracy(marker) * e), scale);
                if (t >= HANDOVER_MS) finish();
                break;
            }
            case RETURNING: {
                // The drag was cancelled: the dot goes back to where Maps has it.
                float e = STANDARD.getInterpolation(Math.min(1, t / RETURN_MS));
                float[] home = real == null ? null : project(projection, real);
                if (home == null) {
                    finish();
                    return;
                }
                float x = lastX + (home[0] - lastX) * e, y = lastY + (home[1] - lastY) * e;
                float restScale = markerScale(marker);
                float scale = fromScale + (restScale - fromScale) * e;
                int accuracy = Math.round(markerAccuracy(marker) * e);
                Object point = e >= 1 ? real : unproject(projection, x, y);
                if (point != null) show(marker, point, accuracy, scale);
                if (t >= RETURN_MS) finish();
                break;
            }
            default:
                break;
        }
    }

    /** Draws the marker at screen point (x, y), and remembers it. */
    private static void place(Object marker, Object projection, float x, float y, int accuracy, float scale) {
        Object point = unproject(projection, x, y);
        if (point == null) point = lastPoint;
        if (point == null) return;
        show(marker, point, accuracy, scale);
        lastPoint = point;
        lastX = x;
        lastY = y;
        lastScale = scale;
    }


    private static void enter(Phase next) {
        steadyFrames = 0;
        realScale = Float.NaN;
        phaseStart = SystemClock.uptimeMillis();
        setPhase(next);
    }

    /** The dot's place in the locate button is empty while it is held, dropping, or going back. */
    private static void setPhase(Phase next) {
        phase = next;
        showEmpty(next == Phase.LIFTED || next == Phase.DROPPING || next == Phase.RETURNING);
    }

    private static void finish() {
        setPhase(Phase.IDLE);
        started = false;
        dropPoint = null;
        lastPoint = null;
        shownPoint = null;
    }

    // endregion

    // region The touch (main thread)

    /** Called for each resumed activity: the map screen's touches go through {@link Touch}. */
    static void attach(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
        Window window = activity.getWindow();
        Window.Callback callback = window == null ? null : window.getCallback();
        if (callback == null || callback instanceof Touch) return;
        window.setCallback(new Touch(callback, window));
    }

    /** Whether window point (x, y) is on the locate button. */
    private static boolean onLocateButton(float x, float y) {
        WeakReference<Object> ref = locateCoordinates;
        Object coordinates = ref == null ? null : ref.get();
        if (coordinates == null) return false;
        long[] bounds = windowBounds(coordinates);
        if (bounds == null) return false;
        float left = Float.intBitsToFloat((int) (bounds[0] >>> 32));
        float top = Float.intBitsToFloat((int) bounds[0]);
        int width = (int) (bounds[1] >>> 32), height = (int) bounds[1];
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    private static void requestFrame() {
        Object runnable = markerRunnable;
        if (runnable == null) return;
        try {
            requestFrame(runnable);
        } catch (Throwable t) {
            Log.w(TAG, "spoof drag: frame", t);
        }
    }

    /** The map screen's window callback, passing everything on, and taking a long press on the locate button. */
    private static final class Touch implements Window.Callback {
        private final Window.Callback base;
        private final Window window;
        /** A hold on the locate button is waiting for the long press. */
        private boolean armed;
        /** The gesture is the drag: its events are not passed on. */
        private boolean dragging;
        private float downX, downY;
        private MotionEvent last;
        private final Runnable longPress = this::pickUp;

        Touch(Window.Callback base, Window window) {
            this.base = base;
            this.window = window;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            try {
                if (handle(event)) return true;
            } catch (Throwable t) {
                Log.w(TAG, "spoof drag: touch", t);
            }
            return base.dispatchTouchEvent(event);
        }

        /** Whether the event belongs to the drag. */
        private boolean handle(MotionEvent event) {
            int action = event.getActionMasked();
            if (dragging) {
                switch (action) {
                    case MotionEvent.ACTION_MOVE:
                        fingerX = event.getX();
                        fingerY = event.getY();
                        break;
                    case MotionEvent.ACTION_UP:
                        fingerX = event.getX();
                        fingerY = event.getY();
                        Log.d(TAG, "spoof drag: dropped under " + (fingerX + holdDx) + ", " + (fingerY + holdDy));
                        dragging = false;
                        enter(Phase.DROPPING);
                        requestFrame();
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        enter(Phase.RETURNING);
                        requestFrame();
                        break;
                    default:
                        break;
                }
                return true;
            }
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    disarm();
                    // A finger anywhere else closes the drive button's open speeds.
                    DriveButton.touchDown(event.getX(), event.getY());
                    if (LocationSpoof.canMoveByHand()
                            && onLocateButton(event.getX(), event.getY())) {
                        armed = true;
                        downX = event.getX();
                        downY = event.getY();
                        keep(event);
                        decor().postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (armed) {
                        float slop = ViewConfiguration.get(window.getContext()).getScaledTouchSlop();
                        if (Math.hypot(event.getX() - downX, event.getY() - downY) > slop) disarm();
                        else keep(event);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    // A tap on the house: the spoof moves to the real location, and the button lets go without a tap of its own.
                    boolean tap = armed && homeShown && onLocateButton(event.getX(), event.getY());
                    disarm();
                    if (tap) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        base.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        View decor = decor();
                        decor.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                        // The one the dot's pick-up uses: the tablet ignores CONFIRM and VIRTUAL_KEY.
                        decor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        LocationSpoof.toRealLocation(window.getContext().getApplicationContext());
                        return true;
                    }
                    break;
                default:
                    disarm();
                    break;
            }
            return false;
        }

        private void keep(MotionEvent event) {
            if (last != null) last.recycle();
            last = MotionEvent.obtain(event);
        }

        private void disarm() {
            if (!armed) return;
            armed = false;
            View decor = window.peekDecorView();
            if (decor != null) decor.removeCallbacks(longPress);
            if (last != null) {
                last.recycle();
                last = null;
            }
        }

        private View decor() {
            return window.getDecorView();
        }

        /** The long press: the dot is picked up. */
        private void pickUp() {
            if (!armed || last == null) return;
            MotionEvent event = last;
            last = null;
            armed = false;
            if (!LocationSpoof.canMoveByHand()) {
                event.recycle();
                return;
            }
            View decor = decor();
            decor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            // The button had the touch so far: it lets go without a tap.
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            base.dispatchTouchEvent(cancel);
            cancel.recycle();

            float density = decor.getResources().getDisplayMetrics().density;
            windowWidth = decor.getWidth();
            windowHeight = decor.getHeight();
            holdDx = HOLD_DX_DP * density;
            holdDy = HOLD_DY_DP * density;
            fingerX = event.getX();
            fingerY = event.getY();
            event.recycle();
            dragging = true;
            started = false;
            enter(Phase.LIFTED);
            requestFrame();
            Log.i(TAG, "spoof drag: picked up");
        }

        // region Passed on

        @Override public boolean dispatchKeyEvent(KeyEvent event) { return base.dispatchKeyEvent(event); }
        @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) { return base.dispatchKeyShortcutEvent(event); }
        @Override public boolean dispatchTrackballEvent(MotionEvent event) { return base.dispatchTrackballEvent(event); }
        @Override public boolean dispatchGenericMotionEvent(MotionEvent event) { return base.dispatchGenericMotionEvent(event); }
        @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) { return base.dispatchPopulateAccessibilityEvent(event); }
        @Override public View onCreatePanelView(int featureId) { return base.onCreatePanelView(featureId); }
        @Override public boolean onCreatePanelMenu(int featureId, Menu menu) { return base.onCreatePanelMenu(featureId, menu); }
        @Override public boolean onPreparePanel(int featureId, View view, Menu menu) { return base.onPreparePanel(featureId, view, menu); }
        @Override public boolean onMenuOpened(int featureId, Menu menu) { return base.onMenuOpened(featureId, menu); }
        @Override public boolean onMenuItemSelected(int featureId, MenuItem item) { return base.onMenuItemSelected(featureId, item); }
        @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) { base.onWindowAttributesChanged(attrs); }
        @Override public void onContentChanged() { base.onContentChanged(); }
        @Override public void onWindowFocusChanged(boolean hasFocus) { base.onWindowFocusChanged(hasFocus); }
        @Override public void onAttachedToWindow() { base.onAttachedToWindow(); }
        @Override public void onDetachedFromWindow() { base.onDetachedFromWindow(); }
        @Override public void onPanelClosed(int featureId, Menu menu) { base.onPanelClosed(featureId, menu); }
        @Override public boolean onSearchRequested() { return base.onSearchRequested(); }
        @Override public boolean onSearchRequested(SearchEvent searchEvent) { return base.onSearchRequested(searchEvent); }
        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) { return base.onWindowStartingActionMode(callback); }
        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) { return base.onWindowStartingActionMode(callback, type); }
        @Override public void onActionModeStarted(ActionMode mode) { base.onActionModeStarted(mode); }
        @Override public void onActionModeFinished(ActionMode mode) { base.onActionModeFinished(mode); }
        @Override public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data, Menu menu, int deviceId) { base.onProvideKeyboardShortcuts(data, menu, deviceId); }
        @Override public void onPointerCaptureChanged(boolean hasCapture) { base.onPointerCaptureChanged(hasCapture); }

        // endregion
    }

    // endregion
}
