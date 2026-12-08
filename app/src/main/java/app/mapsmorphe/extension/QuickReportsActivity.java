package app.mapsmorphe.extension;

import android.app.Activity;
import android.os.Bundle;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The row "Quick report buttons" of Maps' Navigation settings opens this: a dialog with a tick for each report type
 * that gets a button of its own, over whatever is behind it. It takes the look of the page it was opened from, which
 * can be dark while the phone is light (Maps shows the Navigation settings in navigation's color scheme).
 */
public final class QuickReportsActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Boolean page = MapsSettingsStyle.lastPageDark;
        boolean dark = page != null ? page : SettingsStyle.isDark(this);
        int theme = getResources().getIdentifier(dark ? "MorpheMapsDialogHostDark" : "MorpheMapsDialogHostLight",
                "style", getPackageName());
        if (theme != 0) setTheme(theme);
        super.onCreate(savedInstanceState);
        MorpheSettings.setContext(getApplicationContext());

        List<String[]> choices = MapReports.quickChoices();
        Set<String> chosen = MorpheSettings.quickReportTypes();
        CharSequence[] labels = new CharSequence[choices.size()];
        boolean[] checked = new boolean[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            labels[i] = MapReports.quickLabel(this, choices.get(i)[0]);
            checked[i] = chosen.contains(choices.get(i)[0]);
        }
        // The dialog is styled when it shows, a moment after show() returns: the page's look is kept until it is gone.
        SettingsStyle.darkOverride = dark;
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Quick report buttons")
                .setMultiChoiceItems(labels, checked, (dialog, which, on) -> checked[which] = on)
                .setPositiveButton("OK", (dialog, which) -> {
                    Set<String> picked = new HashSet<>();
                    for (int i = 0; i < choices.size(); i++) if (checked[i]) picked.add(choices.get(i)[0]);
                    MorpheSettings.preferences(this).edit().putStringSet(MorpheSettings.QUICK_REPORTS, picked).apply();
                })
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(dialog -> {
                    SettingsStyle.darkOverride = null;
                    finish();
                })
                .show();
    }

    @Override
    protected void onDestroy() {
        SettingsStyle.darkOverride = null;
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }
}
