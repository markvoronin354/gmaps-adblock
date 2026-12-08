package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Import and export of the settings, as in the other Morphe apps: a dialog with the settings as text, which can be
 * copied, saved to a file, or replaced by pasting or loading a file, and applied with Save.
 * <p>
 * The text is the settings as JSON without the outer braces, one {@code "key": value,} per line, in the same layout
 * the other Morphe apps use. Only what differs from the default is listed, and what an import leaves out goes back to
 * its default. The search bar's own image, the badges Maps has shown, and the theme last copied from Maps are not
 * settings: they stay as they are.
 */
final class SettingsBackup {
    private static final String TAG = "MapsMorphe";
    private static final int REQUEST_EXPORT = 7002;
    private static final int REQUEST_IMPORT = 7003;
    /** Settings files are small. Anything bigger is not one. */
    private static final int MAX_IMPORT_BYTES = 1024 * 1024;

    /** The whole numbers that are saved, as the rest are switches. */
    private static final Set<String> NUMBER_KEYS = new HashSet<>(Arrays.asList(
            MorpheSettings.POWER_SAVING_IDLE_SECONDS,
            MorpheSettings.POWER_SAVING_WAKE_SECONDS,
            MorpheSettings.POWER_SAVING_FRAME_RATE,
            MorpheSettings.SPEEDING_CHIME,
            MorpheSettings.CAMERA_DOWNLOAD_AREA,
            MorpheSettings.WAZE_ALERT_TYPES,
            ProxySettings.KEY_PORT));

    /** The text field of the dialog on screen, and what is waiting for the file picker. */
    private static EditText field;
    private static Dialog dialog;
    private static String pendingExport;

    private SettingsBackup() {
    }

    // region Text

