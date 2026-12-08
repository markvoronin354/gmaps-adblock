package app.mapsmorphe.extension;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Adds or changes a place with its own badge: its name, its icon and where it is. The "where" is picked from a second
 * page, which searches the places saved in Maps and the contacts' addresses, and also takes a typed address.
 */
@SuppressWarnings("unused")
public final class PlaceEditorActivity extends Activity {
    private static final String EXTRA_ID = "id";
    private static final int CONTACTS_REQUEST = 1;
    private static final String ALL = "All";

    private static final String STATE_NAME = "name";
    private static final String STATE_ICON = "icon";
    private static final String STATE_TITLE = "title";
    private static final String STATE_DESTINATION = "destination";
    private static final String STATE_ICON_CHOSEN = "iconChosen";
    private static final String STATE_AUTO_NAME = "autoName";
    private static final String STATE_PICKING = "picking";
    private static final String STATE_QUERY = "query";
    private static final String STATE_GROUP = "group";

    /** The place being changed, or null for a new one. */
    private SavedPlaces.Place original;

    private String icon = "pin";
    /** The picked place's name, or "". */
    private String pickedTitle = "";
    private String destination = "";
    /** Whether the user chose the icon, which picking another place then keeps. */
    private boolean iconChosen;
    /** The name filled in from the picked place, replaced by the next one unless the user changed it. */
    private String autoName = "";

    private boolean picking;
    private String group = ALL;
    private List<MapsPlaces.Choice> saved = new ArrayList<>();
    private List<MapsPlaces.Choice> contacts = new ArrayList<>();
    private boolean loaded;
    /** Whether Android no longer asks for the contacts permission. */
    private boolean contactsBlocked;

    private LinearLayout formHeader;
    private LinearLayout searchHeader;
    private View form;
    private View picker;
    private EditText nameField;
    private TextView saveButton;
    private FlowLayout icons;
    private TextView placeTitle;
    private TextView placeDetail;
    private EditText searchField;
    private LinearLayout groupChips;
    private final Results results = new Results();

    /**
     * @param id The place to change, or null to add one.
     */
    static Intent intent(Context context, String id) {
        return new Intent(context, PlaceEditorActivity.class).putExtra(EXTRA_ID, id);
    }

    @Override
    protected void onCreate(Bundle saved) {
        setTheme(MorpheSettingsActivity.themeFor(this));
        super.onCreate(saved);
        MorpheSettings.setContext(getApplicationContext());

        String id = getIntent().getStringExtra(EXTRA_ID);
        for (SavedPlaces.Place place : SavedPlaces.load(this)) {
            if (place.id.equals(id)) original = place;
        }
        setTitle(original == null ? "Add place" : "Edit place");
        String name = "";
        if (original != null) {
            name = original.name;
            icon = original.icon;
            destination = original.address;
            iconChosen = true;
        }
        String query = "";
        boolean startPicking = false;
        if (saved != null) {
            name = saved.getString(STATE_NAME, "");
            icon = saved.getString(STATE_ICON, "pin");
            pickedTitle = saved.getString(STATE_TITLE, "");
            destination = saved.getString(STATE_DESTINATION, "");
            iconChosen = saved.getBoolean(STATE_ICON_CHOSEN);
            autoName = saved.getString(STATE_AUTO_NAME, "");
            query = saved.getString(STATE_QUERY, "");
            group = saved.getString(STATE_GROUP, ALL);
            startPicking = saved.getBoolean(STATE_PICKING);
        }

        setContentView(createLayout());
        nameField.setText(name);
        searchField.setText(query);
        showPlace();
        showIcons();
        showPicker(startPicking);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(STATE_NAME, nameField.getText().toString());
        state.putString(STATE_ICON, icon);
        state.putString(STATE_TITLE, pickedTitle);
        state.putString(STATE_DESTINATION, destination);
        state.putBoolean(STATE_ICON_CHOSEN, iconChosen);
        state.putString(STATE_AUTO_NAME, autoName);
        state.putBoolean(STATE_PICKING, picking);
        state.putString(STATE_QUERY, searchField.getText().toString());
        state.putString(STATE_GROUP, group);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The contacts permission may have been changed in the app's settings.
        load();
    }

