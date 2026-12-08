package app.mapsmorphe.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Checkable;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The looks Morphe can give Maps, picked from tiles like those of Maps' Layers menu (Morphe → Themes). Default is Maps'
 * own look. Every other tile is a theme with a switch of its own, so themes mix and match: a tap turns one on or off,
 * and Default turns them all off. Default is selected while no theme is on.
 * <p>
 * The tiles get the Layers menu's look from {@link LayersMenu#styleTile}: a ring and a rounder picture when selected,
 * and a check badge on a theme that is on.
 */
final class Themes {
    private Themes() {}

    /** The tiles' pictures. */
    private static final int LOOK_DEFAULT = 0, LOOK_FLOATING = 1, LOOK_EXPRESSIVE = 2;

    /** A theme: the switch that turns it on, its name and its picture. */
    private static final class Theme {
        final String key;
        final String label;
        final int look;

        Theme(String key, String label, int look) {
            this.key = key;
            this.label = label;
            this.look = look;
        }
    }

    private static final Theme[] THEMES = {
            new Theme(MorpheSettings.THEME_FLOATING, "Floating", LOOK_FLOATING),
            new Theme(MorpheSettings.RESTYLE_MAPS_SETTINGS, "Expressive", LOOK_EXPRESSIVE),
    };

    private static final int PICTURE_DP = 72;
    private static final int TILE_DP = 88;

    /** Whether no theme is on: Maps' own look. */
    static boolean isDefault() {
        for (Theme theme : THEMES) if (MorpheSettings.get(theme.key)) return false;
        return true;
    }

    /** The row of tiles: Default, then each theme. */
    static View tiles(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.addView(tile(context, null), tileParams(context));
        for (Theme theme : THEMES) row.addView(tile(context, theme), tileParams(context));
        return row;
    }

    /** Shows each tile as its theme is now, as after a tap or a change made elsewhere. */
    static void refresh(View row) {
        if (!(row instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof Tile) LayersMenu.styleTile((Tile) child, child.getContext(), ((Tile) child).theme != null);
        }
    }

