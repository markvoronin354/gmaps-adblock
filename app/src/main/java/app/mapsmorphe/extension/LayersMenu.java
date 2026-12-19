package app.mapsmorphe.extension;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * Gives Maps' Layers menu (the bottom sheet with "Map type" and "Map details") the Material 3 Expressive look, as part
 * of the "Material 3 Expressive settings" switch:
 * <ul>
 *   <li>The selected tile's picture goes from a rounded square to a rounder shape, with a primary colored ring around
 *   it and a medium weight label in the same color. The ring and the shape morph when the selection changes, and a
 *   tile pressed opens its corners up.</li>
 *   <li>A layer that is on in "Map details" shows a check badge on its picture.</li>
 *   <li>Each section's tiles sit in a rounded card, and the line between the sections is gone. The section titles are
 *   small and primary colored, like the headings of the settings.</li>
 *   <li>The sheet has a 28dp top corners, a drag handle and the settings' surface color, and the close button sits on a
 *   tonal circle.</li>
 * </ul>
 * The sheet is a window of its own: {@link WindowWatcher} hands it over. Its views are found from the pictures' ids, as
 * the sheet is made by a layout engine and has no layout of its own. What is changed here is kept to be given back.
 */
final class LayersMenu {
    private static final String TAG = "MapsMorphe";
    private static final String[] ANCHORS = {
            "layers_menu_default_layer", "layers_menu_satellite_layer", "layers_menu_terrain_layer",
            "layers_menu_traffic_layer", "layers_menu_transit_layer"};

    private LayersMenu() {}

    /** What a view was before it was changed. */
    private static final class Saved {
        Drawable background;
        Drawable foreground;
        int left;
        int top;
        int right;
        int bottom;
        float alpha;
        boolean clipToPadding;
        boolean clipChildren;
        ColorStateList textColors;
        float textSize;
        Typeface typeface;
        Typeface applied;
        ColorStateList tint;
        ViewOutlineProvider outline;
        boolean clipToOutline;
    }

    private static final Map<View, Saved> saved = new WeakHashMap<>();
    private static final Map<View, Tile> tiles = new WeakHashMap<>();
    /** The close button and the sheet of the menu that is open, for the handle to close it with. */
    private static WeakReference<View> closeButton = new WeakReference<>(null);
    private static WeakReference<ViewGroup> sheetView = new WeakReference<>(null);
    private static final String HANDLE_TAG = "morphe_layers_handle";
    private static final String EXTRA_TAG_PREFIX = "morphe_layers_extra:";
    /** The tiles added to Map details: a switch of the settings each, shown on the map. */
    private static final Extra[] EXTRAS = {
            new Extra("flock", "Flock", "Flock cameras", "photo_camera", MorpheSettings.FLOCK_CAMERAS),
            new Extra("labels", "Labels", "Custom labels", "flag_fill1", MorpheSettings.MAP_LABELS_TILE),
    };
    /** The OLED tile, which goes in Map type, beside Maps' own types. */
    private static final Extra OLED = new Extra("oled", "OLED", "OLED map", null, null);
    private static final String DEFAULT_TYPE = "layers_menu_default_layer";
    /** The rings of the Default tile taken off while OLED is the chosen type. */
    private static final Map<View, Drawable> rings = new WeakHashMap<>();
    private static final Map<TextView, ColorStateList> nameColors = new WeakHashMap<>();
    /** The added tiles' cells, of every Map details section. */
    private static final List<WeakReference<View>> extraViews = new ArrayList<>();
    /** The grids whose card has more rows than it shows: they scroll inside the card, so the sheet keeps its height. */
    private static final Map<View, Scroller> scrollers = new WeakHashMap<>();

    /**
     * Where the rows of a Map details card that do not fit are scrolled to. The card keeps the height Maps gave it; a
     * drag on it moves the rows (the grid's cells and the added tiles) up and down inside it.
     */
    private static final class Scroller {
        final ViewGroup section, grid;
        final Context context;
        int more, scroll;
        ValueAnimator animator;

        Scroller(ViewGroup section, ViewGroup grid, Context context) {
            this.section = section;
            this.grid = grid;
            this.context = context;
        }

        void scrollBy(float delta) {
            scrollTo(Math.round(scroll + delta));
        }

        void scrollTo(int to) {
            scroll = Math.max(0, Math.min(more, to));
            styleExtraTiles(section, grid, context);
        }

        void stop() {
            if (animator != null) animator.cancel();
            animator = null;
        }

        /** Lets go: settles at the top or the bottom, the way the finger was moving, else the nearer. */
        void settle(float velocity) {
            stop();
            int to = velocity < -dp(context, 300) ? more : velocity > dp(context, 300) ? 0 : (scroll * 2 > more ? more : 0);
            animator = ValueAnimator.ofInt(scroll, to);
            animator.setDuration(250);
            animator.setInterpolator(Expressive.EMPHASIZED);
            animator.addUpdateListener(a -> scrollTo((Integer) a.getAnimatedValue()));
            animator.start();
        }
    }

    /** The scroller of the card under a point of the screen, if it has rows to scroll. */
    private static Scroller scrollerAt(float x, float y) {
        for (Scroller scroller : new ArrayList<>(scrollers.values())) {
            if (scroller.more <= 0 || !scroller.grid.isShown()) continue;
            int[] at = new int[2];
            scroller.grid.getLocationOnScreen(at);
            if (x >= at[0] && x < at[0] + scroller.grid.getWidth() && y >= at[1] && y < at[1] + scroller.grid.getHeight()) {
                return scroller;
            }
        }
        return null;
    }

    /** A tile added to Map details; [required] is a switch that has to be on for it to show, or null. */
    private static final class Extra {
        final String name, label, description, icon, required;

        Extra(String name, String label, String description, String icon, String required) {
            this.name = name;
            this.label = label;
            this.description = description;
            this.icon = icon;
            this.required = required;
        }

        String tag() { return EXTRA_TAG_PREFIX + name; }

        /** The switch that the tile turns on and off. */
        String key() {
            if (name.equals("oled")) return MorpheSettings.OLED_MAP;
            return name.equals("flock") ? MorpheSettings.FLOCK_CAMERAS_ON_MAP : MorpheSettings.LABELS_ON_MAP;
        }

        boolean wanted() {
            // Both tiles show or hide pins on Maps' map, which the module draws only where it found the label generator.
            if (MapPins.impl == null) return false;
            return required == null || MorpheSettings.get(required);
        }
    }

    private static boolean isExtra(View view) {
        Object tag = view.getTag();
        return tag instanceof String && ((String) tag).startsWith(EXTRA_TAG_PREFIX);
    }

    static boolean styled() {
        return !saved.isEmpty() || !tiles.isEmpty();
    }

