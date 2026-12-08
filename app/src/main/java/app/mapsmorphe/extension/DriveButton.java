package app.mapsmorphe.extension;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/**
 * The drive button of the navigation screen, while the location is spoofed: a round button in Maps' own button column,
 * under the sound button, that starts and stops the spoofed drive. Held, it opens sideways, as the sound button does,
 * into the speeds the car can drive at: the speed limit, or over it.
 * <p>
 * The row and its round button are made by {@link NavigationButtons}, like the moon and the quick report buttons; the
 * pill is added to that row, over the button.
 */
final class DriveButton {
    private DriveButton() {}

    static final String ROW_TAG = "morphe_drive_row";

    private static final float CHIP_WIDTH_DP = 56, CHIP_INSET_DP = 6;
    private static final long OPEN_MS = 250, CLOSE_MS = 200;
    /** An open pill nothing is done with closes by itself. */
    private static final long AUTO_CLOSE_MS = 5000;
    /** Maps' accent in navigation, as on its sound button's chosen setting: dark and light. */
    private static final int ACCENT_DARK = 0xFF58B9CA, ACCENT_LIGHT = 0xFF007A8C;

    private static WeakReference<Pill> openPill = new WeakReference<>(null);

    /** The play triangle or the pause bars, as the drive is stopped or running. */
    static final class Icon extends NavigationButtons.TintedIcon {
        private boolean pause;

        Icon(int size) {
            super(0xFF1F1F1F, size);
        }

        void setPause(boolean value) {
            if (pause != value) {
                pause = value;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            // Material's play_arrow and pause, in their 24 dp square.
            float unit = size / 24f;
            float left = b.exactCenterX() - 12 * unit, top = b.exactCenterY() - 12 * unit;
            Path path = new Path();
            if (pause) {
                path.addRect(left + 6 * unit, top + 5 * unit, left + 10 * unit, top + 19 * unit, Path.Direction.CW);
                path.addRect(left + 14 * unit, top + 5 * unit, left + 18 * unit, top + 19 * unit, Path.Direction.CW);
            } else {
                path.moveTo(left + 8 * unit, top + 5 * unit);
                path.lineTo(left + 19 * unit, top + 12 * unit);
                path.lineTo(left + 8 * unit, top + 19 * unit);
                path.close();
            }
            canvas.drawPath(path, paint);
        }
    }

    /** The speeds and the start and stop, in one pill that grows out of the button. */
    private static final class Pill extends LinearLayout {
        final View button;
        final TextView[] chips = new TextView[2];
        final ImageView toggle;
        final Icon icon;
        /** The circle's size: the pill's height, and the width it grows from. */
        int circle;
        float progress;
        ValueAnimator animator;
        boolean closing;
        private int disc, ink;
        private int selected = -1;

        final Runnable autoClose = () -> close(this, true);

        Pill(Activity activity, View button) {
            super(activity);
            this.button = button;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            setVisibility(GONE);
            // Taps between the chips are the pill's, not the map's.
            setClickable(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    int width = view.getWidth(), height = view.getHeight();
                    int shown = Math.round(height + (width - height) * progress);
                    outline.setRoundRect(width - shown, 0, width, height, height / 2f);
                }
            });
            setClipToOutline(true);

