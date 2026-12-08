package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Edits the badges under the search box: each one is a chip that a tap shows or hides. A plus chip adds a place of
 * your own, which a long press changes or removes. Opened by the Edit badge at the end of the row, and from the
 * Morphe settings.
 */
@SuppressWarnings("unused")
public final class BadgeEditorActivity extends Activity {
    private static final String STATE_SCROLL = "morphe_scroll";

    /**
     * The categories of Maps' More categories page: each group's name, then its categories, as Maps labels their
     * badges. Listed so they can be turned off before Maps shows them.
     */
    private static final String[][] CATEGORIES = {
            {"Food & Drink", "Restaurants", "Bars", "Coffee", "Brunch", "Dessert", "Takeout", "Delivery"},
            {"Things to do", "Parks", "Gyms", "Art", "Attractions", "Nightlife", "Live music", "Movies",
                    "Museums", "Libraries"},
            {"Shopping", "Groceries", "Beauty supplies", "Shopping centers", "Electronics", "Car dealers",
                    "Home & garden", "Apparel", "Sporting goods", "Convenience stores"},
            {"Services", "Hotels", "ATMs", "Beauty salons", "Car rental", "Car repair", "Car wash", "Dry cleaning",
                    "Charging stations", "Gas", "Hospitals & clinics", "Mail & shipping", "Parking", "Pharmacies"},
    };

    /** One badge: the name on its chip, and the setting that shows it. */
    private static final class Badge {
        final String name;
        final String key;
        /** The place the user added, or null for one of Maps' badges. */
        SavedPlaces.Place place;

        Badge(String name, String key) {
            this.name = name;
            this.key = key;
        }

        Badge(SavedPlaces.Place place) {
            this(place.name, place.showKey());
            this.place = place;
        }

        Badge(String name) {
            this(name, MorpheSettings.SHOW_BADGE_PREFIX + name);
        }
    }

    private SharedPreferences preferences;
    private ScrollView scroll;
    private LinearLayout content;
    private TextView count;
    /** Bring the chips and headings up to date with the settings. */
    private final List<Runnable> updates = new ArrayList<>();
    private final List<Badge> badges = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(MorpheSettingsActivity.themeFor(this));
        super.onCreate(savedInstanceState);
        MorpheSettings.setContext(getApplicationContext());
        setTitle("Search badges");
        preferences = MorpheSettings.preferences(this);

        setContentView(createLayout());
        fill();