    private static Saved save(View view) {
        Saved s = saved.get(view);
        if (s != null) return s;
        s = new Saved();
        s.background = view.getBackground();
        s.foreground = Build.VERSION.SDK_INT >= 23 ? view.getForeground() : null;
        s.left = view.getPaddingLeft();
        s.top = view.getPaddingTop();
        s.right = view.getPaddingRight();
        s.bottom = view.getPaddingBottom();
        s.alpha = view.getAlpha();
        s.outline = view.getOutlineProvider();
        s.clipToOutline = view.getClipToOutline();
        if (view instanceof ViewGroup) {
            s.clipToPadding = ((ViewGroup) view).getClipToPadding();
            s.clipChildren = ((ViewGroup) view).getClipChildren();
        }
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            s.textColors = text.getTextColors();
            s.textSize = text.getTextSize();
            s.typeface = text.getTypeface();
        }
        if (view instanceof ImageView) s.tint = ((ImageView) view).getImageTintList();
        saved.put(view, s);
        return s;
    }

    private static void restore(View view, Saved s) {
        view.setBackground(s.background);
        if (Build.VERSION.SDK_INT >= 23) view.setForeground(s.foreground);
        view.setPadding(s.left, s.top, s.right, s.bottom);
        view.setAlpha(s.alpha);
        view.setOutlineProvider(s.outline);
        view.setClipToOutline(s.clipToOutline);
        if (view instanceof ViewGroup) {
            ((ViewGroup) view).setClipToPadding(s.clipToPadding);
            ((ViewGroup) view).setClipChildren(s.clipChildren);
        }
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (s.textColors != null) text.setTextColor(s.textColors);
            text.setTextSize(TypedValue.COMPLEX_UNIT_PX, s.textSize);
            text.setTypeface(s.typeface);
        }
        if (view instanceof ImageView) ((ImageView) view).setImageTintList(s.tint);
        view.invalidate();
    }

    /** Gives every view back the way it was. */
    static void restoreAll() {
        try {
            for (Map.Entry<View, Saved> entry : new ArrayList<>(saved.entrySet())) {
                if (entry.getKey() != null) restore(entry.getKey(), entry.getValue());
            }
            saved.clear();
            for (Tile tile : new ArrayList<>(tiles.values())) tile.restore();
            tiles.clear();
            ViewGroup sheet = sheetView.get();
            if (sheet != null) {
                View handle = sheet.findViewWithTag(HANDLE_TAG);
                if (handle != null) sheet.removeView(handle);
                sheet.animate().cancel();
                sheet.setTranslationY(0);
            }
            sheetView = new WeakReference<>(null);
            sheets.clear();
            for (WeakReference<View> reference : new ArrayList<>(extraViews)) {
                View extra = reference.get();
                if (extra != null && extra.getParent() instanceof ViewGroup) ((ViewGroup) extra.getParent()).removeView(extra);
            }
            extraViews.clear();
            for (Scroller scroller : new ArrayList<>(scrollers.values())) {
                scroller.stop();
                for (int i = 0; i < scroller.grid.getChildCount(); i++) scroller.grid.getChildAt(i).setTranslationY(0);
            }
            scrollers.clear();
            if (strip != null) {
                if (strip.getParent() instanceof ViewGroup) ((ViewGroup) strip.getParent()).removeView(strip);
                strip = null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Layers menu", t);
        }
    }

    private static float dp(Context context, float dp) {
        return dp * context.getResources().getDisplayMetrics().density;
    }

    private static int id(View view, String name) {
        return view.getResources().getIdentifier(name, "id", view.getContext().getPackageName());
    }

    private static View anchor(View root) {
        for (String name : ANCHORS) {
            int id = id(root, name);
            View found = id == 0 ? null : root.findViewById(id);
            if (found instanceof ImageView) return found;
        }
        return null;
    }

    private static View up(View view, int steps) {
        View v = view;
        for (int i = 0; i < steps && v != null; i++) v = v.getParent() instanceof View ? (View) v.getParent() : null;
        return v;
    }

    /** Restyles the Layers menu in [root], if it is one. Called after every layout: it only changes what differs. */
    static void apply(View root) {
        floatSheet(root);
        if (!MorpheSettings.expressiveLayersMenu()) {
            if (styled()) restoreAll();
            if (OledMap.patched()) updateOledTile(root);
            updatePlainExtras(root);
            return;
        }
        if (!plainRoom.isEmpty()) takeBackPlainRoom();
        View anchor = anchor(root);
        if (anchor == null) return;
        if (OledMap.patched()) updateOledTile(root);
        // The grid of tiles is above the picture, with the tile's cell between; the section and the column of
        // sections are above it. Views in between that are not shown to accessibility are not counted.
        View grid = anchor;
        while (grid != null && !isList(grid)) grid = grid.getParent() instanceof View ? (View) grid.getParent() : null;
        View column = up(grid, 2);
        if (grid == null || !(column instanceof ViewGroup)) return;
        Context context = root.getContext();
        ViewGroup sections = (ViewGroup) column;
        styleSheet(root, sections, context);
        open = new WeakReference<>(root);
        int index = 0;
        for (int i = 0; i < sections.getChildCount(); i++) {
            View child = sections.getChildAt(i);
            if (child instanceof ViewGroup && findList(child) != null) {
                styleSection((ViewGroup) child, context, index++);
            } else if (!(child instanceof ViewGroup) && child.getHeight() <= dp(context, 4)) {
                // The line between the sections.
                save(child);
                if (child.getAlpha() != 0f) child.setAlpha(0f);
            }
        }
    }

    /**
     * The Flock and Labels tiles of Map details with Maps' own look, while the Expressive Layers menu is off: the same
     * tiles in the same places, drawn as Maps draws a tile (a rounded picture, a ring and a colored name when on).
     * Map details is every list of tiles in the window except the one with Maps' map types, which is found by the
     * Default tile's picture; the section is the list's parent, which holds its heading above it. The sheet is
     * Maps' own and scrolls by itself, so a tile that needs a row of its own gets it as room under the list.
     */
    private static void updatePlainExtras(View root) {
        int id = id(root, DEFAULT_TYPE);
        View types = id == 0 ? null : root.findViewById(id);
        while (types != null && !isList(types)) types = types.getParent() instanceof View ? (View) types.getParent() : null;
        if (types == null) return;
        List<ViewGroup> lists = new ArrayList<>();
        collectLists(root, lists);
        Context context = root.getContext();
        for (ViewGroup grid : lists) {
            if (grid == types || grid.getChildCount() == 0 || !grid.isShown()) continue;
            if (grid.getParent() instanceof LinearLayout) styleExtraTiles((ViewGroup) grid.getParent(), grid, context);
        }
    }

    /** Every list of tiles under [view]. */
    private static void collectLists(View view, List<ViewGroup> out) {
        if (isList(view)) {
            out.add((ViewGroup) view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectLists(group.getChildAt(i), out);
        }
    }

    /** The room made under a list for rows of added tiles, while the Expressive Layers menu is off: px, by list. */
    private static final Map<View, Integer> plainRoom = new WeakHashMap<>();

    /** Gives the room back: the Expressive menu pads the lists by itself and keeps what it finds as their own. */
    private static void takeBackPlainRoom() {
        for (Map.Entry<View, Integer> entry : new ArrayList<>(plainRoom.entrySet())) {
            View grid = entry.getKey();
            if (grid != null) grid.setPadding(grid.getPaddingLeft(), grid.getPaddingTop(), grid.getPaddingRight(),
                    grid.getPaddingBottom() - entry.getValue());
        }
        plainRoom.clear();
    }

    /**
     * The OLED tile, in the Map type row: Maps' three tiles move together to make a fourth column for it. It is a map
     * type like them, so while it is chosen Default does not show as chosen, and choosing one of theirs ends it.
     */
    private static void updateOledTile(View root) {
        int id = id(root, DEFAULT_TYPE);
        View picture = id == 0 ? null : root.findViewById(id);
        if (picture == null) return;
        View found = picture;
        while (found != null && !isList(found)) found = found.getParent() instanceof View ? (View) found.getParent() : null;
        if (!(found instanceof ViewGroup) || !(found.getParent() instanceof ViewGroup)) return;
        ViewGroup grid = (ViewGroup) found;
        ViewGroup section = (ViewGroup) grid.getParent();
        if (grid.getChildCount() < 3 || grid.getWidth() <= 0) return;
        List<View> cells = new ArrayList<>();
        for (int i = 0; i < grid.getChildCount(); i++) cells.add(grid.getChildAt(i));
        cells.sort((a, b) -> Integer.compare(a.getLeft(), b.getLeft()));
        if (cells.size() != 3 || cells.get(0).getTop() != cells.get(2).getTop()) return;
        View first = cells.get(0);
        ViewGroup template = first instanceof ViewGroup ? tileOf((ViewGroup) first) : null;
        if (template == null || template.getWidth() <= 0 || first.getWidth() <= 0) return;

        float column = (grid.getWidth() - grid.getPaddingLeft() - grid.getPaddingRight()) / 4f;
        for (int i = 0; i < 3; i++) {
            View cell = cells.get(i);
            float at = grid.getPaddingLeft() + column * i + (column - cell.getWidth()) / 2f - cell.getLeft();
            if (cell.getTranslationX() != at) cell.setTranslationX(at);
        }

        View existing = section.findViewWithTag(OLED.tag());
        FrameLayout cell = existing instanceof FrameLayout ? (FrameLayout) existing : null;
        int width = first.getWidth();
        int height = first.getHeight();
        if (cell == null) {
            cell = buildExtraCell(grid.getContext(), OLED, (ViewGroup) first, template);
            if (cell == null) return;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
            // It takes no room of its own: it is moved up into the row.
            params.bottomMargin = -height;
            section.addView(cell, params);
        }
        float left = grid.getLeft() + grid.getPaddingLeft() + column * 3 + (column - width) / 2f;
        cell.setTranslationX(left - cell.getLeft());
        cell.setTranslationY(grid.getTop() + first.getTop() - cell.getTop());

        View oled = cell.getChildAt(0);
        if (!(oled instanceof ExtraTile)) return;
        ViewGroup standard = template;
        for (View other : cells) {
            ViewGroup tile = other instanceof ViewGroup ? tileOf((ViewGroup) other) : null;
            if (tile == null) continue;
            if (tile.findViewById(id) != null) standard = tile;
            endOledOnTouch(tile, (ExtraTile) oled);
        }
        ((ExtraTile) oled).standard = standard;
        if (!MorpheSettings.expressiveLayersMenu()) {
            ((ExtraTile) oled).showPlain();
            showStandard(standard, !OledMap.on());
        } else {
            styleTile((ViewGroup) oled, grid.getContext(), true);
        }
    }

    /** A finger lifting on one of Maps' map types ends OLED, before Maps takes the tap. */
    private static void endOledOnTouch(ViewGroup tile, ExtraTile oled) {
        tile.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP && OledMap.on()) {
                if (oled.standard != null) showStandard(oled.standard, true);
                setOled(view.getContext(), false);
                if (!MorpheSettings.expressiveLayersMenu()) oled.showPlain();
                else styleTile(oled, view.getContext(), true);
            }
            return false;
        });
    }

    private static void setOled(Context context, boolean on) {
        MorpheSettings.setFromTile(context, MorpheSettings.OLED_MAP, on);
        OledMap.apply();
    }

    /**
     * The color of an unchosen map type's name, read from Maps' own names beside it: Driving mode tells the app it is
     * day or night by the clock, which the sheet does not follow.
     */
    private static int nameColor(View tile) {
        View cell = tile.getParent() instanceof View ? (View) tile.getParent() : null;
        if (cell != null && cell.getParent() instanceof ViewGroup) {
            ViewGroup grid = (ViewGroup) cell.getParent();
            for (int i = grid.getChildCount() - 1; i >= 0; i--) {
                if (grid.getChildAt(i) == cell) continue;
                TextView other = find(grid.getChildAt(i), TextView.class);
                if (other != null) return other.getCurrentTextColor();
            }
        }
        return SettingsStyle.colorOnSurface(tile.getContext());
    }

    /** Takes off, or gives back, the ring and colored name Maps gives the Default tile as the chosen type. */
    private static void showStandard(ViewGroup tile, boolean chosen) {
        ImageView image = find(tile, ImageView.class);
        TextView label = find(tile, TextView.class);
        View wrap = image != null && image.getParent() instanceof View && image.getParent() != tile
                ? (View) image.getParent() : null;
        for (View view : new View[]{tile, wrap}) {
            if (view == null) continue;
            if (!chosen && view.getBackground() != null) {
                rings.put(view, view.getBackground());
                view.setBackground(null);
            } else if (chosen && view.getBackground() == null && rings.containsKey(view)) {
                view.setBackground(rings.remove(view));
            }
        }
        if (label == null) return;
        if (!chosen) {
            int plain = nameColor(tile);
            if (label.getCurrentTextColor() != plain) {
                nameColors.put(label, label.getTextColors());
                label.setTextColor(plain);
            }
        } else if (nameColors.containsKey(label)) {
            label.setTextColor(nameColors.remove(label));
        }
    }

    // region The strip under the navigation bar

    /** The window of the Layers menu that is open, if one is. */
    private static WeakReference<View> open = new WeakReference<>(null);
    private static View strip;

    /**
     * While the Layers menu is open, a strip in the surface color covers the activity under the system navigation bar.
     * Maps' own bottom bar paints that area, and the screen dims it with the rest; when the bar is hidden the area is
     * left clear and the map shows through it under the sheet. The strip is in the activity's window, so it is dimmed
     * the way the bar was. Called by {@link WindowWatcher} every frame while Maps is in front.
     */
    static void updateNavStrip(Activity activity) {
        View root = open.get();
        // A floating menu ends above the bar, and the map shows under it there.
        boolean wanted = activity != null && MorpheSettings.expressiveLayersMenu() && !MorpheSettings.floatingLayersMenu()
                && root != null && root.isAttachedToWindow();
        View decor = activity == null ? null : activity.getWindow().getDecorView();
        if (!wanted || !(decor instanceof FrameLayout)) {
            View old = strip;
            if (old != null) {
                strip = null;
                old.animate().cancel();
                old.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                    if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
                });
            }
            return;
        }
        WindowInsets insets = decor.getRootWindowInsets();
        int height = insets == null ? 0 : Build.VERSION.SDK_INT >= 30
                ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom : insets.getStableInsetBottom();
        if (height <= 0) return;
        if (strip == null || strip.getParent() != decor) {
            if (strip != null && strip.getParent() instanceof ViewGroup) ((ViewGroup) strip.getParent()).removeView(strip);
            strip = new View(activity);
            strip.setAlpha(0f);
            ((FrameLayout) decor).addView(strip, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.BOTTOM));
            strip.animate().alpha(1f).setDuration(150);
        }
        ViewGroup.LayoutParams params = strip.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            strip.setLayoutParams(params);
        }
        strip.setBackgroundColor(SettingsStyle.colorSurface(activity));
    }

    // endregion

    /** Whether the view is a list of tiles: Maps' sheet uses a RecyclerView, older ones a GridView. */
    private static boolean isList(View view) {
        if (!(view instanceof ViewGroup)) return false;
        if (view instanceof GridView) return true;
        for (Class<?> type = view.getClass(); type != null && type != ViewGroup.class; type = type.getSuperclass()) {
            if (type.getName().endsWith("RecyclerView")) return true;
        }
        return false;
    }

    private static ViewGroup findList(View view) {
        if (isList(view)) return (ViewGroup) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ViewGroup found = findList(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends View> T find(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }

    // region The sheet

    private static int screenTop(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        return at[1];
    }

    /** The sheet of each column of sections, found once: while the sheet is dragged, positions no longer say which it is. */
    private static final Map<View, View> sheets = new WeakHashMap<>();

    /** The column of sections in the menu in [root], or null if it is not the Layers menu. */
    private static ViewGroup columnOf(View root) {
        View grid = anchor(root);
        while (grid != null && !isList(grid)) grid = grid.getParent() instanceof View ? (View) grid.getParent() : null;
        View column = up(grid, 2);
        return grid != null && column instanceof ViewGroup ? (ViewGroup) column : null;
    }

    /** The sheet around a column: the highest view that starts where the column does. */
    private static View sheetOf(View column) {
        View sheet = sheets.get(column);
        if (sheet == null || !sheet.isAttachedToWindow()) {
            int top = screenTop(column);
            sheet = column;
            while (sheet.getParent() instanceof View && Math.abs(screenTop((View) sheet.getParent()) - top) <= 1) {
                sheet = (View) sheet.getParent();
            }
            sheets.put(column, sheet);
        }
        return sheet;
    }

    private static void styleSheet(View root, ViewGroup column, Context context) {
        View sheet = sheetOf(column);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            for (View v = column; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                int[] at = new int[2];
                v.getLocationOnScreen(at);
                Log.d(TAG, "layers chain: " + v.getClass().getName() + " top=" + at[1] + " h=" + v.getHeight() + " bg="
                        + (v.getBackground() == null ? null : v.getBackground().getClass().getSimpleName()) + (v == sheet ? " <- sheet" : ""));
            }
        }
        // What is between the column and the sheet must not paint over its corners.
        for (View v = column; v != sheet; v = (View) v.getParent()) {
            if (v.getBackground() instanceof ColorDrawable) {
                save(v);
                v.setBackground(null);
            }
        }
        Saved s = save(sheet);
        if (!(sheet.getBackground() instanceof Sheet)) sheet.setBackground(new Sheet(context));
        if (s.background instanceof Sheet) s.background = null;
        if (sheet instanceof ViewGroup) {
            ((ViewGroup) sheet).setClipChildren(false);
            installDrag((ViewGroup) sheet, context);
        }
        fitWidth(root, sheet);
    }

    /**
     * In landscape Maps puts the sheet's window in from the screen's edge by the width of the camera cutout, but gives
     * it the whole width of the screen, so the window ends past the screen, with the close button on its right end.
     * The window is made as wide as the room it has, and Maps lays the sheet out again to fit.
     */
    private static void fitWidth(View root, View sheet) {
        if (!(root.getLayoutParams() instanceof android.view.WindowManager.LayoutParams)) return;
        android.view.WindowManager.LayoutParams window = (android.view.WindowManager.LayoutParams) root.getLayoutParams();
        int[] at = new int[2];
        root.getLocationOnScreen(at);
        int screen = root.getResources().getDisplayMetrics().widthPixels;
        int width = root.getWidth();
        int overflow = at[0] + width - screen;
        if (overflow <= 1 || width <= 0) return;
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "layers menu: window x=" + at[0] + " width=" + width + " (params " + window.width + ", x "
                    + window.x + ", gravity " + window.gravity + ") past the screen by " + overflow);
        }
        window.width = width - overflow;
        try {
            android.view.WindowManager manager = (android.view.WindowManager) root.getContext()
                    .getSystemService(Context.WINDOW_SERVICE);
            manager.updateViewLayout(root, window);
        } catch (Throwable t) {
            Log.w(TAG, "Layers menu: could not fit the window", t);
        }
    }

    /**
     * The whole sheet can be pulled down to close it, not only the handle. A transparent layer over the sheet passes
     * every touch on to the sheet's content, so taps, the tiles and scrolling work as before, and takes over when a
     * finger moves down while nothing in the content can scroll up (as a bottom sheet does). The sheet then follows the
     * finger, and closes through its own close button when let go of 120dp down or flicked, and springs back
     * otherwise. Maps' sheet does not move by drag on its own.
     */
    private static void installDrag(ViewGroup sheet, Context context) {
        sheetView = new WeakReference<>(sheet);
        if (sheet.findViewWithTag(HANDLE_TAG) != null) return;
        View layer = new View(context);
        layer.setTag(HANDLE_TAG);
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        layer.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final float closeDistance = dp(context, 120);
        final float flick = dp(context, 600);
        final float slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        layer.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean dragging;
            private boolean scrolling;
            private float lastY;
            private Scroller target;
            private VelocityTracker velocity;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                View content = contentOf(sheet, layer);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        dragging = false;
                        scrolling = false;
                        target = scrollerAt(downX, downY);
                        if (target != null) target.stop();
                        sheet.animate().cancel();
                        if (velocity != null) velocity.recycle();
                        velocity = VelocityTracker.obtain();
                        velocity.addMovement(event);
                        if (sheet.getParent() != null) sheet.getParent().requestDisallowInterceptTouchEvent(true);
                        forward(content, event, false);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (velocity != null) velocity.addMovement(event);
                        if (!dragging && !scrolling) {
                            float dy = event.getRawY() - downY;
                            float dx = event.getRawX() - downX;
                            if (target != null && Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)
                                    && ((dy < 0 && target.scroll < target.more) || (dy > 0 && target.scroll > 0))) {
                                // The card has rows to scroll to: the drag moves them.
                                scrolling = true;
                                lastY = downY + Math.signum(dy) * slop;
                                forward(content, event, true);
                            } else if (dy > slop && dy > Math.abs(dx) && content != null && !canScrollUp(content)) {
                                dragging = true;
                                forward(content, event, true);
                            } else {
                                forward(content, event, false);
                            }
                        }
                        if (scrolling && target != null) {
                            target.scrollBy(lastY - event.getRawY());
                            lastY = event.getRawY();
                        }
                        if (dragging) sheet.setTranslationY(Math.max(0, event.getRawY() - downY));
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (scrolling) {
                            float speed = 0;
                            if (velocity != null) {
                                velocity.addMovement(event);
                                velocity.computeCurrentVelocity(1000);
                                speed = velocity.getYVelocity();
                            }
                            scrolling = false;
                            recycle();
                            if (target != null) target.settle(speed);
                            return true;
                        }
                        if (!dragging) {
                            forward(content, event, false);
                            recycle();
                            return true;
                        }
                        float moved = sheet.getTranslationY();
                        float speed = 0;
                        if (velocity != null) {
                            velocity.addMovement(event);
                            velocity.computeCurrentVelocity(1000);
                            speed = velocity.getYVelocity();
                        }
                        recycle();
                        dragging = false;
                        boolean close = event.getActionMasked() == MotionEvent.ACTION_UP
                                && (moved > closeDistance || (moved > 0 && speed > flick));
                        View button = closeButton.get();
                        if (close && button != null) {
                            sheet.animate().translationY(sheet.getHeight()).setDuration(200)
                                    .setInterpolator(Expressive.EMPHASIZED).withEndAction(button::performClick);
                        } else {
                            sheet.animate().translationY(0).setDuration(300).setInterpolator(Expressive.EMPHASIZED);
                        }
                        return true;
                    default:
                        // More fingers go to the content as they are.
                        if (!dragging && !scrolling) forward(content, event, false);
                        return true;
                }
            }

            private void recycle() {
                if (velocity != null) velocity.recycle();
                velocity = null;
            }
        });
        sheet.addView(layer);
    }

    /** The sheet's content: what is in the sheet besides the layer. */
    private static View contentOf(ViewGroup sheet, View layer) {
        for (int i = 0; i < sheet.getChildCount(); i++) {
            View child = sheet.getChildAt(i);
            if (child != layer) return child;
        }
        return null;
    }

    /** Gives [event] to the content as if the layer was not there, or cancels the content's hold on it. */
    private static void forward(View content, MotionEvent event, boolean cancel) {
        if (content == null) return;
        MotionEvent copy = MotionEvent.obtain(event);
        copy.offsetLocation(-content.getLeft(), -content.getTop());
        if (cancel) copy.setAction(MotionEvent.ACTION_CANCEL);
        content.dispatchTouchEvent(copy);
        copy.recycle();
    }

    /** Whether anything in [view] is scrolled down and could scroll back up. */
    private static boolean canScrollUp(View view) {
        if (view.canScrollVertically(-1)) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (canScrollUp(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    /** The sheet: 28dp at the top corners, in the settings' surface color, with a drag handle. */
    private static final class Sheet extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private final float radius;
        private final float handleWidth;
        private final float handleHeight;
        private final float handleTop;

        /** The corners the sheet has while it floats. */
        final float floatingRadius;

        Sheet(Context context) {
            floatingRadius = dp(context, NavigationDock.RADIUS_DP);
            fill.setColor(SettingsStyle.colorSurfaceContainer(context));
            handle.setColor(SettingsStyle.colorOutline(context));
            radius = dp(context, 28);
            handleWidth = dp(context, SettingsStyle.HANDLE_WIDTH_DP);
            handleHeight = dp(context, SettingsStyle.HANDLE_HEIGHT_DP);
            handleTop = dp(context, 8);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            rect.set(b);
            path.reset();
            // Floating, the sheet is a card like the other floating pieces: their corners all round.
            boolean floating = MorpheSettings.floatingLayersMenu();
            float top = floating ? floatingRadius : radius, bottom = floating ? floatingRadius : 0;
            path.addRoundRect(rect, new float[]{top, top, top, top, bottom, bottom, bottom, bottom}, Path.Direction.CW);
            canvas.drawPath(path, fill);
            float x = b.exactCenterX() - handleWidth / 2;
            rect.set(x, b.top + handleTop, x + handleWidth, b.top + handleTop + handleHeight);
            canvas.drawRoundRect(rect, handleHeight / 2, handleHeight / 2, handle);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter colorFilter) { fill.setColorFilter(colorFilter); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // endregion

    // region Floating

    /** What the floating Layers menu changed in its window: the content view's padding and the window's insets. */
    private static final class Floated {
        View content;
        int left, right, bottom;
        View sheet;
        ViewOutlineProvider outline;
        boolean clipToOutline;
        Integer fitInsetsTypes;
        android.view.ViewTreeObserver.OnPreDrawListener frame;
    }

    private static final Map<View, Floated> floated = new WeakHashMap<>();

    /**
     * A rounded rectangle on all four corners, ending where the card ends: the sheet slides in a view taller than the
     * screen, so its own bottom is out of sight.
     */
    private static final class CardOutline extends ViewOutlineProvider {
        final float radius;
        int bottom;

        CardOutline(float radius) {
            this.radius = radius;
        }

        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), bottom > 0 ? bottom : view.getHeight(), radius);
        }
    }

    /** Where the card ends in the sheet's own coordinates: above the content view's bottom padding. */
    private static void clipBottom(View sheet, View content) {
        if (!(sheet.getOutlineProvider() instanceof CardOutline)) return;
        CardOutline outline = (CardOutline) sheet.getOutlineProvider();
        NavigationDock.settleScroll(sheet);
        int[] contentAt = new int[2];
        content.getLocationOnScreen(contentAt);
        int[] sheetAt = new int[2];
        sheet.getLocationOnScreen(sheetAt);
        int limit = contentAt[1] + content.getHeight() - content.getPaddingBottom();
        int bottom = Math.max(1, Math.min(limit - sheetAt[1], sheet.getHeight()));
        if (bottom != outline.bottom) {
            outline.bottom = bottom;
            sheet.invalidateOutline();
        }
    }

    /**
     * The Floating theme's Layers menu: a card with the floating dock's gap at its sides and below it, rounded on every
     * corner. The menu is a window of its own over the whole width, laid out by Maps to fit its content view: that view
     * is padded by the gap at the sides and at the bottom, so Maps lays the sheet out narrower and higher. The window
     * stops above the system's navigation bar; where the gap is smaller than that bar (8 dp under a gesture handle), it
     * is let run under the bar, as the dock does.
     */
    private static void floatSheet(View root) {
        ViewGroup column = columnOf(root);
        if (column == null) return;
        Floated f = floated.get(root);
        if (!MorpheSettings.floatingLayersMenu()) {
            if (f != null) unfloat(root, f);
            return;
        }
        View content = root.findViewById(android.R.id.content);
        View sheet = sheetOf(column);
        if (content == null || sheet == null || content.getHeight() == 0) return;
        if (f == null) {
            f = new Floated();
            f.content = content;
            f.left = content.getPaddingLeft();
            f.right = content.getPaddingRight();
            f.bottom = content.getPaddingBottom();
            floated.put(root, f);
        }
        if (f.sheet != sheet) {
            f.sheet = sheet;
            f.outline = sheet.getOutlineProvider();
            f.clipToOutline = sheet.getClipToOutline();
        }
        int[] gaps = NavigationDock.gaps(root);
        int side = gaps[0], bottomGap = gaps[1];
        int[] at = new int[2];
        root.getLocationOnScreen(at);
        int screen = root.getResources().getDisplayMetrics().heightPixels;
        android.view.Display display = root.getDisplay();
        if (display != null) {
            android.graphics.Point size = new android.graphics.Point();
            display.getRealSize(size);
            screen = size.y;
        }
        int below = screen - (at[1] + root.getHeight());
        if (below > bottomGap && Build.VERSION.SDK_INT >= 30
                && root.getLayoutParams() instanceof android.view.WindowManager.LayoutParams) {
            // The window ends above the bar, higher than the card should: it runs on under the bar.
            android.view.WindowManager.LayoutParams window = (android.view.WindowManager.LayoutParams) root.getLayoutParams();
            int types = window.getFitInsetsTypes();
            if ((types & WindowInsets.Type.navigationBars()) != 0) {
                if (f.fitInsetsTypes == null) f.fitInsetsTypes = types;
                window.setFitInsetsTypes(types & ~WindowInsets.Type.navigationBars());
                try {
                    ((android.view.WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE))
                            .updateViewLayout(root, window);
                } catch (Throwable t) {
                    Log.w(TAG, "Layers menu: could not extend the window", t);
                }
                return;
            }
        }
        int bottom = f.bottom + Math.max(0, bottomGap - below);
        if (content.getPaddingLeft() != f.left + side || content.getPaddingRight() != f.right + side
                || content.getPaddingBottom() != bottom) {
            content.setPadding(f.left + side, content.getPaddingTop(), f.right + side, bottom);
        }
        float radius = dp(root.getContext(), NavigationDock.RADIUS_DP);
        if (!(sheet.getOutlineProvider() instanceof CardOutline) || !sheet.getClipToOutline()) {
            sheet.setOutlineProvider(new CardOutline(radius));
            sheet.setClipToOutline(true);
        }
        clipBottom(sheet, content);
        if (f.frame == null) {
            // The sheet slides in and is dragged without a new layout: the clip follows it every frame.
            final Floated each = f;
            f.frame = () -> {
                if (each.sheet != null && each.content != null && each.sheet.isAttachedToWindow()) {
                    clipBottom(each.sheet, each.content);
                }
                return true;
            };
            root.getViewTreeObserver().addOnPreDrawListener(f.frame);
        }
    }

    private static void unfloat(View root, Floated f) {
        floated.remove(root);
        if (f.frame != null && root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnPreDrawListener(f.frame);
        if (f.content != null) f.content.setPadding(f.left, f.content.getPaddingTop(), f.right, f.bottom);
        if (f.sheet != null) {
            f.sheet.setOutlineProvider(f.outline);
            f.sheet.setClipToOutline(f.clipToOutline);
            f.sheet.invalidate();
        }
        if (f.fitInsetsTypes != null && Build.VERSION.SDK_INT >= 30
                && root.getLayoutParams() instanceof android.view.WindowManager.LayoutParams) {
            android.view.WindowManager.LayoutParams window = (android.view.WindowManager.LayoutParams) root.getLayoutParams();
            window.setFitInsetsTypes(f.fitInsetsTypes);
            try {
                ((android.view.WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE))
                        .updateViewLayout(root, window);
            } catch (Throwable t) {
                Log.w(TAG, "Layers menu: could not give the window back", t);
            }
        }
    }

    // endregion

    // region The sections

    private static void styleSection(ViewGroup section, Context context, int index) {
        ViewGroup grid = findList(section);
        if (grid == null) return;
        // The heading, and the close button next to it in the first section.
        for (int i = 0; i < section.getChildCount(); i++) {
            View child = section.getChildAt(i);
            // Not the grid, and not the added tiles, which are tappable and must not be taken for the close button.
            if (child == grid || isExtra(child)) continue;
            styleHeading(child, context);
        }
        // The tiles' card.
        if (!(grid.getBackground() instanceof Card)) grid.setBackground(new Card(context));
        padGrid(grid, context);
        grid.setClipToPadding(scrollers.containsKey(grid));
        grid.setClipChildren(false);
        for (int i = 0; i < grid.getChildCount(); i++) {
            View cell = grid.getChildAt(i);
            ViewGroup tile = cell instanceof ViewGroup ? tileOf((ViewGroup) cell) : null;
            if (tile != null) {
                ((ViewGroup) cell).setClipChildren(false);
                styleTile(tile, context, index > 0);
            }
        }
        if (index > 0) styleExtraTiles(section, grid, context);
    }

    /** The card's padding around the tiles. */
    private static void padGrid(ViewGroup grid, Context context) {
        Saved saved = save(grid);
        int side = Math.round(dp(context, 16));
        int vertical = Math.round(dp(context, 12));
        int bottom = saved.bottom + vertical;
        if (grid.getPaddingLeft() != saved.left + side || grid.getPaddingTop() != saved.top + vertical
                || grid.getPaddingRight() != saved.right + side || grid.getPaddingBottom() != bottom) {
            grid.setPadding(saved.left + side, saved.top + vertical, saved.right + side, bottom);
        }
    }

    /** The tile in a cell of the grid: the first view in it that can be tapped, or its first child. */
    private static ViewGroup tileOf(ViewGroup cell) {
        for (int i = 0; i < cell.getChildCount(); i++) {
            View child = cell.getChildAt(i);
            if (child instanceof ViewGroup && child.isClickable()) return (ViewGroup) child;
        }
        View first = cell.getChildCount() > 0 ? cell.getChildAt(0) : null;
        return first instanceof ViewGroup ? (ViewGroup) first : null;
    }

    private static void styleHeading(View view, Context context) {
        if (view instanceof TextView) {
            TextView title = (TextView) view;
            Saved s = save(title);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            int color = SettingsStyle.colorPrimary(context);
            if (title.getCurrentTextColor() != color) title.setTextColor(color);
            if (s.applied == null) s.applied = medium(s.typeface);
            if (title.getTypeface() != s.applied) title.setTypeface(s.applied);
            int start = Math.round(dp(context, 24));
            if (title.getPaddingLeft() != s.left + start) {
                title.setPadding(s.left + start, s.top, s.right, s.bottom);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof TextView) {
                    styleHeading(child, context);
                } else if (child.isClickable() && child instanceof ViewGroup) {
                    styleClose((ViewGroup) child, context);
                }
            }
        }
    }

    /** The close button: its X on a tonal circle. */
    private static void styleClose(ViewGroup button, Context context) {
        closeButton = new WeakReference<>(button);
        save(button);
        if (!(button.getBackground() instanceof Circle)) button.setBackground(new Circle(context));
        ImageView icon = find(button, ImageView.class);
        if (icon != null) {
            save(icon);
            int color = SettingsStyle.colorOnSurface(context);
            ColorStateList tint = icon.getImageTintList();
            if (tint == null || tint.getDefaultColor() != color) icon.setImageTintList(ColorStateList.valueOf(color));
        }
    }

    private static Typeface medium(Typeface base) {
        if (Build.VERSION.SDK_INT >= 28) return Typeface.create(base == null ? Typeface.DEFAULT : base, 500, false);
        return base;
    }

    /** A section's card: rounded, in the settings' card color, and 8dp in from the sheet's edges. */
    private static final class Card extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radius;
        private final float inset;

        /** In a floating menu the cards are no rounder than the menu around them. */
        private final float floatingRadius;

        Card(Context context) {
            fill.setColor(SettingsStyle.colorSurfaceContainerHigh(context));
            radius = dp(context, 20);
            floatingRadius = dp(context, NavigationDock.RADIUS_DP);
            inset = dp(context, 8);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            rect.set(b.left + inset, b.top, b.right - inset, b.bottom);
            float r = MorpheSettings.floatingLayersMenu() ? floatingRadius : radius;
            canvas.drawRoundRect(rect, r, r, fill);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter colorFilter) { fill.setColorFilter(colorFilter); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A tonal circle behind the close button, 40dp across, in the middle of the button. */
    private static final class Circle extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float radius;

        Circle(Context context) {
            fill.setColor(SettingsStyle.colorSurfaceContainerHighest(context));
            radius = dp(context, 20);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), radius, fill);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter colorFilter) { fill.setColorFilter(colorFilter); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // endregion


    // region The added tiles

    /**
     * Adds tiles to Map details ("Flock" and "Labels"), each of which shows and hides something on the map. They go
     * in the empty places at the end of the grid's last row, which Maps leaves, so they look like layers; when that
     * row is full the next one is a row of its own below, which the card scrolls to, so the sheet keeps its height.
     * <p>
     * The grid is a RecyclerView of Maps' layers, which can't be given another item from here. Each tile is a view of
     * its own in the section below the grid, with no height of its own (a negative margin takes its row back), moved
     * by its translation to its place. It scrolls with the sheet, and takes touches where it is drawn.
     */
    private static void styleExtraTiles(ViewGroup section, ViewGroup grid, Context context) {
        View first = grid.getChildCount() > 0 ? grid.getChildAt(0) : null;
        ViewGroup template = first instanceof ViewGroup ? tileOf((ViewGroup) first) : null;
        // The last cell, and whether another fits beside it.
        View last = null;
        for (int i = 0; i < grid.getChildCount(); i++) {
            View cell = grid.getChildAt(i);
            if (last == null || cell.getTop() > last.getTop() || (cell.getTop() == last.getTop() && cell.getLeft() > last.getLeft())) {
                last = cell;
            }
        }
        boolean ready = template != null && last != null && template.getWidth() > 0 && first.getWidth() > 0;
        int width = ready ? first.getWidth() : 0;
        int height = ready ? last.getHeight() : 0;
        int right = grid.getWidth() - grid.getPaddingRight() + 2;
        int cursorLeft = ready ? last.getRight() : 0;
        int cursorTop = ready ? last.getTop() : 0;
        // Where each tile goes: the empty places of the last row, then rows of its own.
        List<Extra> placed = new ArrayList<>();
        List<int[]> places = new ArrayList<>();
        int rows = 0;
        for (Extra extra : EXTRAS) {
            if (!ready || !extra.wanted()) continue;
            if (cursorLeft + width > right) {
                cursorLeft = first.getLeft();
                cursorTop += height;
                rows++;
            }
            placed.add(extra);
            places.add(new int[] {cursorLeft, cursorTop});
            cursorLeft += width;
        }
        // The rows that do not fit scroll inside the card, which keeps the height Maps gave it.
        int more = rows * height;
        boolean plain = !MorpheSettings.expressiveLayersMenu();
        if (plain) {
            // Maps' own sheet scrolls by itself: the rows are made room for under the list instead.
            Integer had = plainRoom.get(grid);
            int room = more - (had == null ? 0 : had);
            if (room != 0) {
                grid.setPadding(grid.getPaddingLeft(), grid.getPaddingTop(), grid.getPaddingRight(),
                        grid.getPaddingBottom() + room);
                if (more > 0) plainRoom.put(grid, more);
                else plainRoom.remove(grid);
            }
            more = 0;
        }
        Scroller scroller = scrollers.get(grid);
        if (more > 0) {
            if (scroller == null) {
                scroller = new Scroller(section, grid, context);
                scrollers.put(grid, scroller);
            }
            scroller.more = more;
            scroller.scroll = Math.max(0, Math.min(more, scroller.scroll));
        } else if (scroller != null) {
            scroller.stop();
            scrollers.remove(grid);
            scroller = null;
        }
        int scroll = scroller == null ? 0 : scroller.scroll;
        if (!plain && grid.getClipToPadding() != (scroller != null)) grid.setClipToPadding(scroller != null);
        for (int i = 0; i < grid.getChildCount(); i++) {
            if (grid.getChildAt(i).getTranslationY() != -scroll) grid.getChildAt(i).setTranslationY(-scroll);
        }
        // What the card shows, in the section's coordinates.
        int windowTop = grid.getTop() + grid.getPaddingTop();
        int windowBottom = grid.getBottom() - grid.getPaddingBottom();
        for (Extra extra : EXTRAS) {
            View existing = section.findViewWithTag(extra.tag());
            int at = placed.indexOf(extra);
            if (at < 0) {
                if (existing != null) section.removeView(existing);
                continue;
            }
            FrameLayout cell = existing instanceof FrameLayout ? (FrameLayout) existing : null;
            if (cell == null) {
                cell = buildExtraCell(context, extra, (ViewGroup) first, template);
                if (cell == null) continue;
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
                params.bottomMargin = -height;
                section.addView(cell, params);
                extraViews.add(new WeakReference<>(cell));
            }
            // Its row is taken back, and it is moved up and over to its place.
            ViewGroup.LayoutParams current = cell.getLayoutParams();
            if (current instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) current;
                if (params.width != width || params.height != height || params.bottomMargin != -height) {
                    params.width = width;
                    params.height = height;
                    params.bottomMargin = -height;
                    cell.setLayoutParams(params);
                }
            }
            int[] place = places.get(at);
            float top = grid.getTop() + place[1] - scroll;
            cell.setTranslationX(grid.getLeft() + place[0] - cell.getLeft());
            cell.setTranslationY(top - cell.getTop());
            if (scroller != null) {
                // Only the part inside the card is drawn.
                int clipTop = Math.max(0, Math.round(windowTop - top));
                int clipBottom = Math.min(height, Math.round(windowBottom - top));
                cell.setClipBounds(clipBottom > clipTop ? new Rect(0, clipTop, width, clipBottom) : null);
                cell.setVisibility(clipBottom > clipTop ? View.VISIBLE : View.INVISIBLE);
            } else {
                if (cell.getClipBounds() != null) cell.setClipBounds(null);
                if (cell.getVisibility() != View.VISIBLE) cell.setVisibility(View.VISIBLE);
            }
            View tile = cell.getChildAt(0);
            if (!(tile instanceof ExtraTile)) continue;
            if (MorpheSettings.expressiveLayersMenu()) {
                ((ExtraTile) tile).endPlain();
                styleTile((ViewGroup) tile, context, true);
            } else {
                // Its names are colored like the names of Maps' own tiles, which follow Maps' day or night.
                ((ExtraTile) tile).standard = template;
                ((ExtraTile) tile).showPlain();
            }
        }
    }

    /** The cell of a tile, laid out the way Maps' tiles are: the sizes and places are those of [template]. */
    private static FrameLayout buildExtraCell(Context context, Extra extra, ViewGroup templateCell, ViewGroup template) {
        ImageView templateImage = find(template, ImageView.class);
        TextView templateLabel = find(template, TextView.class);
        if (templateImage == null || templateLabel == null) return null;
        View templateWrap = templateImage.getParent() instanceof View && templateImage.getParent() != template
                ? (View) templateImage.getParent() : template;

        FrameLayout cell = new FrameLayout(context);
        cell.setTag(extra.tag());
        cell.setClipChildren(false);
        ExtraTile tile = new ExtraTile(context, extra.key());
        tile.setClipChildren(false);
        cell.addView(tile, frame(template.getWidth(), template.getHeight(), template.getLeft(), template.getTop()));

        FrameLayout wrap = new FrameLayout(context);
        wrap.setClipChildren(false);
        int wrapLeft = templateWrap == template ? 0 : templateWrap.getLeft();
        int wrapTop = templateWrap == template ? 0 : templateWrap.getTop();
        tile.addView(wrap, frame(templateWrap.getWidth(), templateWrap.getHeight(), wrapLeft, wrapTop));

        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImageDrawable(extra.icon == null ? new OledIcon(context) : new ExtraIcon(context, extra.icon));
        wrap.addView(image, frame(templateImage.getWidth(), templateImage.getHeight(),
                templateImage.getLeft() - (templateWrap == template ? wrapLeft : 0),
                templateImage.getTop() - (templateWrap == template ? wrapTop : 0)));

        TextView label = new TextView(context);
        // A longer name would need a second line, which falls below the card's edge.
        label.setText(extra.label);
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, templateLabel.getTextSize());
        label.setTypeface(templateLabel.getTypeface());
        label.setTextColor(templateLabel.getTextColors());
        label.setGravity(templateLabel.getGravity());
        label.setIncludeFontPadding(templateLabel.getIncludeFontPadding());
        label.setPadding(templateLabel.getPaddingLeft(), templateLabel.getPaddingTop(),
                templateLabel.getPaddingRight(), templateLabel.getPaddingBottom());
        label.setMaxLines(1);
        tile.addView(label, frame(templateLabel.getWidth(), ViewGroup.LayoutParams.WRAP_CONTENT,
                templateLabel.getLeft(), templateLabel.getTop()));
        tile.setContentDescription(extra.description);
        return cell;
    }

    private static FrameLayout.LayoutParams frame(int width, int height, int left, int top) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.START);
        params.leftMargin = left;
        params.topMargin = top;
        return params;
    }

    /** The tile: on when what it shows is shown on the map. A tap turns that on or off. */
    private static final class ExtraTile extends FrameLayout implements Checkable {
        private final String key;
        /** For the OLED tile, Maps' Default tile; for the others, a tile of the list they are in. */
        ViewGroup standard;
        /** The caption's typeface with Maps' own look, made once. */
        private Typeface regular;

        ExtraTile(Context context, String key) {
            super(context);
            this.key = key;
            setClickable(true);
            setOnClickListener(v -> {
                if (this.key.equals(MorpheSettings.OLED_MAP)) {
                    // A map type: choosing it again leaves it chosen. It is drawn over the Default type.
                    if (standard != null) {
                        standard.performClick();
                        if (!MorpheSettings.expressiveLayersMenu()) showStandard(standard, false);
                    }
                    setOled(getContext(), true);
                } else {
                    MorpheSettings.setFromTile(getContext(), this.key, !isChecked());
                    // Without Camera and Waze alerts nothing else is watching these switches.
                    MapPins.refresh();
                }
                if (MorpheSettings.expressiveLayersMenu()) styleTile(this, getContext(), true);
                else showPlain();
            });
        }

        /** The look of a tile of the menu as Maps draws it: a ring round the picture and a colored name when on. */
        void showPlain() {
            boolean checked = isChecked();
            int plain = standard != null ? nameColor(standard) : SettingsStyle.colorOnSurface(getContext());
            // Light names mean a dark sheet.
            boolean dark = Color.luminance(plain) > 0.5f;
            int accent = dark ? 0xFF4BC0CC : 0xFF007B8B;
            ImageView image = find(this, ImageView.class);
            TextView label = find(this, TextView.class);
            if (image != null && image.getDrawable() instanceof OledIcon) {
                ((OledIcon) image.getDrawable()).ring(checked ? accent : 0);
            } else if (image != null && image.getDrawable() instanceof ExtraIcon) {
                ((ExtraIcon) image.getDrawable()).plain(true, checked ? accent : 0);
            }
            if (label != null) {
                int color = checked ? accent : plain;
                if (label.getCurrentTextColor() != color) label.setTextColor(color);
                // Maps' names are regular weight; the one copied when the tile was built can be the medium weight
                // its first caption has while the sheet is still opening.
                if (regular == null) {
                    Typeface face = label.getTypeface();
                    regular = Build.VERSION.SDK_INT >= 28 ? Typeface.create(face, 400, false)
                            : Typeface.create(face, Typeface.NORMAL);
                }
                if (label.getTypeface() != regular) label.setTypeface(regular);
            }
        }

        /** Back to the picture the Expressive menu draws: a plain square, which its tile rounds. */
        void endPlain() {
            ImageView image = find(this, ImageView.class);
            if (image != null && image.getDrawable() instanceof ExtraIcon) ((ExtraIcon) image.getDrawable()).plain(false, 0);
        }

        @Override
        public boolean isChecked() {
            return MorpheSettings.get(key);
        }

        @Override public void setChecked(boolean checked) { }

        @Override public void toggle() { }
    }

    /** The OLED tile's picture: a small black map. */
    private static final class OledIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private int ring;

        OledIcon(Context context) {
            density = context.getResources().getDisplayMetrics().density;
        }

        /** The color of the ring that shows the tile is on, or 0 for none. */
        void ring(int color) {
            if (ring == color) return;
            ring = color;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float inset = ring == 0 ? 0 : 3 * density;
            float radius = 8 * density;
            RectF square = new RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF000000);
            canvas.drawRoundRect(square, radius, radius, paint);
            float w = square.width();
            float h = square.height();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(2 * density);
            paint.setColor(0xFF5F6368);
            canvas.drawLine(square.left + w * 0.12f, square.top + h * 0.38f, square.right - w * 0.12f,
                    square.top + h * 0.24f, paint);
            canvas.drawLine(square.left + w * 0.34f, square.top + h * 0.14f, square.left + w * 0.42f,
                    square.bottom - h * 0.14f, paint);
            canvas.drawLine(square.left + w * 0.14f, square.top + h * 0.76f, square.right - w * 0.14f,
                    square.top + h * 0.62f, paint);
            paint.setColor(0xFFE3E3E3);
            canvas.drawCircle(square.left + w * 0.66f, square.top + h * 0.47f, 3.5f * density, paint);
            if (ring != 0) {
                paint.setColor(ring);
                RectF outer = new RectF(b.left + density, b.top + density, b.right - density, b.bottom - density);
                canvas.drawRoundRect(outer, radius + 2 * density, radius + 2 * density, paint);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * The tile's picture: a tonal square with an icon on it. In the Expressive menu the tile rounds it; with Maps' own
     * look ([plain]) it draws its own rounded corners and the ring that shows the tile is on, as {@link OledIcon} does.
     */
    private static final class ExtraIcon extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF square = new RectF();
        private final Drawable icon;
        private final int size;
        private final float density;
        private boolean plain;
        private int ring;

        ExtraIcon(Context context, String name) {
            fill.setColor(SettingsStyle.colorSurfaceContainerHighest(context));
            icon = SettingsStyle.icon(context, name, SettingsStyle.colorOnSurface(context));
            size = Math.round(dp(context, 28));
            density = context.getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(2 * density);
        }

        /** Whether to draw the rounded picture of Maps' own look, and the color of its ring (0 for none). */
        void plain(boolean plain, int ring) {
            if (this.plain == plain && this.ring == ring) return;
            this.plain = plain;
            this.ring = ring;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (plain) {
                float inset = ring == 0 ? 0 : 3 * density;
                float radius = 8 * density;
                square.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
                canvas.drawRoundRect(square, radius, radius, fill);
                if (ring != 0) {
                    line.setColor(ring);
                    square.set(b.left + density, b.top + density, b.right - density, b.bottom - density);
                    canvas.drawRoundRect(square, radius + 2 * density, radius + 2 * density, line);
                }
            } else {
                canvas.drawRect(b, fill);
            }
            if (icon != null) {
                int x = b.centerX() - size / 2;
                int y = b.centerY() - size / 2;
                icon.setBounds(x, y, x + size, y + size);
                icon.draw(canvas);
            }
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter colorFilter) { fill.setColorFilter(colorFilter); }

        @Override public int getOpacity() { return plain ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE; }
    }

    // endregion

    // region The tiles

    static void styleTile(ViewGroup tile, Context context, boolean badge) {
        Tile state = tiles.get(tile);
        if (state == null) {
            ImageView image = find(tile, ImageView.class);
            TextView label = find(tile, TextView.class);
            if (image == null) return;
            state = new Tile(tile, image, label, context, badge);
            tiles.put(tile, state);
        }
        boolean checked = checked(tile);
        int standard = id(tile, DEFAULT_TYPE);
        if (standard != 0 && OledMap.on() && tile.findViewById(standard) != null) checked = false;
        state.update(context, checked);
    }

    private static boolean checked(View tile) {
        if (tile instanceof Checkable) return ((Checkable) tile).isChecked();
        AccessibilityNodeInfo info = tile.createAccessibilityNodeInfo();
        if (info == null) return false;
        boolean checked = info.isChecked();
        info.recycle();
        return checked;
    }

    /** One tile: its picture, its label, and what is drawn over it. */
    private static final class Tile {
        final ViewGroup tile;
        final View wrap;
        final ImageView image;
        final TextView label;
        final Decor decor;
        final Saved tileSaved;
        final Saved wrapSaved;
        final Saved imageSaved;
        final Saved labelSaved;

        Tile(ViewGroup tile, ImageView image, TextView label, Context context, boolean badge) {
            this.tile = tile;
            this.image = image;
            this.label = label;
            this.wrap = image.getParent() instanceof View && image.getParent() != tile ? (View) image.getParent() : tile;
            this.tileSaved = save(tile);
            this.wrapSaved = wrap == tile ? null : save(wrap);
            this.imageSaved = save(image);
            this.labelSaved = label == null ? null : save(label);
            this.decor = new Decor(this, context, badge);
        }

        void update(Context context, boolean checked) {
            // The ring Maps draws itself goes: the one drawn here replaces it.
            if (tile.getBackground() != null) tile.setBackground(null);
            if (wrap != tile && wrap.getBackground() != null) wrap.setBackground(null);
            if (Build.VERSION.SDK_INT >= 23 && tile.getForeground() != decor) tile.setForeground(decor);
            if (image.getOutlineProvider() != decor.outline) image.setOutlineProvider(decor.outline);
            if (!image.getClipToOutline()) image.setClipToOutline(true);
            if (tile.getClipChildren()) tile.setClipChildren(false);
            if (wrap instanceof ViewGroup && ((ViewGroup) wrap).getClipChildren()) ((ViewGroup) wrap).setClipChildren(false);
            decor.setChecked(checked);
            if (label != null) {
                int color = checked ? SettingsStyle.colorPrimary(context) : SettingsStyle.colorOnSurface(context);
                if (label.getCurrentTextColor() != color) label.setTextColor(color);
                if (labelSaved.applied == null) labelSaved.applied = medium(labelSaved.typeface);
                Typeface wanted = checked ? labelSaved.applied : labelSaved.typeface;
                if (label.getTypeface() != wanted) label.setTypeface(wanted);
            }
        }

        void restore() {
            decor.cancel();
            LayersMenu.restore(tile, tileSaved);
            if (wrapSaved != null) LayersMenu.restore(wrap, wrapSaved);
            LayersMenu.restore(image, imageSaved);
            if (labelSaved != null) LayersMenu.restore(label, labelSaved);
        }
    }

    /**
     * What is drawn over a tile: the ring round its picture, and the check badge, and the corners of the picture. The
     * picture's corners go from 16dp to 24dp when it is selected, and open up to a circle while it is pressed.
     */
    private static final class Decor extends Drawable {
        private static final float BASE_DP = 16;
        private static final float SELECTED_DP = 24;
        private final Tile tile;
        private final boolean badgeOn;
        private final float density;
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private int primary;
        private int onPrimary;
        private boolean checked;
        private boolean known;
        private boolean pressed;
        private float morph;
        private float press;
        private float badge;
        private ValueAnimator morphing;
        private ValueAnimator pressing;
        private ValueAnimator badging;
        final ViewOutlineProvider outline = new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius(view.getWidth(), view.getHeight()));
            }
        };

        Decor(Tile tile, Context context, boolean badgeOn) {
            this.tile = tile;
            this.badgeOn = badgeOn;
            this.density = context.getResources().getDisplayMetrics().density;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(2.5f * density);
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeWidth(1.8f * density);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeJoin(Paint.Join.ROUND);
            colors(context);
        }

        private void colors(Context context) {
            primary = SettingsStyle.colorPrimary(context);
            onPrimary = SettingsStyle.colorOnPrimary(context);
            ring.setColor(primary);
            badgeFill.setColor(primary);
            tick.setColor(onPrimary);
        }

        float radius(float width, float height) {
            float max = Math.min(width, height) / 2;
            float base = BASE_DP * density + (SELECTED_DP - BASE_DP) * density * morph;
            return Math.min(max, base + (max - base) * press);
        }

        void setChecked(boolean checked) {
            if (known && this.checked == checked) return;
            boolean animate = known;
            known = true;
            this.checked = checked;
            if (morphing != null) morphing.cancel();
            if (badging != null) badging.cancel();
            float target = checked ? 1f : 0f;
            if (!animate) {
                morph = target;
                badge = target;
                changed();
                return;
            }
            morphing = animate(morph, target, checked ? 360 : 240, v -> morph = v);
            badging = animate(badge, target, checked ? 320 : 160, v -> badge = v);
        }

        void cancel() {
            for (ValueAnimator animator : new ValueAnimator[]{morphing, pressing, badging}) {
                if (animator != null) animator.cancel();
            }
        }

        private ValueAnimator animate(float from, float to, long duration, FloatSetter setter) {
            ValueAnimator animator = ValueAnimator.ofFloat(from, to);
            animator.setDuration(duration);
            animator.setInterpolator(Expressive.EMPHASIZED);
            animator.addUpdateListener(a -> {
                setter.set((float) a.getAnimatedValue());
                changed();
            });
            animator.start();
            return animator;
        }

        private void changed() {
            tile.image.invalidateOutline();
            invalidateSelf();
            tile.tile.invalidate();
        }

        @Override
        public void draw(Canvas canvas) {
            float offsetX = tile.wrap == tile.tile ? 0 : tile.wrap.getLeft();
            float offsetY = tile.wrap == tile.tile ? 0 : tile.wrap.getTop();
            float left = offsetX + tile.image.getLeft();
            float top = offsetY + tile.image.getTop();
            float right = offsetX + tile.image.getRight();
            float bottom = offsetY + tile.image.getBottom();
            float radius = radius(right - left, bottom - top);
            if (morph > 0.01f) {
                float inflate = 3.5f * density;
                rect.set(left - inflate, top - inflate, right + inflate, bottom + inflate);
                ring.setAlpha(Math.round(255 * Math.min(1f, morph)));
                canvas.drawRoundRect(rect, radius + inflate, radius + inflate, ring);
            }
            if (badgeOn && badge > 0.01f) {
                float size = 8f * density * Math.min(1.15f, badge);
                float cx = right - 4f * density;
                float cy = top + 4f * density;
                badgeFill.setAlpha(Math.round(255 * Math.min(1f, badge)));
                canvas.drawCircle(cx, cy, size, badgeFill);
                path.reset();
                float unit = size / 8f;
                path.moveTo(cx - 3.2f * unit, cy + 0.2f * unit);
                path.lineTo(cx - 0.9f * unit, cy + 2.6f * unit);
                path.lineTo(cx + 3.4f * unit, cy - 2.4f * unit);
                tick.setAlpha(Math.round(255 * Math.min(1f, badge)));
                canvas.drawPath(path, tick);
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
            pressing = animate(press, pressed ? 1f : 0f, pressed ? 140 : 320, v -> press = v);
            return true;
        }

        @Override public void setAlpha(int alpha) { }

        @Override public void setColorFilter(ColorFilter colorFilter) { }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private interface FloatSetter {
        void set(float value);
    }

    // endregion
}