    private static LinearLayout.LayoutParams tileParams(Context context) {
        return new LinearLayout.LayoutParams(dp(context, TILE_DP), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static Tile tile(Context context, Theme theme) {
        Tile tile = new Tile(context, theme);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setClipChildren(false);
        tile.setClipToPadding(false);
        int pad = dp(context, 8);
        tile.setPadding(0, pad, 0, 0);

        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setImageDrawable(new Picture(context, theme == null ? LOOK_DEFAULT : theme.look));
        tile.addView(image, new LinearLayout.LayoutParams(dp(context, PICTURE_DP), dp(context, PICTURE_DP)));

        TextView label = new TextView(context);
        label.setText(theme == null ? "Default" : theme.label);
        SettingsStyle.text(label, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM,
                SettingsStyle.colorOnSurface(context), 20);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setMaxLines(1);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(context, 8);
        tile.addView(label, labelParams);

        tile.setContentDescription(theme == null ? "Default theme, Maps' own look" : theme.label + " theme");
        LayersMenu.styleTile(tile, context, theme != null);
        return tile;
    }

    /** A tile: checked when its theme is on, or for Default when no theme is. */
    private static final class Tile extends LinearLayout implements Checkable {
        final Theme theme;

        Tile(Context context, Theme theme) {
            super(context);
            this.theme = theme;
            setClickable(true);
            setFocusable(true);
            setOnClickListener(v -> {
                SharedPreferences preferences = MorpheSettings.preferences(getContext());
                if (preferences == null) return;
                SharedPreferences.Editor editor = preferences.edit();
                if (this.theme == null) {
                    for (Theme each : THEMES) editor.putBoolean(each.key, false);
                } else {
                    editor.putBoolean(this.theme.key, !MorpheSettings.get(this.theme.key));
                }
                editor.apply();
                if (getParent() instanceof View) refresh((View) getParent());
            });
        }

        @Override
        public boolean isChecked() {
            return theme == null ? isDefault() : MorpheSettings.get(theme.key);
        }

        @Override
        public void setChecked(boolean checked) {
        }

        @Override
        public void toggle() {
        }
    }

    /**
     * A tile's picture: a small map with the directions preview over it. In Default its top card and bottom sheet run
     * to the edges, as Maps draws them; in Floating they are rounded cards with a gap all round. Expressive is a
     * settings page instead, the screens it restyles: rows grouped on cards, rounder at a group's ends than between
     * its rows, each with a switch.
     */
    private static final class Picture extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private final boolean floating;
        private final boolean expressive;
        private final int map;
        private final int road;
        private final int route;
        private final int card;
        private final int line;
        private final int shadow;

        private final int page;
        private final int accent;
        private final int track;

        Picture(Context context, int look) {
            this.floating = look == LOOK_FLOATING;
            this.expressive = look == LOOK_EXPRESSIVE;
            boolean dark = SettingsStyle.isDark(context);
            // Maps' own map colors, day and night, so the picture reads as a map on the settings' gray card.
            map = dark ? 0xFF1E2A38 : 0xFFE8EAED;
            road = dark ? 0xFF3A4C62 : 0xFFFFFFFF;
            route = dark ? 0xFF7CACF8 : 0xFF1A73E8;
            card = dark ? 0xFF3C4043 : 0xFFFFFFFF;
            line = dark ? 0xFF9AA0A6 : 0xFFBDC1C6;
            shadow = dark ? 0x80000000 : 0x33000000;
            // A settings page: Maps' page background, Expressive's cards on it and its switches' colors.
            page = dark ? 0xFF131314 : 0xFFF0F4F9;
            accent = dark ? 0xFFA8C7FA : 0xFF0B57D0;
            track = dark ? 0xFF444746 : 0xFFC4C7C5;
        }

        /** The settings page: a title, then two groups of rows on cards, the first row's switch on. */
        private void drawSettings(Canvas canvas, Rect b, float u) {
            float l = b.left, t = b.top, r = b.right;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(page);
            canvas.drawRect(b, paint);
            paint.setColor(line);
            canvas.drawRoundRect(new RectF(l + 7 * u, t + 7 * u, l + 34 * u, t + 11 * u), 2 * u, 2 * u, paint);

            float big = 7 * u, small = 2 * u, rowHeight = 12 * u, between = 1.5f * u;
            float y = t + 17 * u;
            int[] groups = {2, 1};
            boolean on = true;
            for (int rows : groups) {
                for (int i = 0; i < rows; i++) {
                    float top = i == 0 ? big : small;
                    float bottom = i == rows - 1 ? big : small;
                    rect.set(l + 4 * u, y, r - 4 * u, y + rowHeight);
                    float[] radii = {top, top, top, top, bottom, bottom, bottom, bottom};
                    path.reset();
                    path.addRoundRect(rect, radii, Path.Direction.CW);
                    paint.setColor(card);
                    canvas.drawPath(path, paint);
                    // The row's text and its switch: a pill track with its thumb at the end it is set to.
                    paint.setColor(line);
                    canvas.drawRoundRect(new RectF(rect.left + 5 * u, rect.centerY() - u, rect.left + 30 * u,
                            rect.centerY() + u), u, u, paint);
                    RectF pill = new RectF(rect.right - 20 * u, rect.centerY() - 3.5f * u, rect.right - 6 * u,
                            rect.centerY() + 3.5f * u);
                    paint.setColor(on ? accent : track);
                    canvas.drawRoundRect(pill, 3.5f * u, 3.5f * u, paint);
                    paint.setColor(on ? page : line);
                    float cx = on ? pill.right - 3.5f * u : pill.left + 3.5f * u;
                    canvas.drawCircle(cx, pill.centerY(), on ? 2.5f * u : 1.8f * u, paint);
                    on = false;
                    y += rowHeight + between;
                }
                y += 5 * u;
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float u = b.width() / 72f;
            float l = b.left, t = b.top, r = b.right, bottom = b.bottom;
            if (expressive) {
                drawSettings(canvas, b, u);
                return;
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(map);
            canvas.drawRect(b, paint);

            // Roads, and the route along them.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(3 * u);
            paint.setColor(road);
            canvas.drawLine(l - 2 * u, t + 30 * u, r + 2 * u, t + 24 * u, paint);
            canvas.drawLine(l + 22 * u, t - 2 * u, l + 30 * u, bottom + 2 * u, paint);
            canvas.drawLine(l + 50 * u, t - 2 * u, l + 46 * u, bottom + 2 * u, paint);
            path.reset();
            path.moveTo(l + 27 * u, t + 46 * u);
            path.lineTo(l + 25 * u, t + 29 * u);
            path.lineTo(l + 48 * u, t + 25 * u);
            path.lineTo(l + 50 * u, t + 18 * u);
            paint.setColor(route);
            paint.setStrokeWidth(2.5f * u);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);

            float gap = floating ? 4 * u : 0;
            float radius = floating ? 5 * u : 0;

            // The card with the start and destination.
            rect.set(l + gap, t + gap, r - gap, t + gap + 13 * u);
            card(canvas, rect, radius, radius, u);
            paint.setColor(line);
            canvas.drawRoundRect(new RectF(rect.left + 7 * u, rect.centerY() - u, rect.left + 34 * u, rect.centerY() + u),
                    u, u, paint);

            // The sheet with the route and the Start button: a drag handle, a line of text and the button.
            float top = bottom - gap - 21 * u;
            rect.set(l + gap, top, r - gap, bottom - gap);
            card(canvas, rect, floating ? radius : 6 * u, radius, u);
            paint.setColor(line);
            canvas.drawRoundRect(new RectF(rect.centerX() - 5 * u, top + 2.5f * u, rect.centerX() + 5 * u, top + 3.7f * u),
                    u, u, paint);
            canvas.drawRoundRect(new RectF(rect.left + 6 * u, top + 7 * u, rect.left + 30 * u, top + 9 * u), u, u, paint);
            paint.setColor(route);
            canvas.drawRoundRect(new RectF(rect.left + 6 * u, top + 12.5f * u, rect.left + 26 * u, top + 17.5f * u),
                    2.5f * u, 2.5f * u, paint);
        }

        /** A card with its soft shadow: rounded {@code topRadius} at the top and {@code bottomRadius} at the bottom. */
        private void card(Canvas canvas, RectF rect, float topRadius, float bottomRadius, float u) {
            float[] radii = {topRadius, topRadius, topRadius, topRadius, bottomRadius, bottomRadius, bottomRadius, bottomRadius};
            path.reset();
            RectF below = new RectF(rect.left, rect.top + 0.8f * u, rect.right, rect.bottom + 0.8f * u);
            path.addRoundRect(below, radii, Path.Direction.CW);
            paint.setColor(shadow);
            canvas.drawPath(path, paint);
            path.reset();
            path.addRoundRect(rect, radii, Path.Direction.CW);
            paint.setColor(card);
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }

        @Override public void setColorFilter(ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }

        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    private static int dp(Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }
}
