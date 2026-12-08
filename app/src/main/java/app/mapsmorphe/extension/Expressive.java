package app.mapsmorphe.extension;

import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;
import android.widget.Switch;

/**
 * The drawn parts of Material 3 Expressive, made with plain Android views because the Material library can't be
 * used inside Maps (see {@link SettingsStyle}): rows grouped in cards whose corners morph when pressed, the switch
 * with a check in its thumb, and the slide between screens.
 */
final class Expressive {
    /** Where a row is in its group. A row with no card (a note) is {@link #NONE}. */
    static final int NONE = 0;
    static final int ONLY = 1;
    static final int FIRST = 2;
    static final int MIDDLE = 3;
    static final int LAST = 4;

    /** Space between the edge of the screen and a card. */
    static final int MARGIN_DP = 16;
    /** Corners of a group's first and last row on the outside, and between rows. */
    private static final float OUTER_DP = 20;
    private static final float INNER_DP = 4;
    /** The corners a pressed row morphs to, at most (a row is rounded no more than half its height). */
    private static final float PRESSED_DP = 28;
    /** Space between two rows of a group. */
    private static final float GAP_DP = 2;

    /** Material's "emphasized decelerate": fast start, long soft landing. */
    static final Interpolator EMPHASIZED = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);

    private Expressive() {
    }

    /**
     * @return The position of the row at the index in a group of this many rows.
     */
    static int position(int index, int count) {
        if (count <= 1) return ONLY;
        if (index == 0) return FIRST;
        if (index == count - 1) return LAST;
        return MIDDLE;
    }

    /**
     * @return The corner radii of a card, in pixels, as the eight numbers Path.addRoundRect takes: top left, top
     * right, bottom right, bottom left, each across and down.
     */
    static float[] corners(Context context, int position) {
        float top = position == FIRST || position == ONLY ? dp(context, OUTER_DP) : dp(context, INNER_DP);
        float bottom = position == LAST || position == ONLY ? dp(context, OUTER_DP) : dp(context, INNER_DP);
        return new float[]{top, top, top, top, bottom, bottom, bottom, bottom};
    }

    /** The space between two cards of a group, in pixels. */
    static float gap(Context context) {
        return dp(context, GAP_DP);
    }

    private static float dp(Context context, float dp) {
        return dp * context.getResources().getDisplayMetrics().density;
    }

    private static int withAlpha(int color, float fraction) {
        int alpha = Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(fraction, 1f)));
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ---- Rows ---------------------------------------------------------------------------------------------------

    /**
     * The card behind a row: rounded 20dp at the ends of its group and 4dp between rows, with 2dp between rows. When
     * the row is pressed its corners spring open to a pill and back, instead of the usual ripple.
     */
    static final class RowShape extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pressedLayer = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int pressedColor;
        private final Path path = new Path();
        private final RectF card = new RectF();
        private final float[] base = new float[8];
        private final float[] radii = new float[8];
        private final float margin;
        private final float gap;
        private final float pressedRadius;
        private float morph;
        private boolean pressed;
        private ValueAnimator animator;

        RowShape(Context context, int position) {
            fill.setColor(SettingsStyle.colorSurfaceContainer(context));
            pressedColor = withAlpha(SettingsStyle.colorOnSurface(context), 0.12f);
            margin = dp(context, MARGIN_DP);
            gap = dp(context, GAP_DP);
            pressedRadius = dp(context, PRESSED_DP);
            float top = position == FIRST || position == ONLY ? dp(context, OUTER_DP) : dp(context, INNER_DP);
            float bottom = position == LAST || position == ONLY ? dp(context, OUTER_DP) : dp(context, INNER_DP);
            // Top left, top right, bottom right, bottom left; each corner is the same in x and y.
            base[0] = base[1] = base[2] = base[3] = top;
            base[4] = base[5] = base[6] = base[7] = bottom;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            card.set(bounds.left + margin, bounds.top + gap / 2, bounds.right - margin, bounds.bottom - gap / 2);
            float limit = card.height() / 2;
            float target = Math.min(pressedRadius, limit);
            for (int i = 0; i < 8; i++) {
                radii[i] = Math.max(0, Math.min(base[i] + (target - base[i]) * morph, limit));
            }
            path.reset();
            path.addRoundRect(card, radii, Path.Direction.CW);
            canvas.drawPath(path, fill);
            if (morph > 0) {
                pressedLayer.setColor(withAlpha(pressedColor, morph));
                canvas.drawPath(path, pressedLayer);
            }
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            boolean nowPressed = false;
            for (int s : state) if (s == android.R.attr.state_pressed) nowPressed = true;
            if (nowPressed == pressed) return false;
            pressed = nowPressed;
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(morph, pressed ? 1f : 0f);
            animator.setDuration(pressed ? 160 : 380);
            animator.setInterpolator(EMPHASIZED);
            animator.addUpdateListener(a -> {
                morph = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
            return true;
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fill.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ---- Switch -------------------------------------------------------------------------------------------------

    /**
     * Gives the switch the Material 3 look: a 52x32dp track, and a thumb that grows and shows a check when on.
     */
    static void styleSwitch(Switch toggle) {
        if (toggle.getThumbDrawable() instanceof Thumb) return;
        Context context = toggle.getContext();
        toggle.setShowText(false);
        toggle.setSwitchMinWidth(0);
        toggle.setThumbTextPadding(0);
        toggle.setSplitTrack(false);
        // A tint from the app's theme would recolor what is drawn here.
        toggle.setThumbTintList(null);
        toggle.setTrackTintList(null);
        toggle.setThumbDrawable(new Thumb(context));
        toggle.setTrackDrawable(new Track(context));
    }

    /**
     * Like {@link #styleSwitch(Switch)}, for any switch: Maps' own pages use the AppCompat switch, which has the same
     * methods as the framework's but no common type with it. Maps' build has renamed those methods, so they are
     * found by what they take and return: two that return a Drawable (the thumb and the track) and two that take one,
     * paired by setting a probe and seeing which getter returns it. The thumb is the smaller of the two.
     *
     * @return Whether the switch has the new look: false if its methods weren't found.
     */
    static boolean styleAnySwitch(CompoundButton toggle) {
        try {
            SwitchMethods methods = SwitchMethods.of(toggle);
            if (methods == null) return false;
            if (methods.thumb.get(toggle) instanceof Spacer) return true;
            Context context = toggle.getContext();
            methods.setThumb.invoke(toggle, new Spacer(context));
            WholeSwitch whole = new WholeSwitch(context);
            methods.setTrack.invoke(toggle, whole);
            // The switch hands its state to a drawable only when it changes: one set after the row was bound would
            // show off until the first tap, whatever the switch holds.
            whole.setState(toggle.getDrawableState());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Gives the switch back the drawables it had. */
    static void restoreAnySwitch(CompoundButton toggle, Drawable thumb, Drawable track) {
        try {
            SwitchMethods methods = SwitchMethods.of(toggle);
            if (methods == null) return;
            methods.setThumb.invoke(toggle, thumb);
            methods.setTrack.invoke(toggle, track);
        } catch (Throwable ignored) {
        }
    }

    /** @return The thumb (or the track) the switch has now, or null. */
    static Drawable switchDrawable(CompoundButton toggle, boolean thumb) {
        try {
            SwitchMethods methods = SwitchMethods.of(toggle);
            if (methods == null) return null;
            return (Drawable) (thumb ? methods.thumb : methods.track).get(toggle);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The parts of an AppCompat switch that are used: the fields holding the thumb and the track, and the methods
     * setting them. Maps' build has renamed these and removed the getters, so they are found by type: the two fields
     * that hold a Drawable (the thumb being the smaller) and the two methods that take one, paired by setting a probe
     * and seeing which field it lands in.
     */
    private static final class SwitchMethods {
        private static final java.util.Map<Class<?>, SwitchMethods> found = new java.util.HashMap<>();
        private static final java.util.Set<Class<?>> failed = new java.util.HashSet<>();

        final java.lang.reflect.Field thumb;
        final java.lang.reflect.Field track;
        final java.lang.reflect.Method setThumb;
        final java.lang.reflect.Method setTrack;

        private SwitchMethods(java.lang.reflect.Field thumb, java.lang.reflect.Field track,
                              java.lang.reflect.Method setThumb, java.lang.reflect.Method setTrack) {
            this.thumb = thumb;
            this.track = track;
            this.setThumb = setThumb;
            this.setTrack = setTrack;
        }

        static synchronized SwitchMethods of(CompoundButton toggle) {
            Class<?> type = toggle.getClass();
            if (found.containsKey(type)) return found.get(type);
            if (failed.contains(type)) return null;
            SwitchMethods methods = null;
            try {
                methods = find(toggle);
            } catch (Throwable ignored) {
            }
            if (methods == null) failed.add(type);
            else found.put(type, methods);
            return methods;
        }

        private static SwitchMethods find(CompoundButton toggle) throws Exception {
            Class<?> type = toggle.getClass();
            java.util.List<java.lang.reflect.Field> fields = new java.util.ArrayList<>();
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.getType() == Drawable.class) {
                    field.setAccessible(true);
                    fields.add(field);
                }
            }
            java.util.List<java.lang.reflect.Method> setters = new java.util.ArrayList<>();
            for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                java.lang.Class<?>[] parameters = method.getParameterTypes();
                if (!java.lang.reflect.Modifier.isStatic(method.getModifiers())
                        && java.lang.reflect.Modifier.isPublic(method.getModifiers())
                        && parameters.length == 1 && parameters[0] == Drawable.class
                        && method.getReturnType() == void.class) {
                    setters.add(method);
                }
            }
            if (fields.size() != 2 || setters.size() != 2) return null;
            Drawable first = (Drawable) fields.get(0).get(toggle);
            Drawable second = (Drawable) fields.get(1).get(toggle);
            if (first == null || second == null) return null;
            // The thumb is the smaller one, about as wide as it is high.
            boolean firstIsThumb = first.getIntrinsicWidth() <= second.getIntrinsicWidth();
            java.lang.reflect.Field thumbField = firstIsThumb ? fields.get(0) : fields.get(1);
            java.lang.reflect.Field trackField = firstIsThumb ? fields.get(1) : fields.get(0);
            Drawable thumb = firstIsThumb ? first : second;
            Drawable track = firstIsThumb ? second : first;

            // Which setter sets the thumb: set a probe and see which field holds it.
            java.lang.reflect.Method setThumb = null;
            java.lang.reflect.Method setTrack = null;
            for (java.lang.reflect.Method setter : setters) {
                android.graphics.drawable.ColorDrawable probe = new android.graphics.drawable.ColorDrawable(0);
                setter.invoke(toggle, probe);
                boolean sets = thumbField.get(toggle) == probe;
                boolean setsTrack = trackField.get(toggle) == probe;
                // Put back what was there.
                if (sets) setter.invoke(toggle, thumb);
                else if (setsTrack) setter.invoke(toggle, track);
                if (sets) setThumb = setter;
                else if (setsTrack) setTrack = setter;
            }
            if (setThumb == null || setTrack == null) return null;
            return new SwitchMethods(thumbField, trackField, setThumb, setTrack);
        }
    }

    /**
     * The thumb of a switch whose track draws everything: it draws nothing, and is half as wide as the switch so the
     * switch is 52dp wide, whatever way the AppCompat switch places a real thumb.
     */
    private static final class Spacer extends Drawable {
        private final int width;
        private final int height;

        Spacer(Context context) {
            width = Math.round(dp(context, 26));
            height = Math.round(dp(context, 32));
        }

        @Override public void draw(Canvas canvas) { }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSPARENT; }
        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }
    }

    /**
     * A whole switch in one drawable: the track, and the thumb sliding along it. The AppCompat switch gives its track
     * and thumb the same state, so this one follows it, and moves its own thumb.
     */
    private static final class WholeSwitch extends Drawable {
        private final Track track;
        private final Thumb thumb;
        private final float width;
        private final float height;
        private final float travel;
        private final float start;
        private float position;
        private boolean checked;
        private boolean first = true;
        private ValueAnimator animator;

        WholeSwitch(Context context) {
            track = new Track(context);
            thumb = new Thumb(context);
            // The thumb animates its own size: redraw the whole switch when it does.
            thumb.setCallback(new Callback() {
                @Override
                public void invalidateDrawable(Drawable who) {
                    invalidateSelf();
                }

                @Override
                public void scheduleDrawable(Drawable who, Runnable what, long when) {
                }

                @Override
                public void unscheduleDrawable(Drawable who, Runnable what) {
                }
            });
            width = dp(context, 52);
            height = dp(context, 32);
            start = dp(context, 16);
            travel = dp(context, 20);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float left = b.exactCenterX() - width / 2;
            float top = b.exactCenterY() - height / 2;
            // The AppCompat switch gives its track bounds that aren't where the switch is: go by the view itself, which
            // is the drawable's callback.
            Callback callback = getCallback();
            if (callback instanceof View) {
                View view = (View) callback;
                float room = view.getWidth() - view.getPaddingLeft() - view.getPaddingRight();
                left = view.getPaddingLeft() + (room - width) / 2;
                top = (view.getHeight() - height) / 2;
            }
            track.setBounds(Math.round(left), Math.round(top), Math.round(left + width), Math.round(top + height));
            track.draw(canvas);
            float cx = left + start + travel * position;
            thumb.setBounds(Math.round(cx - 1), Math.round(top), Math.round(cx + 1), Math.round(top + height));
            thumb.draw(canvas);
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            boolean nowChecked = false;
            for (int s : state) if (s == android.R.attr.state_checked) nowChecked = true;
            track.setState(state);
            thumb.setState(state);
            if (first) {
                first = false;
                checked = nowChecked;
                position = nowChecked ? 1f : 0f;
                return true;
            }
            if (nowChecked != checked) {
                checked = nowChecked;
                if (animator != null) animator.cancel();
                animator = ValueAnimator.ofFloat(position, checked ? 1f : 0f);
                animator.setDuration(250);
                animator.setInterpolator(EMPHASIZED);
                animator.addUpdateListener(a -> {
                    position = (float) a.getAnimatedValue();
                    invalidateSelf();
                });
                animator.start();
            }
            return true;
        }

        @Override
        public int getIntrinsicWidth() {
            // The AppCompat switch makes itself twice as wide as the wider of its thumb and track.
            return Math.round(width / 2);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(height);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter colorFilter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class Track extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int on;
        private final int off;
        private final int outline;
        private final int disabledOn;
        private final int disabledOff;
        private final int disabledOutline;
        private final int width;
        private final int height;
        private final int side;
        private final float stroke;

        Track(Context context) {
            on = SettingsStyle.colorPrimary(context);
            off = SettingsStyle.colorSurfaceContainerHighest(context);
            outline = SettingsStyle.colorOutline(context);
            int onSurface = SettingsStyle.colorOnSurface(context);
            disabledOn = withAlpha(onSurface, 0.12f);
            disabledOff = withAlpha(onSurface, 0.06f);
            disabledOutline = withAlpha(onSurface, 0.12f);
            width = Math.round(dp(context, 52));
            height = Math.round(dp(context, 32));
            // The thumb is 20dp wide and travels 20dp inside the 52dp track, so its centre goes from 16 to 36dp.
            side = Math.round(dp(context, 6));
            stroke = dp(context, 2);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            boolean checked = false;
            boolean enabled = true;
            for (int s : getState()) {
                if (s == android.R.attr.state_checked) checked = true;
                if (s == -android.R.attr.state_enabled) enabled = false;
            }
            float radius = b.height() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked ? (enabled ? on : disabledOn) : (enabled ? off : disabledOff));
            rect.set(b);
            canvas.drawRoundRect(rect, radius, radius, paint);
            if (!checked) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(stroke);
                paint.setColor(enabled ? outline : disabledOutline);
                rect.inset(stroke / 2, stroke / 2);
                canvas.drawRoundRect(rect, radius - stroke / 2, radius - stroke / 2, paint);
            }
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            return true;
        }

        @Override
        public boolean getPadding(Rect padding) {
            padding.set(side, 0, side, 0);
            return true;
        }

        @Override
        public int getIntrinsicWidth() {
            return width;
        }

        @Override
        public int getIntrinsicHeight() {
            return height;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class Thumb extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint check = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path checkPath = new Path();
        private final int on;
        private final int off;
        private final int disabledOn;
        private final int disabledOff;
        private final int mark;
        private final float small;
        private final float medium;
        private final float large;
        private final int size;
        private float radius;
        private boolean first = true;
        private ValueAnimator animator;

        Thumb(Context context) {
            on = SettingsStyle.colorOnPrimary(context);
            off = SettingsStyle.colorOutline(context);
            disabledOn = SettingsStyle.colorSurface(context);
            disabledOff = withAlpha(SettingsStyle.colorOnSurface(context), 0.38f);
            mark = SettingsStyle.colorPrimary(context);
            small = dp(context, 8);
            medium = dp(context, 12);
            large = dp(context, 14);
            size = Math.round(dp(context, 20));
            check.setStyle(Paint.Style.STROKE);
            check.setStrokeWidth(dp(context, 2));
            check.setStrokeCap(Paint.Cap.ROUND);
            check.setStrokeJoin(Paint.Join.ROUND);
            checkPath.moveTo(-dp(context, 3.5f), dp(context, 0.2f));
            checkPath.lineTo(-dp(context, 1f), dp(context, 2.8f));
            checkPath.lineTo(dp(context, 3.8f), -dp(context, 2.6f));
            radius = small;
        }

        private float targetRadius(int[] state) {
            boolean checked = false;
            boolean pressed = false;
            for (int s : state) {
                if (s == android.R.attr.state_checked) checked = true;
                if (s == android.R.attr.state_pressed) pressed = true;
            }
            return pressed ? large : checked ? medium : small;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            boolean checked = false;
            boolean enabled = true;
            for (int s : getState()) {
                if (s == android.R.attr.state_checked) checked = true;
                if (s == -android.R.attr.state_enabled) enabled = false;
            }
            paint.setColor(checked ? (enabled ? on : disabledOn) : (enabled ? off : disabledOff));
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            canvas.drawCircle(cx, cy, radius, paint);
            if (checked) {
                float fade = (radius - small) / (medium - small);
                check.setColor(withAlpha(enabled ? mark : withAlpha(mark, 0.38f), fade));
                canvas.save();
                canvas.translate(cx, cy);
                canvas.drawPath(checkPath, check);
                canvas.restore();
            }
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            float target = targetRadius(state);
            if (first) {
                // No animation when the row first appears.
                first = false;
                radius = target;
                return true;
            }
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(radius, target);
            animator.setDuration(250);
            animator.setInterpolator(EMPHASIZED);
            animator.addUpdateListener(a -> {
                radius = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
            return true;
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ---- Motion -------------------------------------------------------------------------------------------------

    /**
     * The slide between two screens: the new one comes in from the side while it fades in, the old one fades out and
     * moves a little the other way.
     *
     * The fragment manager sets the screen's view as the animator's target.
     *
     * @param forward Whether the screen is opened (as opposed to going back).
     * @param entering Whether the animated screen is the one coming in.
     */
    static Animator slide(float density, boolean forward, boolean entering) {
        float distance = 48 * density;
        float from = entering ? (forward ? distance : -distance / 2) : 0;
        float to = entering ? 0 : (forward ? -distance / 2 : distance);
        ObjectAnimator move = ObjectAnimator.ofFloat(null, View.TRANSLATION_X, from, to);
        ObjectAnimator fade = ObjectAnimator.ofFloat(null, View.ALPHA, entering ? 0f : 1f, entering ? 1f : 0f);
        AnimatorSet set = new AnimatorSet();
        set.playTogether(move, fade);
        set.setInterpolator(EMPHASIZED);
        set.setDuration(entering ? 420 : 220);
        return set;
    }
}