    /**
     * @return The settings that are not at their default, or an empty string when there are none.
     */
    static String export(Context context) {
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences == null) return "";
        try {
            Map<String, ?> all = preferences.getAll();
            JSONObject json = new JSONObject();
            List<String> keys = new ArrayList<>(all.keySet());
            Collections.sort(keys);
            for (String key : keys) {
                Object value = all.get(key);
                if (!isSetting(key, value)) continue;
                if (value instanceof Boolean) {
                    if ((Boolean) value != MorpheSettings.defaultValue(key)) json.put(key, value);
                } else if (value instanceof Integer) {
                    if ((Integer) value != MorpheSettings.intDefault(key)) json.put(key, value);
                } else if (!"[]".equals(value) && !"".equals(value)) {
                    json.put(key, value);
                }
            }
            if (json.length() == 0) return "";
            String text = json.toString(0);
            // Without the braces there is less to miss when copying.
            if (text.startsWith("{") && text.endsWith("}")) text = text.substring(1, text.length() - 1);
            return text.replaceAll("^\\n+", "").replaceAll("\\n+$", "") + ",";
        } catch (JSONException e) {
            Log.e(TAG, "Settings export: failed", e);
            return "";
        }
    }

    /**
     * Applies the settings in the text, and puts the ones it leaves out back to their default.
     *
     * @return How many settings the text had, or -1 if it could not be read. Nothing changes then.
     */
    static int importText(Context context, String text) {
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences == null) return -1;
        try {
            String source = text.trim();
            if (source.endsWith(",")) source = source.substring(0, source.length() - 1);
            if (!source.trim().startsWith("{")) source = "{\n" + source + "\n}";
            JSONObject json = new JSONObject(source);

            // Read everything before changing anything, so a mistake in the text changes nothing.
            Map<String, Object> values = new HashMap<>();
            for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object value = json.get(key);
                if (value instanceof Number && NUMBER_KEYS.contains(key)) {
                    double number = ((Number) value).doubleValue();
                    if (number != Math.rint(number) || Math.abs(number) > Integer.MAX_VALUE) {
                        throw new JSONException("\"" + key + "\" is not a whole number");
                    }
                    value = (int) number;
                }
                if (!isSetting(key, value)) continue; // Not one of the settings: left out.
                if (SavedPlaces.PLACES.equals(key) && !isPlaces((String) value)) {
                    throw new JSONException("\"" + key + "\" is not a list of places");
                }
                values.put(key, value);
            }

            SharedPreferences.Editor editor = preferences.edit();
            for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
                if (isSetting(entry.getKey(), entry.getValue()) && !values.containsKey(entry.getKey())) {
                    editor.remove(entry.getKey());
                }
            }
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Boolean) editor.putBoolean(entry.getKey(), (Boolean) value);
                else if (value instanceof Integer) editor.putInt(entry.getKey(), (Integer) value);
                else editor.putString(entry.getKey(), (String) value);
            }
            editor.apply();
            return values.size();
        } catch (JSONException e) {
            Log.i(TAG, "Settings import: could not read the text", e);
            Toast.makeText(context, "Import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return -1;
        }
    }

    /**
     * @return Whether the key and value are one of the settings: a switch, one of the numbers, the saved places, or the media apps chosen for navigation.
     * Everything else in the preferences is not, such as the image's number and what Maps has shown.
     */
    private static boolean isSetting(String key, Object value) {
        if (value instanceof Boolean) {
            // The one switch kept for an older version only carries its value over.
            return key.startsWith("morphe_") && !"morphe_power_saving_speed_limit".equals(key);
        }
        if (value instanceof Integer) return NUMBER_KEYS.contains(key);
        return value instanceof String
                && (SavedPlaces.PLACES.equals(key) || MediaApps.KEY_ROW.equals(key) || LocationSource.KEY.equals(key)
                || ProxySettings.KEY_HOST.equals(key));
    }

    private static boolean isPlaces(String text) {
        try {
            new JSONArray(text);
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    // endregion

    // region Dialog

    /**
     * The Import / Export dialog: the settings as text, with buttons to save them to a file, load a file, copy them,
     * and apply the text.
     */
    static void show(MorpheSettingsActivity activity) {
        if (dialog != null && dialog.isShowing()) return;
        field = new EditText(activity);
        field.setText(export(activity));
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setSingleLine(false);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setVerticalScrollBarEnabled(true);
        field.setAutofillHints((String) null);
        field.setMaxHeight(Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.42f));
        field.setMinHeight(dp(activity, 120));
        field.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        SettingsStyle.text(field, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM,
                SettingsStyle.colorOnSurface(activity));
        field.setBackground(rounded(SettingsStyle.colorSurfaceContainerHighest(activity), 16, activity));

        TextView title = new TextView(activity);
        title.setText("Import / Export");
        title.setGravity(Gravity.CENTER);
        SettingsStyle.text(title, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_HEADLINE_SMALL,
                SettingsStyle.colorOnSurface(activity));

        TextView note = new TextView(activity);
        note.setText("Only settings that are not at their default are listed. Tap Save to apply the text above: "
                + "settings it leaves out go back to their default.");
        SettingsStyle.text(note, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_SMALL,
                SettingsStyle.colorOnSurfaceVariant(activity));

        Button exportFile = button(activity, "Export to file", false, () -> exportToFile(activity));
        Button importFile = button(activity, "Import from file", false, () -> importFromFile(activity));
        Button copy = button(activity, "Copy", false, () -> {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Morphe settings", field.getText().toString()));
                Toast.makeText(activity, "Copied", Toast.LENGTH_SHORT).show();
            }
        });
        Button cancel = button(activity, "Cancel", false, () -> dialog.dismiss());
        Button save = button(activity, "Save", true, () -> {
            int count = importText(activity, field.getText().toString());
            if (count < 0) return;
            dialog.dismiss();
            Toast.makeText(activity, count == 0 ? "Settings reset to default" : "Imported " + count + " settings",
                    Toast.LENGTH_LONG).show();
        });

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(activity, 24), dp(activity, 24), dp(activity, 24), dp(activity, 20));
        content.addView(title, matchWidth(activity, 0, 0, 0, 16));
        content.addView(field, matchWidth(activity, 0, 0, 0, 8));
        content.addView(note, matchWidth(activity, 4, 0, 4, 16));
        content.addView(row(activity, exportFile, importFile), matchWidth(activity, 0, 0, 0, 8));
        content.addView(row(activity, copy, cancel, save), matchWidth(activity, 0, 0, 0, 0));

        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setOnDismissListener(d -> {
            field = null;
            dialog = null;
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new InsetDrawable(
                    rounded(SettingsStyle.colorSurfaceContainerHigh(activity), 28, activity), dp(activity, 8)));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private static int dp(Context context, int dp) {
        return MorpheSettingsActivity.dp(context, dp);
    }

    private static GradientDrawable rounded(int color, int radiusDp, Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radiusDp));
        return shape;
    }

    private static LinearLayout.LayoutParams matchWidth(Context context, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom));
        return params;
    }

    /** Buttons of equal width side by side. */
    private static LinearLayout row(Context context, Button... buttons) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < buttons.length; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(context, 48), 1);
            if (i > 0) params.setMarginStart(dp(context, 8));
            row.addView(buttons[i], params);
        }
        return row;
    }

    /** A rounded button, filled with the main color when it is the one that applies the text. */
    private static Button button(Context context, String label, boolean filled, Runnable onClick) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setStateListAnimator(null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(context, 8), 0, dp(context, 8), 0);
        SettingsStyle.text(button, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE,
                filled ? SettingsStyle.colorOnPrimary(context) : SettingsStyle.colorOnSurface(context));
        button.setBackground(rounded(filled ? SettingsStyle.colorPrimary(context)
                : SettingsStyle.colorSurfaceContainerHighest(context), 24, context));
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    // endregion

    // region Files

    private static void exportToFile(Activity activity) {
        pendingExport = field == null ? "" : field.getText().toString();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "Maps_Morphe_Settings_"
                        + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".txt");
        try {
            activity.startActivityForResult(intent, REQUEST_EXPORT);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No app can save a file", Toast.LENGTH_SHORT).show();
        }
    }

    private static void importFromFile(Activity activity) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            activity.startActivityForResult(intent, REQUEST_IMPORT);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No app can pick a file", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * @return Whether the result was one of the file pickers' here.
     */
    static boolean onActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_EXPORT && requestCode != REQUEST_IMPORT) return false;
        Uri uri = resultCode == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) {
            pendingExport = null;
            return true;
        }
        if (requestCode == REQUEST_EXPORT) {
            boolean saved = false;
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri, "rwt")) {
                if (out != null && pendingExport != null) {
                    out.write(pendingExport.getBytes(StandardCharsets.UTF_8));
                    saved = true;
                }
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Settings export: could not write the file", e);
            }
            pendingExport = null;
            Toast.makeText(activity, saved ? "Settings exported successfully" : "Failed to export settings",
                    Toast.LENGTH_LONG).show();
        } else {
            String text = null;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in != null) text = read(in);
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Settings import: could not read the file", e);
            }
            if (text == null) {
                Toast.makeText(activity, "Failed to import settings", Toast.LENGTH_LONG).show();
            } else if (field != null) {
                // Like the other Morphe apps: the text goes into the dialog, and Save applies it.
                field.setText(text);
                Toast.makeText(activity, "Settings imported successfully, tap Save to apply", Toast.LENGTH_LONG).show();
            } else if (importText(activity, text) >= 0) {
                Toast.makeText(activity, "Settings imported", Toast.LENGTH_LONG).show();
            }
        }
        return true;
    }

    /** @return The text, or null if the file is too big to be a settings file. */
    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (bytes.size() + count > MAX_IMPORT_BYTES) return null;
            bytes.write(buffer, 0, count);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    // endregion
}
