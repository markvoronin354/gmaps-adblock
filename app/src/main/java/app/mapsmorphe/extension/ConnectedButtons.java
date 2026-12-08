package app.mapsmorphe.extension;

import android.animation.ArgbEvaluator;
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
import android.graphics.drawable.InsetDrawable;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Checkable;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Gives the rows of connected buttons in Maps' own settings (Map detail 2D / 3D, Color scheme, Mute state) the
 * Material 3 Expressive look, as a connected button group:
 * <ul>
 *   <li>Each button is a fill, with 2dp between neighbours, not an outline with square corners.</li>
 *   <li>The ends of the group are fully rounded, and the corners between buttons are small (4dp).</li>
 *   <li>The selected button is the primary color, and fully rounded. When the selection changes, the corners of
 *   the old and new button morph with Material's emphasized curve.</li>
 *   <li>A pressed button's corners open up to a pill, like the rows' do.</li>
 * </ul>
 * Maps has several kinds of these rows, all found here: radio groups whose ids are "segmented_button_group" (two
 * options) and "inlinebuttonlayout" (three), and a Material toggle group (from the layout
 * "terra_material_button_toggle_group_internal"), found by the name of its class. The buttons keep their behavior;
 * only the background, the text color and the radio buttons' own drawing are replaced, and given back when the page
 * is no longer restyled.
 */
final class ConnectedButtons {
    private static final String TAG = "MapsMorphe";
    /** The space between two buttons. */
    private static final float GAP_DP = 2;
    /** The corners between two buttons, and at the ends of a group before it is a pill. */
    private static final float INNER_DP = 4;
    private static final int MAX_DEPTH = 10;

    private ConnectedButtons() {}

    /** What a button was before: given back by {@link #restore}. */
    private static final class Original {
        Drawable background;
        /** The image a radio button draws itself with, which is what makes it look like a segment. */
        Drawable buttonDrawable;
        ColorStateList textColors;
        /** Where the old background drew, from the edges of the button: it left room above and below. */
        int top;
        int bottom;
        Segment segment;
    }

    private static final Map<View, Original> originals = new WeakHashMap<>();

    /** Whether the view is a row of connected buttons: a toggle group of Maps or of Material. */
    private static boolean isGroup(View view) {
        if (view instanceof RadioGroup) {
            // Two layouts of Maps: two options ("segmented_button_group") and three ("inlinebuttonlayout").
            for (String name : new String[]{"segmented_button_group", "inlinebuttonlayout"}) {
                int id = view.getResources().getIdentifier(name, "id", view.getContext().getPackageName());
                if (id != 0 && view.getId() == id) return true;
            }
            return false;
        }
        if (!(view instanceof LinearLayout)) return false;
        for (Class<?> type = view.getClass(); type != null && type != LinearLayout.class; type = type.getSuperclass()) {
            if (type.getSimpleName().contains("ToggleGroup")) return true;
        }
        return false;
    }

    private static void findGroups(View view, List<ViewGroup> out, int depth) {
        if (depth > MAX_DEPTH || !(view instanceof ViewGroup)) return;
        if (isGroup(view)) {
            out.add((ViewGroup) view);
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) findGroups(group.getChildAt(i), out, depth + 1);
    }

    /** Restyles the connected buttons in [row]. Called again and again: it only changes what differs. */
    static void style(View row, Context context) {
        try {
            List<ViewGroup> groups = new ArrayList<>();
            findGroups(row, groups, 0);
            for (ViewGroup group : groups) styleGroup(group, context);
        } catch (Throwable t) {
            Log.w(TAG, "Connected buttons", t);
        }
    }

