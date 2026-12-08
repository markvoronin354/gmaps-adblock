package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Shows the address of the best matching contact above Maps' own suggestions while a search is typed.
 * <p>
 * One contact is always shown once two characters are typed: when no name has what was typed, the closest one. See
 * {@link ContactMatch}.
 * <p>
 * The row is made to look like Maps' suggestions, and is part of the first of them (see {@link FirstRowHeader}), so it
 * scrolls with them. When Maps lists the same contact and address itself, as its own contacts setting does, that
 * suggestion is hidden.
 * Tapping it searches for the contact's address as if it had been typed.
 */
final class ContactsFirst {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /** A single letter matches too many names to be of use. */
    private static final int MIN_QUERY = 2;

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;

    /** The contacts' addresses, read when a search starts, or null until then. */
    private static List<MapsPlaces.Choice> contacts;
    private static boolean loading;
    /** Grows when a search ends, so contacts read for it are dropped. */
    private static int search;

    private static LinearLayout panel;
    private static FirstRowHeader header;
    /** The places in the list of the suggestions hidden. */
    private static final Set<Integer> copies = new HashSet<>();
    private static int skipped;
    /** The typed text the panel was made for. */
    private static String shownFor;
    /** The contact in the panel. */
    private static MapsPlaces.Choice shown;
    /** The panel's text under the icon. */
    private static TextView distance;
    /** Maps' suggestions hidden for being that contact, with the heights they had. */
    private static final Map<View, Integer> hidden = new WeakHashMap<>();

    private ContactsFirst() {
    }

    static synchronized void register(Context context) {
        if (registered || !(context instanceof Application)) return;
        registered = true;
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                start(activity);
            }

            @Override
            public void onActivityPaused(Activity activity) {
                stop(activity);
            }

            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    private static void start(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
        stop(current);
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        current = activity;
        // Maps makes the search page anew each time, and typing draws a frame. A frame in which a row changed is not
        // drawn, but only a few in a row, so a change Maps keeps undoing never stops the screen.
        frameListener = () -> {
            if (current != activity || !update(activity) || ++skipped > 3) {
                skipped = 0;
                return true;
            }
            return false;
        };
        observer = content.getViewTreeObserver();
        observer.addOnPreDrawListener(frameListener);
        content.invalidate();
    }

    private static void stop(Activity activity) {
        if (activity == null || activity != current) return;
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(frameListener);
        observer = null;
        frameListener = null;
        current = null;
        // The contacts may be changed while Maps is in the background.
        forget();
    }

    /** @return Whether the layout was changed. */
    private static boolean update(Activity activity) {
        try {
            View field = MorpheSettings.contactsFirst() ? find(activity, "search_omnibox_edit_text") : null;
            View suggestions = field == null ? null : find(activity, "typed_suggest_container");
            if (!(field instanceof EditText) || !field.isShown()) {
                forget();
                return false;
            }
            if (!(suggestions instanceof ViewGroup) || !suggestions.isShown()) {
                remove();
                return false;
            }
            if (contacts == null) {
                load(activity);
                return false;
            }
            String query = ((EditText) field).getText().toString().trim();
            if (!query.equals(shownFor)) {
                remove();
                shownFor = query;
                shown = match(contacts, query);
                if (shown != null) {
                    panel = build(activity, (EditText) field, shown, query);
                    header = new FirstRowHeader(panel);
                }
            }
            if (header == null) return false;
            // Maps' suggestions arrive after the typing, so this is looked at again with each frame.
            ViewGroup rows = (ViewGroup) suggestions;
            boolean changed = hideCopies(rows, shown);
            return header.place(rows, copies) | changed;
        } catch (Throwable t) {
            Log.e(TAG, "Contacts first: could not update", t);
            stop(activity);
            return false;
        }
    }

    /** Reading the contacts takes a moment. */
    private static void load(Activity activity) {
        if (loading || !MapsPlaces.canReadContacts(activity)) return;
        loading = true;
        int forSearch = search;
        Context context = activity.getApplicationContext();
        View decor = activity.getWindow().getDecorView();
        new Thread(() -> {
            List<MapsPlaces.Choice> read = MapsPlaces.contacts(context);
            decor.post(() -> {
                if (forSearch != search) return;
                loading = false;
                contacts = read;
                decor.invalidate();
            });
        }).start();
    }

