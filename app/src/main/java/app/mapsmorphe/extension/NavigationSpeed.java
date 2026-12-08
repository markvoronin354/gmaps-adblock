package app.mapsmorphe.extension;

import android.app.Activity;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Current speed and speed limit on the power saving screen.
 * <p>
 * Maps hands the values to {@link #speed(float)} and {@link #limit(int, Object)} as it updates its own speed limit
 * box. The power saving screen gets a white-on-black copy of that box in its bottom left corner.
 */
@SuppressWarnings("unused")
public final class NavigationSpeed {
    private static final String TAG = "MapsMorphe";
    private static final String BOX_TAG = "morphe_power_saving_speed";
    private static final long UPDATE_INTERVAL_MS = 500;
    /** Moves the box a few pixels now and then, like the rest of the screen, so it doesn't burn in. */
    private static final long BURN_IN_SHIFT_MS = 60_000;
    private static final int OVER_LIMIT_COLOR = 0xFFFF5252;
    /** Maps stopped sending values this long ago: it isn't updating while the power saving screen is up. */
    private static final long STALE_MS = 5_000;
    /** About 4 mph: moving, so Maps would be sending speeds if it were updating. */
    private static final float MOVING_METERS_PER_SECOND = 2;

    private static volatile float speedMetersPerSecond = -1;
    private static volatile int speedLimit = -1;
    private static volatile boolean kilometers;
    private static volatile long lastMapsUpdate;

    /** Speed from GPS, used when Maps stops sending speeds while its navigation screen is hidden. */
    private static volatile float gpsMetersPerSecond = -1;
    private static volatile long lastGpsUpdate;
    private static final LocationListener gpsListener = location -> {
        if (location.hasSpeed()) {
            gpsMetersPerSecond = location.getSpeed();
            lastGpsUpdate = System.currentTimeMillis();
        }
    };

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Activity current;
    private static Runnable updater;

    /**
     * Injection point: Maps got a new current speed, in meters per second.
     */
    public static void speed(float metersPerSecond) {
        speedMetersPerSecond = metersPerSecond;
        lastMapsUpdate = System.currentTimeMillis();
    }

    /**
     * Injection point: Maps got a new speed limit (-1 when unknown) in the given units.
     */
    public static void limit(int limit, Object units) {
        speedLimit = limit;
        lastMapsUpdate = System.currentTimeMillis();
        // Maps' units enum prints its number: 0 is kilometers, 1 is miles (other values are other formats).
        String name = units instanceof Enum ? ((Enum<?>) units).name() : "";
        String number = String.valueOf(units);
        if (name.equals("KILOMETERS") || number.equals("0")) kilometers = true;
        else if (name.equals("MILES") || number.equals("1")) kilometers = false;
    }

    static void show(Activity activity) {
        if (!MorpheSettings.powerSavingShowSpeed() && !MorpheSettings.powerSavingShowLimit()) return;
        try {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            View existing = content.findViewWithTag(BOX_TAG);
            LinearLayout box = existing instanceof LinearLayout ? (LinearLayout) existing : create(activity, content);

            hide(current);
            current = activity;
            startGps(activity);
            long started = System.currentTimeMillis();
            updater = new Runnable() {
                @Override
                public void run() {
                    if (current != activity) return;
                    update(activity, box, started);
                    handler.postDelayed(this, UPDATE_INTERVAL_MS);
                }
            };
            handler.post(updater);
        } catch (Throwable t) {
            Log.e(TAG, "Power saving speed: could not show", t);
        }
    }

    static void hide(Activity activity) {
        if (activity == null || activity != current) return;
        handler.removeCallbacks(updater);
        stopGps(activity);
        current = null;
        updater = null;
    }

    private static LinearLayout create(Activity activity, ViewGroup content) {
        LinearLayout box = new LinearLayout(activity);
        box.setTag(BOX_TAG);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        // Speed limit sign: shown only when Maps knows the limit.
        LinearLayout sign = new LinearLayout(activity);
        sign.setOrientation(LinearLayout.VERTICAL);
        sign.setGravity(Gravity.CENTER);
        sign.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        TextView signLabel = text(activity, 11, false);
        signLabel.setText("LIMIT");
        TextView signValue = text(activity, 26, true);
        sign.addView(signLabel);
        sign.addView(signValue);
        LinearLayout.LayoutParams signParams = new LinearLayout.LayoutParams(dp(activity, 64), dp(activity, 64));
        signParams.bottomMargin = dp(activity, 8);
        box.addView(sign, signParams);

        // Current speed.
        LinearLayout speed = new LinearLayout(activity);
        speed.setOrientation(LinearLayout.VERTICAL);
        speed.setGravity(Gravity.CENTER);
        speed.setBackground(outline(activity, false));
        TextView speedValue = text(activity, 28, true);
        TextView speedUnit = text(activity, 13, false);
        speed.addView(speedValue);
        speed.addView(speedUnit);
        box.addView(speed, new LinearLayout.LayoutParams(dp(activity, 64), dp(activity, 72)));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        int margin = dp(activity, 16);
        params.leftMargin = margin;
        params.bottomMargin = margin;
        content.addView(box, params);

        // Stay above the system navigation bar.
        box.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
            p.leftMargin = margin + bars.left;
            p.bottomMargin = margin + bars.bottom;
            v.setLayoutParams(p);
            return insets;
        });
        box.requestApplyInsets();
        return box;
    }

    private static void update(Activity activity, LinearLayout box, long started) {
        LinearLayout sign = (LinearLayout) box.getChildAt(0);
        TextView signValue = (TextView) sign.getChildAt(1);
        LinearLayout speed = (LinearLayout) box.getChildAt(1);
        TextView speedValue = (TextView) speed.getChildAt(0);
        TextView speedUnit = (TextView) speed.getChildAt(1);

        boolean showSpeed = MorpheSettings.powerSavingShowSpeed();
        boolean showLimit = MorpheSettings.powerSavingShowLimit();
        boolean km = kilometers;
        int limit = speedLimit;
        float mps = speedMetersPerSecond;
        long now = System.currentTimeMillis();
        boolean gpsFresh = now - lastGpsUpdate < STALE_MS;
        if (gpsFresh && now - lastMapsUpdate > STALE_MS && gpsMetersPerSecond >= MOVING_METERS_PER_SECOND) {
            // Moving, but Maps isn't sending values: show the GPS speed, and no limit that may be out of date.
            mps = gpsMetersPerSecond;
            limit = -1;
        }
        int current = mps < 0 ? -1 : (int) (mps * (km ? 3.6f : 2.2369363f));

        speed.setVisibility(showSpeed ? View.VISIBLE : View.GONE);
        if (!showLimit) {
            sign.setVisibility(View.GONE);
        } else if (limit > 0) {
            sign.setVisibility(View.VISIBLE);
            // A round sign for km/h, a rectangular one for mph, as on the roads.
            sign.setBackground(outline(activity, km));
            sign.getChildAt(0).setVisibility(km ? View.GONE : View.VISIBLE);
            signValue.setText(String.valueOf(limit));
        } else {
            // With the speed shown the sign keeps its room, so the speed doesn't jump when a limit appears.
            sign.setVisibility(showSpeed ? View.INVISIBLE : View.GONE);
        }

        speedValue.setText(current < 0 ? "--" : String.valueOf(current));
        // The limit decides the color even when its sign is hidden.
        speedValue.setTextColor(limit > 0 && current > limit ? OVER_LIMIT_COLOR : 0xFFFFFFFF);
        speedUnit.setText(km ? "km/h" : "mph");

        int step = (int) ((System.currentTimeMillis() - started) / BURN_IN_SHIFT_MS);
        int shift = dp(activity, 3);
        box.setTranslationX(((step % 3) - 1) * shift);
        box.setTranslationY((((step / 3) % 3) - 1) * shift);
    }

    private static void startGps(Activity activity) {
        try {
            LocationManager manager = activity.getSystemService(LocationManager.class);
            if (manager != null) {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gpsListener, Looper.getMainLooper());
            }
        } catch (Throwable t) {
            Log.w(TAG, "Power saving speed: no GPS speed", t);
        }
    }

    private static void stopGps(Activity activity) {
        try {
            LocationManager manager = activity.getSystemService(LocationManager.class);
            if (manager != null) manager.removeUpdates(gpsListener);
        } catch (Throwable ignored) {
        }
        gpsMetersPerSecond = -1;
    }

    private static TextView text(Activity activity, int sp, boolean bold) {
        TextView view = new TextView(activity);
        view.setTextColor(0xFFFFFFFF);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return view;
    }

    private static GradientDrawable outline(Activity activity, boolean round) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(round ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        if (!round) drawable.setCornerRadius(dp(activity, 12));
        drawable.setColor(0xFF000000);
        drawable.setStroke(dp(activity, 2), 0xFFFFFFFF);
        return drawable;
    }

    private static int dp(Activity activity, int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }
}