    /** Gives every button in [row] back the way it was. */
    static void restore(View row) {
        try {
            List<ViewGroup> groups = new ArrayList<>();
            findGroups(row, groups, 0);
            for (ViewGroup group : groups) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View button = group.getChildAt(i);
                    Original original = originals.remove(button);
                    if (original == null) continue;
                    if (button.getBackground() == original.segment) button.setBackground(original.background);
                    if (button instanceof CompoundButton && original.buttonDrawable != null) {
                        ((CompoundButton) button).setButtonDrawable(original.buttonDrawable);
                    }
                    if (button instanceof TextView && original.textColors != null) {
                        ((TextView) button).setTextColor(original.textColors);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Connected buttons", t);
        }
    }

    private static boolean isButton(View view) {
        return view instanceof TextView && view instanceof Checkable && view.getVisibility() == View.VISIBLE;
    }

    private static void styleGroup(ViewGroup group, Context context) {
        List<View> buttons = new ArrayList<>();
        for (int i = 0; i < group.getChildCount(); i++) {
            if (isButton(group.getChildAt(i))) buttons.add(group.getChildAt(i));
        }
        if (buttons.isEmpty()) return;
        float density = context.getResources().getDisplayMetrics().density;
        float gap = GAP_DP * density;
        int onSurface = SettingsStyle.colorOnSurface(context);
        int onPrimary = SettingsStyle.colorOnPrimary(context);
        int fill = SettingsStyle.colorSurfaceContainerHighest(context);
        int selectedFill = SettingsStyle.colorPrimary(context);

        for (int i = 0; i < buttons.size(); i++) {
            View button = buttons.get(i);
            Original original = originals.get(button);
            if (original == null) {
                // The old background is an inset around the button's real background: where that draws shows how
                // much room Maps left above and below. It is only known once the button has been laid out.
                int[] room = roomOf(button);
                if (room == null) continue;
                original = new Original();
                original.background = button.getBackground();
                if (button instanceof CompoundButton) {
                    original.buttonDrawable = ((CompoundButton) button).getButtonDrawable();
                }
                original.textColors = ((TextView) button).getTextColors();
                original.top = room[0];
                original.bottom = room[1];
                originals.put(button, original);
            }
            // The groups overlap their buttons by the width of their outline: the space between is made up for.
            float overlapBefore = i == 0 ? 0 : overlap(button);
            float overlapAfter = i == buttons.size() - 1 ? 0 : overlap(buttons.get(i + 1));
            float insetLeft = i == 0 ? 0 : Math.max(0, (gap + overlapBefore) / 2);
            float insetRight = i == buttons.size() - 1 ? 0 : Math.max(0, (gap + overlapAfter) / 2);

            Segment segment = original.segment;
            if (segment == null) {
                segment = new Segment(density, onSurface, onPrimary, fill, selectedFill);
                original.segment = segment;
            }
            segment.set(i == 0, i == buttons.size() - 1, insetLeft, original.top, insetRight, original.bottom,
                    onSurface, onPrimary, fill, selectedFill);
            boolean checked = ((Checkable) button).isChecked();
            segment.select(checked);
            if (button.getBackground() != segment) button.setBackground(segment);
            // A radio button draws the segment itself: without that image the fill here is all there is.
            if (button instanceof CompoundButton && ((CompoundButton) button).getButtonDrawable() != null) {
                ((CompoundButton) button).setButtonDrawable(null);
            }
            int text = checked ? onPrimary : onSurface;
            TextView view = (TextView) button;
            if (view.getCurrentTextColor() != text) view.setTextColor(text);
        }
    }

    /** How far this button overlaps the one before it, in pixels. */
    private static float overlap(View button) {
        ViewGroup.LayoutParams params = button.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            return Math.max(0, -((ViewGroup.MarginLayoutParams) params).getMarginStart());
        }
        return 0;
    }

    /** @return The room between the top and bottom of the button and where its own background draws, or null. */
    private static int[] roomOf(View button) {
        if (button.getHeight() == 0) return null;
        Drawable background = button.getBackground();
        if (background instanceof Segment) return null;
        if (background instanceof InsetDrawable) {
            Drawable inner = ((InsetDrawable) background).getDrawable();
            if (inner != null) {
                Rect bounds = inner.getBounds();
                if (bounds.height() > 0 && bounds.height() <= button.getHeight()) {
                    return new int[]{Math.max(0, bounds.top), Math.max(0, button.getHeight() - bounds.bottom)};
                }
            }
        }
        return new int[]{0, 0};
    }