        if (savedInstanceState != null) {
            int y = savedInstanceState.getInt(STATE_SCROLL);
            scroll.post(() -> scroll.scrollTo(0, y));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_SCROLL, scroll.getScrollY());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // A place may have been added, changed or removed.
        fill();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // The map is about to be seen again: have it show the badges as they are now.
        SearchBadges.refresh();
    }

    private View createLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // The same header as the Morphe settings.
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(15), 0, 0);

        ImageButton back = headerButton("arrow_back", "Navigate up", v -> finish());
        back.setPaddingRelative(dp(4), 0, 0, 0);
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(dp(44), dp(48));
        backParams.setMarginStart(dp(8));
        header.addView(back, backParams);

        TextView title = new TextView(this);
        SettingsStyle.text(title, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_TITLE_LARGE, SettingsStyle.primary(this));
        title.setSingleLine(true);
        title.setText("Search badges");
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        ImageButton reset = headerButton("restart_alt", "Reset to default", v -> confirmReset());
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        resetParams.setMarginEnd(dp(4));
        header.addView(reset, resetParams);
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(24));

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Apps are edge-to-edge on Android 15+: keep everything clear of the system bars.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return root;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        return root;
    }

    /**
     * Adds the sections, again when places may have changed.
     */
    private void fill() {
        content.removeAllViews();
        updates.clear();
        badges.clear();

        TextView help = new TextView(this);
        SettingsStyle.text(help, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM, SettingsStyle.secondary(this), 21);
        help.setText("Tap a badge to show or hide it under the search box.");
        content.addView(help);

        count = new TextView(this);
        SettingsStyle.text(count, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_BODY_MEDIUM, SettingsStyle.primary(this), 21);
        count.setPadding(0, dp(4), 0, 0);
        content.addView(count);

        FlowLayout yours = addSection(content, "Your badges", yourBadges());
        yours.addView(addChip());
        TextView more = new TextView(this);
        SettingsStyle.text(more, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_SMALL, SettingsStyle.secondary(this), 19);
        more.setText("Tap + to add a place: its badge opens directions to it. Touch and hold a place you added to "
                + "change or remove it. Badges such as Work or More appear here once Maps has shown them.");
        more.setPadding(0, dp(4), 0, 0);
        content.addView(more);

        for (String[] group : CATEGORIES) {
            List<Badge> section = new ArrayList<>();
            for (int i = 1; i < group.length; i++) section.add(new Badge(group[i]));
            addSection(content, group[0], section);
        }
        update();
    }

    /**
     * @return Ask Maps, the badges Maps has shown that aren't categories, then the places the user added.
     */
    private List<Badge> yourBadges() {
        Set<String> others = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String seen : MorpheSettings.seenBadges(this)) {
            // Earlier versions saved the whole label.
            String name = SearchBadges.name(seen);
            if (!name.isEmpty() && !isCategory(name)) others.add(name);
        }

        List<Badge> yours = new ArrayList<>();
        yours.add(new Badge("Ask Maps", MorpheSettings.SHOW_ASK_MAPS_BADGE));
        for (String name : others) yours.add(new Badge(name));
        for (SavedPlaces.Place place : SavedPlaces.load(this)) yours.add(new Badge(place));
        return yours;
    }

    private static boolean isCategory(String name) {
        for (String[] group : CATEGORIES) {
            for (String category : Arrays.asList(group).subList(1, group.length)) {
                if (category.equalsIgnoreCase(name)) return true;
            }
        }
        return false;
    }

    /**
     * A heading with a button that shows or hides the whole section, then the section's chips.
     */
    private FlowLayout addSection(LinearLayout content, String name, List<Badge> section) {
        badges.addAll(section);

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(0, dp(16), 0, dp(4));

        TextView title = new TextView(this);
        SettingsStyle.text(title, SettingsStyle.FONT_BRAND_MEDIUM, SettingsStyle.TYPE_TITLE_MEDIUM, SettingsStyle.heading(this));
        title.setText(name);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView all = new TextView(this);
        SettingsStyle.text(all, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE, MorpheSettingsActivity.accentColor(this));
        all.setGravity(Gravity.CENTER);
        all.setMinHeight(dp(40));
        all.setPadding(dp(12), 0, dp(12), 0);
        all.setBackground(ripple(rounded(0, 0, 0), 20));
        all.setOnClickListener(v -> {
            boolean show = !allShown(section);
            SharedPreferences.Editor editor = preferences.edit();
            for (Badge badge : section) editor.putBoolean(badge.key, show);
            editor.apply();
            update();
        });
        heading.addView(all);
        content.addView(heading);
        updates.add(() -> {
            boolean shown = allShown(section);
            all.setText(shown ? "Hide all" : "Show all");
            all.setContentDescription((shown ? "Hide all " : "Show all ") + name);
        });

        FlowLayout chips = new FlowLayout(this, dp(8));
        for (Badge badge : section) chips.addView(chip(badge));
        content.addView(chips);
        return chips;
    }

    /**
     * Filled with a check mark when the badge is shown, outlined when it is hidden.
     */
    private View chip(Badge badge) {
        boolean night = SettingsStyle.isDark(this);
        int shownFill = night ? 0xFF004A77 : 0xFFC2E7FF;
        int shownText = night ? 0xFFC2E7FF : 0xFF001D35;
        int outline = night ? 0xFF5F6368 : 0xFFC4C7C5;
        int hiddenText = SettingsStyle.colorOnSurfaceVariant(this);

        TextView chip = new TextView(this) {
            @Override
            public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setClassName("android.widget.CheckBox");
                info.setCheckable(true);
                info.setChecked(isSelected());
            }
        };
        SettingsStyle.text(chip, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE, hiddenText);
        chip.setText(badge.name);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(40));
        chip.setCompoundDrawablePadding(dp(8));
        chip.setOnClickListener(v -> {
            preferences.edit().putBoolean(badge.key, !shown(badge)).apply();
            update();
        });
        if (badge.place != null) {
            chip.setOnLongClickListener(v -> {
                startActivity(PlaceEditorActivity.intent(this, badge.place.id));
                return true;
            });
        }

        updates.add(() -> {
            boolean shown = shown(badge);
            chip.setSelected(shown);
            chip.setTextColor(shown ? shownText : hiddenText);
            chip.setBackground(ripple(shown ? rounded(shownFill, 0, 0) : rounded(0, dp(1), outline), 20));
            Drawable check = shown ? SettingsStyle.icon(this, "check", shownText) : null;
            if (check != null) check.setBounds(0, 0, dp(18), dp(18));
            chip.setCompoundDrawablesRelative(check, null, null, null);
            // The same width with and without the check mark: without it, its room is split between both sides.
            int sides = dp(12) + dp(18) + dp(8) + dp(16);
            int start = check == null ? sides / 2 : dp(12);
            int end = check == null ? sides - sides / 2 : dp(16);
            chip.setPaddingRelative(start, dp(8), end, dp(8));
        });
        return chip;
    }

    /**
     * The plus chip after your badges.
     */
    private View addChip() {
        int accent = MorpheSettingsActivity.accentColor(this);
        TextView chip = new TextView(this);
        SettingsStyle.text(chip, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE, accent);
        chip.setText("Add place");
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(40));
        chip.setCompoundDrawablePadding(dp(8));
        Drawable plus = SettingsStyle.icon(this, "add", accent);
        if (plus != null) plus.setBounds(0, 0, dp(18), dp(18));
        chip.setCompoundDrawablesRelative(plus, null, null, null);
        chip.setPaddingRelative(dp(12), dp(8), dp(16), dp(8));
        chip.setBackground(ripple(rounded(0, dp(1), accent), 20));
        chip.setOnClickListener(v -> startActivity(PlaceEditorActivity.intent(this, null)));
        return chip;
    }

    private boolean shown(Badge badge) {
        return preferences.getBoolean(badge.key, MorpheSettings.defaultValue(badge.key));
    }

    private boolean allShown(List<Badge> section) {
        for (Badge badge : section) {
            if (!shown(badge)) return false;
        }
        return true;
    }

    private void update() {
        for (Runnable update : updates) update.run();
        int shown = 0;
        for (Badge badge : badges) {
            if (shown(badge)) shown++;
        }
        count.setText(shown + " of " + badges.size() + " shown");
    }

    private void confirmReset() {
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Reset badges?")
                .setMessage("Badges are shown and hidden as they were at first. Places you added are kept.")
                .setPositiveButton("Reset", (dialog, which) -> {
                    SharedPreferences.Editor editor = preferences.edit();
                    for (Badge badge : badges) editor.remove(badge.key);
                    editor.apply();
                    update();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private ImageButton headerButton(String iconName, String description, View.OnClickListener onClick) {
        ImageButton button = new ImageButton(this);
        button.setImageDrawable(SettingsStyle.icon(this, iconName, SettingsStyle.colorOnSurfaceVariant(this)));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setContentDescription(description);
        button.setPadding(0, 0, 0, 0);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        } else {
            button.setBackground(null);
        }
        button.setOnClickListener(onClick);
        return button;
    }

    private GradientDrawable rounded(int fill, int strokeWidth, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(20));
        if (strokeWidth > 0) drawable.setStroke(strokeWidth, strokeColor);
        return drawable;
    }

    private RippleDrawable ripple(Drawable content, int radius) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(radius));
        int color = SettingsStyle.isDark(this) ? 0x33FFFFFF : 0x1F000000;
        return new RippleDrawable(ColorStateList.valueOf(color), content, mask);
    }

    private int dp(int dp) {
        return MorpheSettingsActivity.dp(this, dp);
    }
}

/**
 * Lays its views in rows, starting a new row when the next view doesn't fit.
 */
final class FlowLayout extends ViewGroup {
    private final int gap;

    FlowLayout(Context context, int gap) {
        super(context);
        this.gap = gap;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int x = 0;
        int y = 0;
        int rowHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            // At most as wide as this layout, so a long name wraps.
            child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            if (x > 0 && x + child.getMeasuredWidth() > width) {
                x = 0;
                y += rowHeight + gap;
                rowHeight = 0;
            }
            x += child.getMeasuredWidth() + gap;
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
        }
        setMeasuredDimension(width, y + rowHeight);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int width = right - left;
        int x = 0;
        int y = 0;
        int rowHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            int childWidth = child.getMeasuredWidth();
            if (x > 0 && x + childWidth > width) {
                x = 0;
                y += rowHeight + gap;
                rowHeight = 0;
            }
            int start = rtl ? width - x - childWidth : x;
            child.layout(start, y, start + childWidth, y + child.getMeasuredHeight());
            x += childWidth + gap;
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
        }
    }
}
