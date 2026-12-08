package app.mapsmorphe.extension;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/**
 * The look of the Morphe screens: Material 3 Expressive, in Maps' blue, set in Maps' own fonts and icons.
 * <p>
 * The colors are the Material 3 roles written out here, not read from a theme. The Material and AndroidX libraries
 * can't be used inside Maps: their resource ids are filled in when an app is built, and Maps' ids are different.
 * The Expressive parts (grouped rows whose corners morph when pressed, the switch, rounded dialogs) are drawn by
 * {@link Expressive}.
 */
final class SettingsStyle {
    static final String FONT_BRAND = "GoogleSansRegular";
    static final String FONT_BRAND_MEDIUM = "GoogleSansMedium";
    static final String FONT_TEXT = "GoogleSansTextRegular";
    static final String FONT_TEXT_MEDIUM = "GoogleSansTextMedium";

    // Material 3 type scale (sp)
    static final float TYPE_HEADLINE_LARGE = 32;
    static final float TYPE_HEADLINE_SMALL = 24;
    static final float TYPE_TITLE_LARGE = 22;
    static final float TYPE_TITLE_MEDIUM = 16;
    static final float TYPE_TITLE_SMALL = 14;
    static final float TYPE_BODY_LARGE = 16;
    static final float TYPE_BODY_MEDIUM = 14;
    static final float TYPE_BODY_SMALL = 12;
    static final float TYPE_LABEL_LARGE = 14;

    private static final Map<String, Typeface> fonts = new HashMap<>();

    private SettingsStyle() {
    }

    /**
     * @return Whether Maps is in its dark theme: its own setting (Settings > App & display > Theme), not the
     * phone's, unless it follows the phone.
     */
    /**
     * Set while Maps' own settings page is being styled: whether that page is dark, as its text says. Maps shows
     * the Navigation settings in navigation's color scheme, which can differ from the app's theme.
     */
    static Boolean darkOverride;

    /** The drag handle of every sheet: Maps' own on its place and directions sheets, 40 dp by 4 dp. */
    static final int HANDLE_WIDTH_DP = 40;
    static final int HANDLE_HEIGHT_DP = 4;

    static boolean isDark(Context context) {
        if (darkOverride != null) return darkOverride;
        String theme = null;
        try {
            SharedPreferences maps = context.getSharedPreferences("settings_preference", Context.MODE_PRIVATE);
            theme = maps.getString("dark_mode", null);
        } catch (Throwable ignored) {
        }
        if ("ON".equals(theme)) return true;
        if ("OFF".equals(theme)) return false;
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    // ---- Material 3 color roles ---------------------------------------------------------------------------------

    private static int pick(Context context, int light, int dark) {
        return isDark(context) ? dark : light;
    }

    /** The page behind the rows. */
    static int colorSurface(Context context) {
        return pick(context, 0xFFF0F4F9, 0xFF131314);
    }

    /** Rows and cards, which sit on the page. */
    static int colorSurfaceContainer(Context context) {
        return pick(context, 0xFFFFFFFF, 0xFF1E1F20);
    }

    /** Dialogs and other things above the rows. */
    static int colorSurfaceContainerHigh(Context context) {
        return pick(context, 0xFFFFFFFF, 0xFF282A2C);
    }

    /** A switch's track when it is off. */
    static int colorSurfaceContainerHighest(Context context) {
        return pick(context, 0xFFE1E3E1, 0xFF37393B);
    }

    static int colorOnSurface(Context context) {
        return pick(context, 0xFF1F1F1F, 0xFFE3E3E3);
    }

    static int colorOnSurfaceVariant(Context context) {
        return pick(context, 0xFF444746, 0xFFC4C7C5);
    }

    static int colorOutline(Context context) {
        return pick(context, 0xFF747775, 0xFF8E918F);
    }

    static int colorPrimary(Context context) {
        return pick(context, 0xFF0B57D0, 0xFFA8C7FA);
    }

    static int colorOnPrimary(Context context) {
        return pick(context, 0xFFFFFFFF, 0xFF062E6F);
    }

    static int colorPrimaryContainer(Context context) {
        return pick(context, 0xFFD3E3FD, 0xFF0842A0);
    }

    static int colorOnPrimaryContainer(Context context) {
        return pick(context, 0xFF041E49, 0xFFD3E3FD);
    }

    static int colorSecondaryContainer(Context context) {
        return pick(context, 0xFFC2E7FF, 0xFF004A77);
    }

    static int colorOnSecondaryContainer(Context context) {
        return pick(context, 0xFF001D35, 0xFFC2E7FF);
    }

    // ---- Names the screens use ------------------------------------------------------------------------------

    static int background(Context context) {
        return colorSurface(context);
    }

    /** Titles and icons. */
    static int primary(Context context) {
        return colorOnSurface(context);
    }

    /** Summaries, and the header's buttons. */
    static int secondary(Context context) {
        return colorOnSurfaceVariant(context);
    }

    /** Section headings. */
    static int heading(Context context) {
        return colorPrimary(context);
    }

    /** The circle behind each icon of the main menu. */
    static int iconCircle(Context context) {
        return colorSecondaryContainer(context);
    }

    /** The color, faded out when the row is turned off. */
    static ColorStateList withDisabled(int color) {
        int disabled = Color.argb(Math.round(Color.alpha(color) * 0.38f), Color.red(color), Color.green(color),
                Color.blue(color));
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{disabled, color});
    }