    @Override
    public void onBackPressed() {
        // Used before Android 13. Later versions call goBack() through the back callback.
        goBack();
    }

    private void goBack() {
        if (picking) showPicker(false);
        else finish();
    }

    /**
     * Reading the database and the contacts takes a moment.
     */
    private void load() {
        Context context = getApplicationContext();
        new Thread(() -> {
            List<MapsPlaces.Choice> places = MapsPlaces.saved(context);
            List<MapsPlaces.Choice> people = MapsPlaces.contacts(context);
            runOnUiThread(() -> {
                saved = places;
                contacts = people;
                loaded = true;
                showGroups();
                showResults();
            });
        }).start();
    }

    // ---- Layout -----------------------------------------------------------------------------------------------

    private View createLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        formHeader = header();
        TextView title = new TextView(this);
        SettingsStyle.text(title, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_TITLE_LARGE, SettingsStyle.primary(this));
        title.setSingleLine(true);
        title.setText(getTitle());
        formHeader.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        saveButton = textButton("Save", MorpheSettingsActivity.accentColor(this), v -> save());
        LinearLayout.LayoutParams saveParams =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
        saveParams.setMarginEnd(dp(8));
        formHeader.addView(saveButton, saveParams);
        root.addView(formHeader, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));

        searchHeader = header();
        searchField = new EditText(this);
        searchField.setBackground(null);
        SettingsStyle.text(searchField, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_LARGE, SettingsStyle.primary(this));
        searchField.setHintTextColor(SettingsStyle.secondary(this));
        searchField.setHint("Search or type an address");
        searchField.setSingleLine(true);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchField.setPadding(0, 0, 0, 0);
        searchField.setOnEditorActionListener((v, action, event) -> {
            hideKeyboard();
            return true;
        });
        ImageButton clear = headerButton("close", "Clear", v -> searchField.setText(""));
        clear.setVisibility(View.GONE);
        searchField.addTextChangedListener(afterChange(() -> {
            clear.setVisibility(searchField.length() > 0 ? View.VISIBLE : View.GONE);
            showResults();
        }));
        searchHeader.addView(searchField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        searchHeader.addView(clear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(searchHeader, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));

        form = createForm();
        root.addView(form, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        picker = createPicker();
        root.addView(picker, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Apps are edge-to-edge on Android 15+: keep everything clear of the system bars and the keyboard.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return root;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
            return WindowInsets.CONSUMED;
        });
        return root;
    }

    /** A back arrow like the Morphe settings', to which the rest of the header is added. */
    private LinearLayout header() {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(15), 0, 0);
        ImageButton back = headerButton("arrow_back", "Navigate up", v -> goBack());
        back.setPaddingRelative(dp(4), 0, 0, 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(44), dp(48));
        params.setMarginStart(dp(8));
        header.addView(back, params);
        return header;
    }

    private View createForm() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), 0, dp(16), dp(24));

        content.addView(heading("Name"));
        nameField = new EditText(this);
        SettingsStyle.text(nameField, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_LARGE, SettingsStyle.primary(this));
        nameField.setHintTextColor(SettingsStyle.secondary(this));
        nameField.setHint("Such as Gym or Mom's house");
        nameField.setSingleLine(true);
        nameField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        nameField.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        nameField.setBackground(outlined(12));
        nameField.setPadding(dp(16), dp(14), dp(16), dp(14));
        nameField.addTextChangedListener(afterChange(this::checkSave));
        content.addView(nameField, matchWidth());

        content.addView(heading("Place"));
        content.addView(createPlaceCard(), matchWidth());

        content.addView(heading("Icon"));
        icons = new FlowLayout(this, dp(8));
        content.addView(icons, matchWidth());

        if (original != null) {
            boolean night = SettingsStyle.isDark(this);
            TextView remove = textButton("Remove place", night ? 0xFFF2B8B5 : 0xFFB3261E, v -> {
                SavedPlaces.remove(this, original);
                finish();
            });
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
            params.topMargin = dp(24);
            content.addView(remove, params);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        return scroll;
    }

    /** Shows where the place is, and opens the picker. */
    private View createPlaceCard() {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(12), dp(12), dp(12));
        card.setMinimumHeight(dp(64));
        card.setBackground(ripple(outlined(12), 12));
        card.setOnClickListener(v -> showPicker(true));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        placeTitle = new TextView(this);
        SettingsStyle.text(placeTitle, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_LARGE, SettingsStyle.primary(this));
        texts.addView(placeTitle);
        placeDetail = new TextView(this);
        SettingsStyle.text(placeDetail, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM, SettingsStyle.secondary(this));
        texts.addView(placeDetail);
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        ImageView search = new ImageView(this);
        search.setImageDrawable(SettingsStyle.icon(this, "search", SettingsStyle.colorOnSurfaceVariant(this)));
        card.addView(search, new LinearLayout.LayoutParams(dp(24), dp(24)));
        return card;
    }

    private View createPicker() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        groupChips = new LinearLayout(this);
        groupChips.setPadding(dp(12), dp(4), dp(12), dp(8));
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(groupChips);
        page.addView(scroll, matchWidth());

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setAdapter(results);
        list.setOnItemClickListener((parent, view, position, id) -> results.rows.get(position).onTap.run());
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) hideKeyboard();
            }

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {
            }
        });
        page.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return page;
    }

    // ---- The form ---------------------------------------------------------------------------------------------

    private void showPlace() {
        if (destination.isEmpty()) {
            placeTitle.setText("Choose a place");
            placeDetail.setText("Saved places, contacts or an address");
        } else {
            boolean named = !pickedTitle.isEmpty() && !pickedTitle.equals(destination);
            placeTitle.setText(named ? pickedTitle : destination);
            placeDetail.setText(named ? destination : "Tap to change");
        }
        checkSave();
    }

    private void checkSave() {
        if (saveButton == null) return;
        boolean ready = nameField != null && !nameField.getText().toString().trim().isEmpty() && !destination.isEmpty();
        saveButton.setEnabled(ready);
    }

    private void showIcons() {
        boolean night = SettingsStyle.isDark(this);
        icons.removeAllViews();
        for (String name : SavedPlaces.ICONS) {
            boolean selected = name.equals(icon);
            ImageButton button = new ImageButton(this) {
                @Override
                public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(info);
                    info.setClassName("android.widget.RadioButton");
                    info.setCheckable(true);
                    info.setChecked(isSelected());
                }
            };
            int color = selected ? (night ? 0xFFC2E7FF : 0xFF001D35) : SettingsStyle.secondary(this);
            button.setImageDrawable(badgeIcon(name, color));
            button.setScaleType(ImageView.ScaleType.FIT_CENTER);
            // With the 18dp icon, a 48dp circle.
            button.setPadding(dp(15), dp(15), dp(15), dp(15));
            button.setContentDescription(name + " icon");
            button.setSelected(selected);
            GradientDrawable shape = SettingsStyle.circle(selected ? (night ? 0xFF004A77 : 0xFFC2E7FF) : 0);
            if (!selected) shape.setStroke(dp(1), outlineColor());
            button.setBackground(ripple(shape, 24));
            button.setOnClickListener(v -> {
                icon = name;
                iconChosen = true;
                showIcons();
            });
            icons.addView(button);
        }
    }

    /** The icon the badge will have, from the drawables the patch adds. */
    private Drawable badgeIcon(String name, int color) {
        return SettingsStyle.icon(this, "badge_" + name + "_light", color);
    }

    private void save() {
        String name = nameField.getText().toString().trim();
        if (name.isEmpty() || destination.isEmpty()) return;
        String id = original == null ? Long.toString(System.currentTimeMillis()) : original.id;
        SavedPlaces.put(this, new SavedPlaces.Place(id, name, destination, icon));
        finish();
    }

    // ---- The picker -------------------------------------------------------------------------------------------

    private void showPicker(boolean show) {
        picking = show;
        formHeader.setVisibility(show ? View.GONE : View.VISIBLE);
        form.setVisibility(show ? View.GONE : View.VISIBLE);
        searchHeader.setVisibility(show ? View.VISIBLE : View.GONE);
        picker.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            hideKeyboard();
            showGroups();
            showResults();
        } else {
            hideKeyboard();
        }
    }

    /** One chip for everything, then one per list that has places, and one for the contacts. */
    private void showGroups() {
        Set<String> groups = new LinkedHashSet<>();
        groups.add(ALL);
        for (MapsPlaces.Choice place : saved) groups.add(place.group);
        groups.add(MapsPlaces.CONTACTS_GROUP);
        if (loaded && !groups.contains(group)) group = ALL;

        groupChips.removeAllViews();
        boolean night = SettingsStyle.isDark(this);
        for (String name : groups) {
            boolean selected = name.equals(group);
            TextView chip = new TextView(this);
            SettingsStyle.text(chip, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE,
                    selected ? (night ? 0xFFC2E7FF : 0xFF001D35) : SettingsStyle.secondary(this));
            chip.setText(name);
            chip.setSelected(selected);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), 0, dp(16), 0);
            GradientDrawable shape = outlined(18);
            if (selected) {
                shape.setColor(night ? 0xFF004A77 : 0xFFC2E7FF);
                shape.setStroke(0, 0);
            }
            chip.setBackground(ripple(shape, 18));
            chip.setOnClickListener(v -> {
                group = name;
                showGroups();
                showResults();
            });
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            params.setMargins(dp(4), 0, dp(4), 0);
            groupChips.addView(chip, params);
        }
    }

    /** A row of the picker. */
    private static final class Row {
        final String icon;
        final String title;
        final String detail;
        final Runnable onTap;

        Row(String icon, String title, String detail, Runnable onTap) {
            this.icon = icon;
            this.title = title;
            this.detail = detail;
            this.onTap = onTap;
        }
    }

    private void showResults() {
        String typed = searchField.getText().toString().trim();
        String query = typed.toLowerCase(Locale.getDefault());
        List<Row> rows = new ArrayList<>();
        if (!typed.isEmpty()) {
            rows.add(new Row("pin", "Use \"" + typed + "\"", "Maps looks it up when you tap the badge",
                    () -> pick(typed, typed, null)));
        }

        List<MapsPlaces.Choice> all = new ArrayList<>(saved);
        all.addAll(contacts);
        int found = 0;
        for (MapsPlaces.Choice place : all) {
            if (!ALL.equals(group) && !place.group.equals(group)) continue;
            if (!query.isEmpty() && !(place.name + "\n" + place.detail).toLowerCase(Locale.getDefault())
                    .contains(query)) continue;
            // Which list a place is in matters when they are all shown together.
            String detail = ALL.equals(group) ? place.group + " · " + place.detail : place.detail;
            rows.add(new Row(place.icon, place.name, detail,
                    () -> pick(place.name, place.destination, place.icon)));
            found++;
        }

        boolean contactsShown = ALL.equals(group) || MapsPlaces.CONTACTS_GROUP.equals(group);
        if (contactsShown && !MapsPlaces.canReadContacts(this)) {
            rows.add(new Row("person", "Show contacts", contactsBlocked
                    ? "Turn on the Contacts permission in the app's settings"
                    : "Allow Maps to read your contacts' addresses", this::askForContacts));
        } else if (found == 0) {
            String empty = !loaded ? "Loading..."
                    : !query.isEmpty() ? "No saved place or contact matches"
                    : MapsPlaces.CONTACTS_GROUP.equals(group) ? "No contact has an address"
                    : "Nothing saved yet";
            rows.add(new Row(null, empty, null, () -> { }));
        }
        results.rows = rows;
        results.notifyDataSetChanged();
    }

    private void pick(String title, String where, String presetIcon) {
        pickedTitle = title;
        destination = where;
        String name = nameField.getText().toString().trim();
        if (name.isEmpty() || name.equals(autoName)) {
            autoName = title;
            nameField.setText(title);
        }
        if (presetIcon != null && !iconChosen) {
            icon = presetIcon;
            showIcons();
        }
        showPlace();
        showPicker(false);
    }

    private void askForContacts() {
        if (contactsBlocked) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, CONTACTS_REQUEST);
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] granted) {
        super.onRequestPermissionsResult(request, permissions, granted);
        if (request != CONTACTS_REQUEST || granted.length == 0) return;
        if (granted[0] == PackageManager.PERMISSION_GRANTED) {
            load();
        } else {
            contactsBlocked = !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS);
            showResults();
        }
    }

    private final class Results extends BaseAdapter {
        List<Row> rows = new ArrayList<>();

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            Context context = PlaceEditorActivity.this;
            LinearLayout view = (LinearLayout) recycled;
            if (view == null) view = createRow(context);
            Row row = rows.get(position);
            ImageView image = (ImageView) view.getChildAt(0);
            LinearLayout texts = (LinearLayout) view.getChildAt(1);
            TextView title = (TextView) texts.getChildAt(0);
            TextView detail = (TextView) texts.getChildAt(1);

            image.setVisibility(row.icon == null ? View.GONE : View.VISIBLE);
            image.setImageDrawable(row.icon == null ? null : badgeIcon(row.icon, SettingsStyle.primary(context)));
            title.setText(row.title);
            detail.setVisibility(row.detail == null ? View.GONE : View.VISIBLE);
            detail.setText(row.detail);
            return view;
        }

        /** The icon in a circle, then the name and the address. */
        private LinearLayout createRow(Context context) {
            LinearLayout view = new LinearLayout(context);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setMinimumHeight(dp(64));
            view.setPadding(dp(16), dp(8), dp(16), dp(8));

            ImageView image = new ImageView(context);
            image.setBackground(SettingsStyle.circle(SettingsStyle.iconCircle(context)));
            image.setPadding(dp(10), dp(10), dp(10), dp(10));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(dp(40), dp(40));
            imageParams.setMarginEnd(dp(16));
            view.addView(image, imageParams);

            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = new TextView(context);
            SettingsStyle.text(title, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_TITLE_SMALL, SettingsStyle.primary(context));
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);
            TextView detail = new TextView(context);
            SettingsStyle.text(detail, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM, SettingsStyle.secondary(context));
            detail.setMaxLines(2);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(detail);
            view.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            return view;
        }
    }

    // ---- Helpers ----------------------------------------------------------------------------------------------

    private TextView heading(String text) {
        TextView view = new TextView(this);
        SettingsStyle.text(view, SettingsStyle.FONT_BRAND_MEDIUM, SettingsStyle.TYPE_TITLE_MEDIUM, SettingsStyle.heading(this));
        view.setText(text);
        view.setPadding(0, dp(16), 0, dp(8));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) view.setAccessibilityHeading(true);
        return view;
    }

    private TextView textButton(String text, int color, View.OnClickListener onClick) {
        TextView button = new TextView(this);
        SettingsStyle.text(button, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE, color);
        button.setText(text);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable none = new GradientDrawable();
        none.setColor(0);
        button.setBackground(ripple(none, 24));
        button.setOnClickListener(onClick);
        return button;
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

    private int outlineColor() {
        return SettingsStyle.isDark(this) ? 0xFF5F6368 : 0xFFC4C7C5;
    }

    private GradientDrawable outlined(int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(0);
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), outlineColor());
        return drawable;
    }

    private RippleDrawable ripple(Drawable content, int radius) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(radius));
        int color = SettingsStyle.isDark(this) ? 0x33FFFFFF : 0x1F000000;
        return new RippleDrawable(ColorStateList.valueOf(color), content, mask);
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static TextWatcher afterChange(Runnable change) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                change.run();
            }
        };
    }

    private void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused == null) return;
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        focused.clearFocus();
    }

    private int dp(int dp) {
        return MorpheSettingsActivity.dp(this, dp);
    }
}