            Typeface typeface = mapsTypeface(activity);
            for (int i = 0; i < chips.length; i++) {
                TextView chip = new TextView(activity);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine();
                chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
                chip.setTypeface(typeface);
                int value = i;
                chip.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    LocationSpoof.setPace(value);
                    paint(this);
                    close(this, true);
                });
                chips[i] = chip;
                addView(chip);
            }
            chips[LocationSpoof.PACE_LIMIT].setText("Limit");
            chips[LocationSpoof.PACE_LIMIT].setContentDescription("Drive at the speed limit");

            icon = new Icon(dp(activity, 24));
            toggle = new ImageView(activity);
            toggle.setScaleType(ImageView.ScaleType.CENTER);
            toggle.setImageDrawable(icon);
            toggle.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                toggle();
                paint(this);
                close(this, true);
            });
            addView(toggle);
        }
    }

    /** Gives a button row made by NavigationButtons its pill, and the long press that opens it. */
    static void attach(Activity activity, View row) {
        if (!(row instanceof FrameLayout) || ((FrameLayout) row).getChildCount() != 1) return;
        View button = ((FrameLayout) row).getChildAt(0);
        Pill pill = new Pill(activity, button);
        ((FrameLayout) row).addView(pill, new FrameLayout.LayoutParams(0, 0, Gravity.END | Gravity.CENTER_VERTICAL));
        button.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            toggle();
            // A new frame, before which the icon follows: nothing else on the screen need be moving.
            v.invalidate();
        });
        button.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            open(pill);
            return true;
        });
    }

    /** The button's tap: starts or stops the drive. */
    static void toggle() {
        LocationSpoof.setDriving(!LocationSpoof.isDriving());
    }

    static boolean isOpen(View row) {
        Pill pill = pill(row);
        return pill != null && pill.getVisibility() == View.VISIBLE;
    }

    private static Pill pill(View row) {
        if (!(row instanceof ViewGroup) || ((ViewGroup) row).getChildCount() < 2) return null;
        View child = ((ViewGroup) row).getChildAt(1);
        return child instanceof Pill ? (Pill) child : null;
    }

    /**
     * Brings the row up to date, before a frame: the button's icon, and the pill's size, place and colors.
     *
     * @param ring   The diameter of the button's visible circle.
     * @param margin The circle's distance from the row's end.
     * @param disc   The color of the buttons' circle.
     */
    static void update(Activity activity, View row, int ring, int margin, int disc) {
        Pill pill = pill(row);
        if (pill == null || ring <= 0) return;
        if (row.getVisibility() != View.VISIBLE && pill.getVisibility() == View.VISIBLE) close(pill, false);
        int ink = Color.luminance(disc) < 0.5f ? 0xFFE3E3E3 : 0xFF1F1F1F;

        boolean driving = LocationSpoof.isDriving();
        View button = pill.button;
        if (button instanceof ViewGroup && ((ViewGroup) button).getChildCount() >= 2) {
            Drawable drawable = ((ImageView) ((ViewGroup) button).getChildAt(1)).getDrawable();
            if (drawable instanceof Icon) ((Icon) drawable).setPause(driving);
            CharSequence label = driving ? "Stop the drive" : "Start the drive";
            if (!label.equals(button.getContentDescription())) button.setContentDescription(label);
        }

        int chip = dp(activity, CHIP_WIDTH_DP);
        int width = chip * pill.chips.length + ring;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) pill.getLayoutParams();
        if (params.width != width || params.height != ring || params.getMarginEnd() != margin) {
            params.width = width;
            params.height = ring;
            params.setMarginEnd(margin);
            pill.setLayoutParams(params);
        }
        if (pill.circle != ring) {
            pill.circle = ring;
            int inset = dp(activity, CHIP_INSET_DP);
            for (TextView view : pill.chips) {
                view.setLayoutParams(new LinearLayout.LayoutParams(chip, ring - 2 * inset));
            }
            pill.toggle.setLayoutParams(new LinearLayout.LayoutParams(ring, ring));
            pill.selected = -1;
        }
        pill.disc = disc;
        pill.ink = ink;
        paint(pill);
    }

    /** The pill's colors, and which speed is marked. */
    private static void paint(Pill pill) {
        if (pill.circle <= 0) return;
        boolean dark = Color.luminance(pill.disc) < 0.5f;
        String over = LocationSpoof.overLabel();
        TextView overChip = pill.chips[LocationSpoof.PACE_OVER];
        if (!over.contentEquals(overChip.getText())) {
            overChip.setText(over);
            overChip.setContentDescription("Drive over the speed limit");
        }
        pill.icon.setPause(LocationSpoof.isDriving());
        pill.icon.setColor(pill.ink);
        pill.toggle.setContentDescription(LocationSpoof.isDriving() ? "Stop the drive" : "Start the drive");
        // Redone only on a change: this runs before every frame.
        int state = LocationSpoof.pace() * 2 + (dark ? 1 : 0);
        if (pill.selected == state) return;
        pill.selected = state;
        GradientDrawable background = new GradientDrawable();
        background.setColor(pill.disc);
        background.setCornerRadius(pill.circle / 2f);
        pill.setBackground(background);
        // The outline stays the growing one, not the background's.
        int accent = dark ? ACCENT_DARK : ACCENT_LIGHT;
        for (int i = 0; i < pill.chips.length; i++) {
            boolean on = i == LocationSpoof.pace();
            TextView chip = pill.chips[i];
            chip.setSelected(on);
            chip.setTextColor(on ? accent : pill.ink);
            GradientDrawable mark = new GradientDrawable();
            mark.setCornerRadius(pill.circle);
            mark.setColor(on ? (accent & 0x00FFFFFF) | 0x33000000 : Color.TRANSPARENT);
            chip.setBackground(mark);
        }
    }

    private static void open(Pill pill) {
        Pill other = openPill.get();
        if (other != null && other != pill) close(other, false);
        openPill = new WeakReference<>(pill);
        pill.closing = false;
        pill.selected = -1;
        paint(pill);
        pill.setElevation(NavigationButtons.ELEVATION_DP * pill.getResources().getDisplayMetrics().density);
        pill.setVisibility(View.VISIBLE);
        pill.button.setVisibility(View.INVISIBLE);
        animate(pill, 1, OPEN_MS, null);
        pill.removeCallbacks(pill.autoClose);
        pill.postDelayed(pill.autoClose, AUTO_CLOSE_MS);
    }

    private static void close(Pill pill, boolean animated) {
        pill.removeCallbacks(pill.autoClose);
        if (pill.getVisibility() != View.VISIBLE) return;
        Runnable gone = () -> {
            pill.closing = false;
            pill.setVisibility(View.GONE);
            pill.button.setVisibility(View.VISIBLE);
        };
        if (!animated) {
            if (pill.animator != null) pill.animator.cancel();
            pill.progress = 0;
            gone.run();
        } else if (!pill.closing) {
            pill.closing = true;
            animate(pill, 0, CLOSE_MS, gone);
        }
    }

    private static void animate(Pill pill, float to, long duration, Runnable end) {
        if (pill.animator != null) pill.animator.cancel();
        ValueAnimator animator = ValueAnimator.ofFloat(pill.progress, to);
        pill.animator = animator;
        animator.setDuration(duration);
        animator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        animator.addUpdateListener(a -> {
            pill.progress = (float) a.getAnimatedValue();
            pill.invalidateOutline();
            // The speeds fade in once there is room for them.
            float alpha = Math.max(0, Math.min(1, (pill.progress - 0.4f) / 0.6f));
            for (TextView chip : pill.chips) chip.setAlpha(alpha);
            pill.invalidate();
        });
        if (end != null) {
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override public void onAnimationCancel(android.animation.Animator animation) {
                    cancelled = true;
                }

                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (!cancelled) end.run();
                }
            });
        }
        animator.start();
    }

    /** A finger came down on the map screen at window point (x, y): a pill it is not on closes. */
    static void touchDown(float x, float y) {
        Pill pill = openPill.get();
        if (pill == null || pill.getVisibility() != View.VISIBLE) return;
        int[] at = new int[2];
        pill.getLocationInWindow(at);
        if (x < at[0] || x >= at[0] + pill.getWidth() || y < at[1] || y >= at[1] + pill.getHeight()) close(pill, true);
    }

    /** The typeface Maps writes the navigation sheet's time and distance in. */
    private static Typeface mapsTypeface(Activity activity) {
        int id = activity.getResources().getIdentifier("header", "id", activity.getPackageName());
        View header = id == 0 ? null : activity.findViewById(id);
        TextView text = header == null ? null : firstText(header);
        Typeface typeface = text == null ? null : text.getTypeface();
        Typeface base = typeface == null ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : typeface;
        return android.os.Build.VERSION.SDK_INT >= 28 ? Typeface.create(base, 500, false) : base;
    }

    private static TextView firstText(View view) {
        if (view instanceof TextView) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = firstText(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static int dp(Activity activity, float dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }
}