    // ---- Fonts and icons --------------------------------------------------------------------------------------

    /**
     * @return One of Maps' fonts, or the default font if Maps doesn't have it.
     */
    static Typeface font(Context context, String name) {
        synchronized (fonts) {
            if (fonts.containsKey(name)) return fonts.get(name);
            Typeface typeface = null;
            try {
                int id = context.getResources().getIdentifier(name, "font", context.getPackageName());
                if (id != 0) typeface = context.getResources().getFont(id);
            } catch (Throwable ignored) {
            }
            if (typeface == null) typeface = name.contains("Medium") ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
            fonts.put(name, typeface);
            return typeface;
        }
    }

    static void text(TextView view, String font, float sizeSp, int color) {
        view.setTypeface(font(view.getContext(), font));
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(withDisabled(color));
    }

    /**
     * Like {@link #text}, with a set line height: Maps' pages are Compose, which adds no extra space above and below
     * the text like a TextView does.
     */
    static void text(TextView view, String font, float sizeSp, int color, float lineHeightDp) {
        text(view, font, sizeSp, color);
        view.setIncludeFontPadding(false);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            view.setLineHeight(Math.round(lineHeightDp * view.getResources().getDisplayMetrics().density));
        }
    }

    /**
     * @return Maps' own icon (gs_..._vd_theme_24), else the one the patch adds (morphe_maps_...), in the color.
     */
    static Drawable icon(Context context, String name, int color) {
        String packageName = context.getPackageName();
        int id = context.getResources().getIdentifier("gs_" + name + "_vd_theme_24", "drawable", packageName);
        if (id == 0) id = context.getResources().getIdentifier("morphe_maps_" + name, "drawable", packageName);
        if (id == 0) return null;
        Drawable drawable = context.getDrawable(id);
        if (drawable == null) return null;
        drawable = drawable.mutate();
        drawable.setTint(color);
        return drawable;
    }

    static GradientDrawable circle(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    // ---- Rows -------------------------------------------------------------------------------------------------

    /**
     * Styles a row: a card in a group of rows (see {@link Expressive.RowShape}), its title and summary in Google Sans
     * Text, 16dp from the edges of the card. A row that isn't a button or a switch (a note) has no card.
     *
     * @param position Where the row is in its group, one of the {@link Expressive} positions.
     */
    static void styleRow(View row, int position) {
        Context context = row.getContext();
        int margin = MorpheSettingsActivity.dp(context, Expressive.MARGIN_DP + 16);
        row.setPaddingRelative(margin, row.getPaddingTop(), margin, row.getPaddingBottom());
        row.setMinimumHeight(MorpheSettingsActivity.dp(context, 56 + 2));
        row.setBackground(position == Expressive.NONE ? null : new Expressive.RowShape(context, position));
        View title = row.findViewById(android.R.id.title);
        if (title instanceof TextView) {
            TextView view = (TextView) title;
            text(view, FONT_TEXT, TYPE_BODY_LARGE, primary(context), 24);
            view.setSingleLine(false);
            view.setMaxLines(3);
            view.setEllipsize(TextUtils.TruncateAt.END);
        }
        View summary = row.findViewById(android.R.id.summary);
        if (summary instanceof TextView) {
            TextView view = (TextView) summary;
            text(view, FONT_TEXT, TYPE_BODY_MEDIUM, secondary(context), 20);
        }
        View toggle = row.findViewById(android.R.id.switch_widget);
        if (toggle instanceof Switch) Expressive.styleSwitch((Switch) toggle);
        // The space Android keeps for an icon. Submenu rows have none.
        View iconFrame = row.findViewById(android.R.id.icon_frame);
        if (iconFrame == null) {
            int id = context.getResources().getIdentifier("icon_frame", "id", "android");
            if (id != 0) iconFrame = row.findViewById(id);
        }
        View icon = row.findViewById(android.R.id.icon);
        if (iconFrame != null && (icon == null || icon.getVisibility() != View.VISIBLE)) {
            iconFrame.setVisibility(View.GONE);
        }
    }

    /**
     * Styles a section heading ("Map display", "Sound & voice"): a small label in the primary color above its group.
     */
    static void styleHeading(View view) {
        Context context = view.getContext();
        TextView title = view instanceof TextView ? (TextView) view : view.findViewById(android.R.id.title);
        if (title == null) return;
        text(title, FONT_TEXT_MEDIUM, TYPE_LABEL_LARGE, heading(context), 20);
        title.setAllCaps(false);
        int padding = MorpheSettingsActivity.dp(context, Expressive.MARGIN_DP + 16);
        view.setBackground(null);
        view.setPaddingRelative(padding, MorpheSettingsActivity.dp(context, 24), padding,
                MorpheSettingsActivity.dp(context, 8));
    }

    // ---- Dialogs ----------------------------------------------------------------------------------------------

    /**
     * A dialog builder whose dialog is shown in the Expressive style: a 28dp rounded container, Google Sans, buttons
     * in the primary color.
     */
    static final class DialogBuilder extends AlertDialog.Builder {
        DialogBuilder(Context context) {
            super(context);
        }

        DialogBuilder(Context context, int theme) {
            super(context, theme);
        }

        @Override
        public AlertDialog show() {
            AlertDialog dialog = create();
            dialog.setOnShowListener(d -> style(dialog));
            dialog.show();
            return dialog;
        }
    }

    static void style(AlertDialog dialog) {
        Context context = dialog.getContext();
        if (dialog.getWindow() != null) {
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(colorSurfaceContainerHigh(context));
            shape.setCornerRadius(MorpheSettingsActivity.dp(context, 28));
            dialog.getWindow().setBackgroundDrawable(new InsetDrawable(shape, MorpheSettingsActivity.dp(context, 8)));
        }
        int titleId = context.getResources().getIdentifier("alertTitle", "id", "android");
        View title = titleId == 0 ? null : dialog.findViewById(titleId);
        if (title instanceof TextView) {
            text((TextView) title, FONT_BRAND, TYPE_HEADLINE_SMALL, colorOnSurface(context));
        }
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) text(message, FONT_TEXT, TYPE_BODY_MEDIUM, colorOnSurfaceVariant(context));
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button button = dialog.getButton(which);
            if (button == null) continue;
            button.setAllCaps(false);
            text(button, FONT_TEXT_MEDIUM, TYPE_LABEL_LARGE, colorPrimary(context));
        }
        if (dialog.getListView() != null) dialog.getListView().setSelector(new ColorDrawable(Color.TRANSPARENT));
    }
}