    /**
     * One button's fill. Its corners are small between buttons and a pill at the ends of the group; the selected
     * one, and the one pressed, are a pill all round. The change between the two is animated.
     */
    private static final class Segment extends Drawable {
        private static final ArgbEvaluator COLORS = new ArgbEvaluator();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint overlay = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private final float[] radii = new float[8];
        private final float inner;
        private boolean first;
        private boolean last;
        private float left;
        private float top;
        private float right;
        private float bottom;
        private int fill;
        private int selectedFill;
        private int onSurface;
        private int onPrimary;
        private boolean selected;
        private boolean known;
        private float morph;
        private boolean pressed;
        private float press;
        private ValueAnimator morphing;
        private ValueAnimator pressing;

        Segment(float density, int onSurface, int onPrimary, int fill, int selectedFill) {
            this.inner = INNER_DP * density;
            this.onSurface = onSurface;
            this.onPrimary = onPrimary;
            this.fill = fill;
            this.selectedFill = selectedFill;
        }

        void set(boolean first, boolean last, float left, float top, float right, float bottom,
                 int onSurface, int onPrimary, int fill, int selectedFill) {
            if (this.first == first && this.last == last && this.left == left && this.top == top
                    && this.right == right && this.bottom == bottom && this.onSurface == onSurface
                    && this.onPrimary == onPrimary && this.fill == fill && this.selectedFill == selectedFill) {
                return;
            }
            this.first = first;
            this.last = last;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.onSurface = onSurface;
            this.onPrimary = onPrimary;
            this.fill = fill;
            this.selectedFill = selectedFill;
            invalidateSelf();
        }

        /** Sets whether the button is the selected one: the first time without animation, then with. */
        void select(boolean selected) {
            if (known && this.selected == selected) return;
            boolean animate = known;
            known = true;
            this.selected = selected;
            if (morphing != null) morphing.cancel();
            if (!animate) {
                morph = selected ? 1f : 0f;
                invalidateSelf();
                return;
            }
            morphing = ValueAnimator.ofFloat(morph, selected ? 1f : 0f);
            morphing.setDuration(selected ? 320 : 240);
            morphing.setInterpolator(Expressive.EMPHASIZED);
            morphing.addUpdateListener(a -> {
                morph = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            morphing.start();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            rect.set(bounds.left + left, bounds.top + top, bounds.right - right, bounds.bottom - bottom);
            if (rect.width() <= 0 || rect.height() <= 0) return;
            float pill = rect.height() / 2;
            float amount = Math.max(morph, press);
            float leftEnd = first ? pill : inner;
            float rightEnd = last ? pill : inner;
            float leftRadius = Math.min(leftEnd + (pill - leftEnd) * amount, pill);
            float rightRadius = Math.min(rightEnd + (pill - rightEnd) * amount, pill);
            // Top left, top right, bottom right, bottom left; each corner is the same across and down.
            radii[0] = radii[1] = radii[6] = radii[7] = leftRadius;
            radii[2] = radii[3] = radii[4] = radii[5] = rightRadius;
            path.reset();
            path.addRoundRect(rect, radii, Path.Direction.CW);
            paint.setColor((int) COLORS.evaluate(morph, fill, selectedFill));
            canvas.drawPath(path, paint);
            if (press > 0) {
                int layer = (int) COLORS.evaluate(morph, onSurface, onPrimary);
                overlay.setColor((layer & 0x00FFFFFF) | (Math.round(0.12f * 255 * press) << 24));
                canvas.drawPath(path, overlay);
            }
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            boolean now = false;
            for (int s : state) if (s == android.R.attr.state_pressed) now = true;
            if (now == pressed) return false;
            pressed = now;
            if (pressing != null) pressing.cancel();
            pressing = ValueAnimator.ofFloat(press, pressed ? 1f : 0f);
            pressing.setDuration(pressed ? 140 : 320);
            pressing.setInterpolator(Expressive.EMPHASIZED);
            pressing.addUpdateListener(a -> {
                press = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            pressing.start();
            return true;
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
}
