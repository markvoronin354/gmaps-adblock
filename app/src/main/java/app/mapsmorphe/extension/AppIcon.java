package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The launcher icon. The App icon patch adds one activity alias of MapsActivity per icon, and the one that is
 * enabled is the icon the launcher shows. The choice is only that: which alias is enabled.
 */
final class AppIcon {
    private static final String ALIAS = "app.mapsmorphe.AppIcon.";
    private static final String DEFAULT_CHOICE = "classic_light";
    private static final String[] STYLES = {"classic", "default", "morphe"};
    private static final String[] STYLE_LABELS = {"Classic", "Default", "Morphe"};
    private static final String[] MODES = {"light", "dark"};
    private static final String[] MODE_LABELS = {"Light", "Dark"};

    /** The drawable {@link #searchPin} found, or -1 before it looked. Changing the icon restarts Maps. */
    private static int searchPin = -1;

    private AppIcon() {
    }

    /**
     * @return The drawable of the chosen icon's pin for the search bar, or 0 to keep Maps' own: the default style,
     * or a build without App icon. Looked up once, as the search bar asks before every frame.
     */
    static int searchPin(Context context) {
        if (searchPin < 0) {
            ActivityInfo info = info(context, current(context));
            searchPin = info == null || info.metaData == null ? 0 : info.metaData.getInt("morphe_search_pin");
        }
        return searchPin;
    }

    /** @return Whether this build was patched with App icon. */
    static boolean patched(Context context) {
        return info(context, DEFAULT_CHOICE) != null;
    }

    static String summary(Context context) {
        if (!patched(context)) return "Not in this build";
        String current = current(context);
        for (int mode = 0; mode < MODES.length; mode++) {
            for (int style = 0; style < STYLES.length; style++) {
                if (current.equals(STYLES[style] + "_" + MODES[mode])) {
                    return STYLE_LABELS[style] + ", " + MODE_LABELS[mode].toLowerCase(java.util.Locale.ROOT);
                }
            }
        }
        return "";
    }

    /** A row of icons for light and one for dark. */
    static void choose(Activity activity) {
        String current = current(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 16), dp(activity, 8), dp(activity, 16), 0);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        AlertDialog dialog = new SettingsStyle.DialogBuilder(activity)
                .setTitle("App icon")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .create();

        for (int mode = 0; mode < MODES.length; mode++) {
            TextView heading = new TextView(activity);
            heading.setText(MODE_LABELS[mode]);
            SettingsStyle.text(heading, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_TITLE_SMALL,
                    SettingsStyle.colorPrimary(activity));
            heading.setPadding(dp(activity, 8), dp(activity, 8), 0, dp(activity, 4));
            content.addView(heading);

            LinearLayout row = new LinearLayout(activity);
            for (int style = 0; style < STYLES.length; style++) {
                String choice = STYLES[style] + "_" + MODES[mode];
                View cell = cell(activity, choice, STYLE_LABELS[style], choice.equals(current));
                cell.setContentDescription(STYLE_LABELS[style] + ", " + MODE_LABELS[mode]);
                cell.setOnClickListener(v -> {
                    dialog.dismiss();
                    if (!choice.equals(current)) confirm(activity, choice);
                });
                row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            content.addView(row);
        }

        dialog.setOnShowListener(d -> SettingsStyle.style(dialog));
        dialog.show();
    }

    private static View cell(Context context, String choice, String label, boolean selected) {
        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(0, dp(context, 10), 0, dp(context, 8));
        if (selected) {
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(dp(context, 16));
            ring.setStroke(dp(context, 2), SettingsStyle.colorPrimary(context));
            cell.setBackground(ring);
            cell.setSelected(true);
        }

        ImageView icon = new ImageView(context);
        ActivityInfo info = info(context, choice);
        if (info != null) icon.setImageDrawable(info.loadIcon(context.getPackageManager()));
        cell.addView(icon, new LinearLayout.LayoutParams(dp(context, 56), dp(context, 56)));

        TextView name = new TextView(context);
        name.setText(label);
        SettingsStyle.text(name, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_SMALL,
                SettingsStyle.colorOnSurface(context));
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(context, 6), 0, 0);
        cell.addView(name);
        return cell;
    }

    /**
     * Asks before changing: Android closes the screens opened from the icon that is turned off, so Maps has to be
     * opened again.
     */
    private static void confirm(Activity activity, String choice) {
        new SettingsStyle.DialogBuilder(activity)
                .setTitle("Restart required")
                .setMessage("Maps restarts to change its icon")
                .setPositiveButton("Restart", (dialog, which) -> {
                    if (apply(activity, choice)) restart(activity);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * Opens Maps again in a new task. The old one is removed first: it remembers the icon it was opened from, and
     * Android removes it about a second after that icon is turned off, with whatever has been reopened inside it.
     */
    private static void restart(Activity activity) {
        ActivityManager manager = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.AppTask task : manager.getAppTasks()) task.finishAndRemoveTask();
        MorpheSettingsActivity.restartApp(activity);
    }

    private static boolean apply(Activity activity, String choice) {
        PackageManager manager = activity.getPackageManager();
        try {
            // The new one first, so there is never a moment without a launcher entry.
            manager.setComponentEnabledSetting(component(activity, choice),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
            for (String style : STYLES) {
                for (String mode : MODES) {
                    String other = style + "_" + mode;
                    if (other.equals(choice)) continue;
                    manager.setComponentEnabledSetting(component(activity, other),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
                }
            }
            // The screen Maps opens with follows the icon.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityInfo info = info(activity, choice);
                int theme = info == null || info.metaData == null ? 0 : info.metaData.getInt("morphe_splash");
                if (theme != 0) activity.getSplashScreen().setSplashScreenTheme(theme);
            }
            return true;
        } catch (RuntimeException e) {
            Log.w("MorpheMaps", "Could not change the app icon", e);
            Toast.makeText(activity, "Could not change the app icon", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private static String current(Context context) {
        PackageManager manager = context.getPackageManager();
        for (String style : STYLES) {
            for (String mode : MODES) {
                String choice = style + "_" + mode;
                if (info(context, choice) != null && manager.getComponentEnabledSetting(component(context, choice))
                        == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    return choice;
                }
            }
        }
        return DEFAULT_CHOICE;
    }

    private static ComponentName component(Context context, String choice) {
        return new ComponentName(context.getPackageName(), ALIAS + choice);
    }

    /** The alias of [choice], enabled or not; null when the build has none. */
    private static ActivityInfo info(Context context, String choice) {
        try {
            return context.getPackageManager().getActivityInfo(component(context, choice),
                    PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.GET_META_DATA);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static int dp(Context context, int value) {
        return MorpheSettingsActivity.dp(context, value);
    }
}
