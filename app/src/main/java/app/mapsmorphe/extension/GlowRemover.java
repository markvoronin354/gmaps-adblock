package app.mapsmorphe.extension;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Takes the soft glow and the thin outline off the small pieces Maps puts over the navigation map (the Re-center
 * chip and the box around the speed limit sign and the speedometer), which are drawn with a background of layers: a
 * blurred glow, a ring, then the fill. The sign itself has no glow and is left as Maps draws it. The layers are drawn
 * into a picture, the area of the solid fill and its color are read from it, and the background becomes a plain
 * rounded shape of that size and color.
 * <p>
 * In place of the glow, each piece casts the badges' shadow ({@link NavigationButtons#ELEVATION_DP}) from its plain shape,
 * unless it has an elevation of its own.
 * <p>
 * The pieces at the left edge are also moved sideways so that their (now visible) edge is the dock's gap from the
 * screen's edge, in line with the dock and the turn card.
 */
final class GlowRemover {
    private static final String TAG = "MapsMorphe";

    private static final class State {
        Drawable original;
        Drawable applied;
        int insetLeft;
        /** The view's own elevation and outline, before it cast the shadow. */
        float elevation;
        android.view.ViewOutlineProvider outline;
    }

    private static final Map<View, State> states = new WeakHashMap<>();

    private GlowRemover() {}

    static void update(Activity activity, boolean on) {
        try {
            int id = activity.getResources().getIdentifier("bottommapoverlay_container", "id", activity.getPackageName());
            View root = id == 0 ? null : activity.findViewById(id);
            if (!on) {
                restore();
                return;
            }
            if (root != null) walk(root);
        } catch (Throwable t) {
            Log.e(TAG, "Glow remover: could not update", t);
        }
    }

    private static void walk(View view) {
        Drawable background = view.getBackground();
        State state = states.get(view);
        if (view.getWidth() > 0 && view.getHeight() > 0 && view.getVisibility() == View.VISIBLE) {
            if (background instanceof LayerDrawable && hasGlow((LayerDrawable) background)) {
                flatten(view, (LayerDrawable) background);
                state = states.get(view);
            }
            if (state != null && view.getBackground() == state.applied) align(view, state);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) walk(group.getChildAt(i));
        }
    }

    /**
     * Whether a background has Maps' glow: a {@code ShapeDrawable} layer (a blurred shape) under the fill, as on the
     * Re-center chip and the box around the speedometer. The speed limit sign is layers too, a white plate and its
     * black ring, with the number as a view beside it: it has no glow, and a plain shape in
     * its place (lifted by the shadow's elevation over the text) would be a blank white box.
     */
    private static boolean hasGlow(LayerDrawable layers) {
        for (int i = 0; i < layers.getNumberOfLayers(); i++) {
            if (layers.getDrawable(i) instanceof ShapeDrawable) return true;
        }
        return false;
    }

    private static void flatten(View view, LayerDrawable layers) {
        int w = view.getWidth(), h = view.getHeight();
        Bitmap picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        layers.setBounds(0, 0, w, h);
        layers.draw(canvas);
        int[] pixels = new int[w * h];
        picture.getPixels(pixels, 0, w, 0, 0, w, h);
        picture.recycle();
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((pixels[y * w + x] >>> 24) >= 250) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        // Nothing solid yet: Maps has not painted it.
        if (maxX < minX || maxY < minY) return;
        int bw = maxX - minX + 1, bh = maxY - minY + 1;
        int fill = pixels[((minY + maxY) / 2) * w + (minX + maxX) / 2] | 0xFF000000;
        // The corner: the first solid pixel of the top row says how round it is.
        int first = minX;
        for (int x = minX; x <= maxX; x++) {
            if ((pixels[minY * w + x] >>> 24) >= 250) {
                first = x;
                break;
            }
        }
        float inset = first - minX;
        float radius = inset;
        for (int i = 0; i < 6; i++) radius = inset + (float) Math.sqrt(Math.max(0f, radius - 0.25f));
        radius = Math.min(radius, Math.min(bw, bh) / 2f);

        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius);
        State state = states.get(view);
        if (state == null) {
            state = new State();
            state.elevation = view.getElevation();
            state.outline = view.getOutlineProvider();
            states.put(view, state);
        }
        state.original = layers;
        state.applied = new InsetDrawable(shape, minX, minY, w - 1 - maxX, h - 1 - maxY);
        state.insetLeft = minX;
        view.setBackground(state.applied);
        if (state.elevation == 0) {
            // The shadow follows the background's outline: the plain shape inside the room the glow had.
            view.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
            view.setElevation(NavigationButtons.ELEVATION_DP * view.getResources().getDisplayMetrics().density);
        }
    }

    /** Moves a piece at the left edge so its visible edge is the dock's gap from the screen. */
    private static void align(View view, State state) {
        float density = view.getResources().getDisplayMetrics().density;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        float natural = at[0] - view.getTranslationX() + state.insetLeft;
        int screen = view.getRootView().getWidth();
        float shift = 0;
        if (MorpheSettings.floatingNavigationDock() && natural < screen / 3f) {
            shift = NavigationDock.gaps(view)[0] - natural;
            if (Math.abs(shift) > 40 * density) shift = 0;
        }
        if (view.getTranslationX() != shift) view.setTranslationX(shift);
    }

    private static void restore() {
        if (states.isEmpty()) return;
        for (Map.Entry<View, State> entry : new ArrayList<>(states.entrySet())) {
            View view = entry.getKey();
            State state = entry.getValue();
            if (view == null) continue;
            if (view.getBackground() == state.applied && state.original != null) view.setBackground(state.original);
            view.setTranslationX(0);
            view.setElevation(state.elevation);
            view.setOutlineProvider(state.outline);
        }
        states.clear();
    }
}