    private static void forget() {
        remove();
        contacts = null;
        loading = false;
        search++;
    }

    private static void remove() {
        shownFor = null;
        for (View row : new ArrayList<>(hidden.keySet())) setHidden(row, false);
        copies.clear();
        if (header != null) header.remove();
        header = null;
        panel = null;
        distance = null;
    }

    /**
     * @return The contact whose address is in the search box, as the row's arrow puts it there, else the one
     * {@link ContactMatch} picks. Null for too short a query or without contacts.
     */
    private static MapsPlaces.Choice match(List<MapsPlaces.Choice> contacts, String query) {
        if (query.length() < MIN_QUERY) return null;
        List<String> names = new ArrayList<>();
        for (MapsPlaces.Choice contact : contacts) {
            if (contact.destination.equalsIgnoreCase(query)) return contact;
            names.add(contact.name);
        }
        int at = ContactMatch.best(names, query);
        return at < 0 ? null : contacts.get(at);
    }

    /** Hides Maps' suggestions of the contact, and shows rows that were reused for something else. */
    private static boolean hideCopies(ViewGroup rows, MapsPlaces.Choice contact) throws ReflectiveOperationException {
        boolean changed = false;
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            boolean copy = isCopy(row, contact);
            changed |= setHidden(row, copy);
            if (copy) copies.add(FirstRowHeader.position(row));
            else copies.remove(FirstRowHeader.position(row));
        }
        return changed;
    }

    /** A list keeps room for a row that is gone, so the row is made flat instead. */
    private static boolean setHidden(View row, boolean hide) {
        ViewGroup.LayoutParams params = row.getLayoutParams();
        if (hide) {
            if (params.height == 0) return false;
            hidden.put(row, params.height);
            params.height = 0;
        } else {
            Integer height = hidden.remove(row);
            if (height == null) return false;
            params.height = height;
        }
        row.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        // The list draws a line under a row where the row is, so the row is taken off the screen with it.
        row.setTranslationY(hide ? -row.getResources().getDisplayMetrics().heightPixels : 0);
        row.setLayoutParams(params);
        return true;
    }

    /** @return Whether the suggestion has the contact's name and address. */
    private static boolean isCopy(View row, MapsPlaces.Choice contact) {
        List<String> texts = new ArrayList<>();
        collect(row, texts);
        if (!texts.contains(letters(contact.name))) return false;
        String address = letters(contact.destination);
        // The start of the address, as the two may end differently ("United States").
        String start = address.substring(0, Math.min(10, address.length()));
        for (String text : texts) {
            if (text.startsWith(start)) return true;
        }
        return false;
    }

    private static void collect(View view, List<String> texts) {
        if (view instanceof TextView) texts.add(letters(((TextView) view).getText().toString()));
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), texts);
    }

    /** Only the letters and digits, so punctuation and spacing don't matter. */
    private static String letters(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }

    // ---- Row --------------------------------------------------------------------------------------------------

    /** The row with a line under it, as Maps' suggestions have. */
    private static LinearLayout build(Activity activity, EditText field, MapsPlaces.Choice contact, String query) {
        boolean dark = SettingsStyle.isDark(activity);
        LinearLayout built = new LinearLayout(activity);
        built.setOrientation(LinearLayout.VERTICAL);
        built.setBackgroundColor(dark ? 0xFF131314 : 0xFFFFFFFF);
        built.addView(row(activity, field, contact, query, dark), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 60)));
        // Maps' dividers start where the text does.
        View divider = new View(activity);
        divider.setBackgroundColor(dark ? 0xFF5F6368 : 0xFFDADCE0);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                dp(activity, 1));
        line.setMarginStart(dp(activity, 80));
        built.addView(divider, line);
        return built;
    }

    /**
     * Made like Maps' rows of suggestions, with their sizes and colors: an icon in a gray circle over the distance, two
     * lines of text, and an arrow that puts the address in the search box.
     */
    private static View row(Activity activity, EditText field, MapsPlaces.Choice contact, String query, boolean dark) {
        int text = dark ? 0xFFF1F3F4 : 0xFF202124;
        int detail = dark ? 0xFF9AA0A6 : 0xFF70757A;
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(resource(activity, android.R.attr.selectableItemBackground));

        // The icon, with the distance under it once that is known.
        LinearLayout start = new LinearLayout(activity);
        start.setOrientation(LinearLayout.VERTICAL);
        start.setGravity(Gravity.CENTER_HORIZONTAL);
        // Maps has these a little above the middle.
        start.setPadding(0, 0, 0, dp(activity, 2));

        FrameLayout circle = new FrameLayout(activity);
        circle.setBackground(SettingsStyle.circle(dark ? 0xFF3C4043 : 0xFFF1F3F4));
        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(SettingsStyle.icon(activity, contact.icon, dark ? 0xFFE8EAED : 0xFF3C4043));
        circle.addView(icon, new FrameLayout.LayoutParams(dp(activity, 20), dp(activity, 20), Gravity.CENTER));
        start.addView(circle, new LinearLayout.LayoutParams(dp(activity, 32), dp(activity, 32)));

        distance = line(activity, "", 12, detail);
        distance.setGravity(Gravity.CENTER);
        distance.setVisibility(View.GONE);
        start.addView(distance, ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 19));
        row.addView(start, new LinearLayout.LayoutParams(dp(activity, 80), ViewGroup.LayoutParams.WRAP_CONTENT));
        showDistance();

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        // A single line gets no line height of its own, so each is given Maps' height.
        texts.addView(line(activity, dimTyped(contact.name, query, 0xFF757575), 16, text),
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 25));
        texts.addView(line(activity, contact.detail, 14, detail),
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 21));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        // Without the arrow, as on Maps' suggestions, the text still ends short of the edge.
        if (MorpheSettings.hideSuggestionArrows()) {
            ((LinearLayout.LayoutParams) texts.getLayoutParams()).setMarginEnd(dp(activity, 16));
        } else {
            ImageView arrow = new ImageView(activity);
            arrow.setImageDrawable(SettingsStyle.icon(activity, "north_west", text));
            arrow.setScaleType(ImageView.ScaleType.CENTER);
            arrow.setBackgroundResource(resource(activity, android.R.attr.selectableItemBackgroundBorderless));
            arrow.setContentDescription("Put the address in the search box");
            arrow.setOnClickListener(v -> {
                field.setText(contact.destination);
                field.setSelection(field.length());
            });
            LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48));
            arrowParams.setMarginEnd(dp(activity, 8));
            row.addView(arrow, arrowParams);
        }

        row.setOnClickListener(v -> {
            field.setText(contact.destination);
            field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        });
        return row;
    }

    /** Fills in the distance of the contact in the panel, now or when its address has been looked up. */
    private static void showDistance() {
        if (distance != null && shown != null) {
            ContactDistance.show(distance, shown.destination, ContactsFirst::showDistance);
        }
    }

    /** Like Maps, which grays the typed part of a suggestion: here each typed word that starts a word of the name. */
    private static CharSequence dimTyped(String name, String query, int color) {
        SpannableString dimmed = new SpannableString(name);
        for (String word : query.split("\\s+")) {
            for (int at = 0; at + word.length() <= name.length(); at++) {
                if ((at == 0 || name.charAt(at - 1) == ' ') && name.regionMatches(true, at, word, 0, word.length())) {
                    dimmed.setSpan(new ForegroundColorSpan(color), at, at + word.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                }
            }
        }
        return dimmed;
    }

    private static TextView line(Context context, CharSequence text, float size, int color) {
        TextView line = new TextView(context);
        SettingsStyle.text(line, SettingsStyle.FONT_TEXT, size, color);
        line.setIncludeFontPadding(false);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setText(text);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        return line;
    }

    private static int resource(Context context, int attribute) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(attribute, value, true);
        return value.resourceId;
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    private static View find(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }
}
