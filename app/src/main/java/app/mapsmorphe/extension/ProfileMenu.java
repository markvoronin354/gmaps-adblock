package app.mapsmorphe.extension;

import android.content.Context;
import android.content.res.Resources;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Hides the parts of the profile popup that are turned off in Morphe settings.
 * <p>
 * The popup is Google's account menu (the "bento" menu of the One Google library): a header with the account,
 * then "More from this app", which holds one button per entry Maps adds, then the privacy policy and terms of
 * service. It is its own window, built by one method that gets the view the menu is inflated into.
 * <p>
 * The patch calls {@link #attach} from the start of that method. From then on, every time the menu is laid out,
 * the views that are turned off are taken out of it. This is done on the views, not in the bytecode that makes
 * them, which is obfuscated and changes with every Maps version. The entries are known by their titles, compared
 * with Maps' own strings for them, so it works in any language. The list recycles its views, so one that was
 * hidden for an entry is put back before it shows another.
 */
@SuppressWarnings("unused")
public final class ProfileMenu {
    private static final String TAG = "MapsMorphe";
    /** The prefix of the switch of each part: this and the part's id. On means shown, which is the default. */
    static final String SHOW_PREFIX = "morphe_show_profile:";

    private ProfileMenu() {}

    /** A part of the popup: some views by their names, or an entry of the list by the names of its title's strings. */
    static final class Part {
        final String id;
        final String title;
        /** The names of the views that make up this part, or none for an entry of the list. */
        final String[] views;
        /** The names of Maps' strings that are this entry's title. A "%1$s" in one stands for any text. */
        final String[] strings;
        /** Left in place but not drawn, so that the views next to it stay where they are. */
        final boolean invisible;

        Part(String id, String title, String[] views, String[] strings, boolean invisible) {
            this.id = id;
            this.title = title;
            this.views = views;
            this.strings = strings;
            this.invisible = invisible;
        }

        String key() {
            return SHOW_PREFIX + id;
        }
    }

    private static Part view(String id, String title, boolean invisible, String... views) {
        return new Part(id, title, views, new String[0], invisible);
    }

    private static Part entry(String id, String title, String... strings) {
        return new Part(id, title, new String[0], strings, false);
    }

    static final Part EMAIL = view("email", "Email address", true, "og_bento_account_menu_title_text");
    static final Part AVATAR = view("avatar", "Profile picture", false,
            "og_bento_selected_account_avatar", "og_bento_toolbar_selected_account_avatar");
    static final Part GREETING = view("greeting", "Greeting", false,
            "og_bento_selected_account_greeting_message_container");
    static final Part MANAGE = view("manage_account", "Manage your Google Account", false,
            "og_bento_manage_your_google_account_container");
    static final Part SWITCH = view("switch_account", "Switch account", false, "og_bento_account_management_container");
    static final Part MORE = view("more_from_app", "\"More from this app\" heading", false,
            "og_bento_product_space_title");
    static final Part POLICY = view("privacy_policy", "Privacy Policy", false, "og_bento_privacy_policy_button");
    static final Part TERMS = view("terms", "Terms of Service", false, "og_bento_tos_button");

    static final Part INCOGNITO = entry("incognito", "Incognito mode",
            "og_turn_on_incognito_mode", "og_turn_off_incognito_mode", "EXIT_INCOGNITO_SIDE_MENU_BUTTON");
    static final Part PROFILE = entry("profile", "Your profile", "YOUR_PROFILE_SIDE_MENU_BUTTON");
    static final Part TIMELINE = entry("timeline", "Your Timeline", "YOUR_TIMELINE");
    static final Part SHARING = entry("location_sharing", "Location sharing",
            "LOCATION_SHARING_FEATURE_TITLE_VARIANT_LOCATION_SHARING", "LOCATION_SHARING_FEATURE_TITLE");
    static final Part OFFLINE = entry("offline_maps", "Offline maps", "OFFLINE_MAPS_TITLE");
    static final Part BUSINESS = entry("add_business", "Add your business", "ADD_YOUR_BUSINESS_LINK_TITLE");
    static final Part DATA = entry("your_data", "Your data in Maps", "og_privacy_advisor");
    static final Part PERSONALIZATION = entry("personalization", "Personalization", "PERSONALIZATION");
    static final Part CONNECTED = entry("connected_content", "Connected Content Apps", "CONNECTED_CONTENT_APPS");
    static final Part HELP = entry("help", "Help & feedback", "og_help_feedback", "HELP_AND_FEEDBACK");

    /** The parts as the settings list them. */
    static final Part[] HEADER = {EMAIL, AVATAR, GREETING, MANAGE, SWITCH};
    /**
     * Settings is not here: it is the way into Morphe's own settings, so it can't be hidden. It is not matched by
     * title either, so it is always shown.
     */
    static final Part[] ENTRIES = {INCOGNITO, PROFILE, TIMELINE, SHARING, OFFLINE, BUSINESS, DATA,
            PERSONALIZATION, CONNECTED, HELP};
    static final Part[] FOOTER = {MORE, POLICY, TERMS};
    private static final Part[][] ALL = {HEADER, ENTRIES, FOOTER};

    private static boolean hidden(Part part) {
        return !MorpheSettings.get(part.key());
    }

    /** Menus already watched (weakly). */
    private static final Map<View, Boolean> watched = new WeakHashMap<>();
    /** What a view was before it was hidden. */
    private static final Map<View, Saved> saved = new WeakHashMap<>();

    private static final class Saved {
        int visibility;
        int height;
        int[] margins;
        boolean squashed;
    }

    /**
     * Injection point: the start of the method that inflates the profile popup into [menu].
     */
    public static void attach(ViewGroup menu) {
        try {
            if (menu == null || watched.containsKey(menu)) return;
            watched.put(menu, Boolean.TRUE);
            ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
                try {
                    apply(menu);
                } catch (Throwable t) {
                    Log.w(TAG, "Profile popup", t);
                }
            };
            menu.getViewTreeObserver().addOnGlobalLayoutListener(listener);
            menu.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    // Once attached, the view has the window's observer, not the one it had before.
                    v.getViewTreeObserver().addOnGlobalLayoutListener(listener);
                    v.post(listener::onGlobalLayout);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    v.getViewTreeObserver().removeOnGlobalLayoutListener(listener);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Profile popup", t);
        }
    }

    private static int id(View view, String name) {
        return view.getResources().getIdentifier(name, "id", view.getContext().getPackageName());
    }

    private static View find(View root, String name) {
        int id = id(root, name);
        return id == 0 ? null : root.findViewById(id);
    }

    private static void apply(View menu) {
        View root = menu.getRootView();
        if (root == null) return;
        boolean any = false;
        for (Part[] parts : ALL) for (Part part : parts) any |= hidden(part);
        if (!any && saved.isEmpty()) return;

        for (Part[] parts : new Part[][]{HEADER, FOOTER}) for (Part part : parts) setViews(root, part);

        // The entries of the list: each is a button in one of the cards.
        int stackId = id(root, "og_bento_card_stack_content");
        View product = find(root, "og_bento_product_space_container");
        if (stackId != 0 && product != null) {
            Map<String, Part> titles = titles(menu.getContext());
            List<ViewGroup> stacks = new ArrayList<>();
            collect(product, stackId, stacks);
            int entries = 0;
            int shownEntries = 0;
            for (ViewGroup stack : stacks) {
                int shown = 0;
                for (int i = 0; i < stack.getChildCount(); i++) {
                    View entry = stack.getChildAt(i);
                    Part part = lookup(titles, title(entry));
                    boolean hide = part != null && hidden(part);
                    set(entry, hide, false, 0);
                    entries++;
                    if (!hide) shown++;
                }
                shownEntries += shown;
                // A card with nothing left in it goes too: it would be an empty rounded bar.
                if (stack.getParent() instanceof View && stack.getParent() != product) {
                    View card = (View) stack.getParent();
                    // A list with no height lays out no rows, so a card kept at one pixel keeps them to count.
                    // If it has none anyway, it stays as it was.
                    boolean empty = stack.getChildCount() > 0 ? shown == 0 : saved.containsKey(card);
                    set(card, empty, false, 1);
                }
            }
            // A heading over nothing goes with it.
            if (entries > 0 && shownEntries == 0) {
                for (String name : MORE.views) set(find(root, name), true, false, 0);
            } else {
                for (String name : MORE.views) set(find(root, name), hidden(MORE), false, 0);
            }
        }
        // The line between the privacy policy and the terms, and the footer when both are gone.
        boolean policy = hidden(POLICY);
        boolean terms = hidden(TERMS);
        set(find(root, "og_bento_separator1"), policy || terms, true, 0);
        set(find(root, "og_bento_policy_footer_container"), policy && terms, false, 0);
    }

    private static void collect(View view, int stackId, List<ViewGroup> out) {
        if (view.getId() == stackId && view instanceof ViewGroup) {
            out.add((ViewGroup) view);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), stackId, out);
        }
    }

    private static void setViews(View root, Part part) {
        boolean hide = hidden(part);
        for (String name : part.views) {
            // The heading is also hidden when the list is empty: that is decided with the list.
            if (part == MORE) continue;
            set(find(root, name), hide, part.invisible, 0);
        }
    }

    /** The text of an entry's title, or null. */
    private static String title(View entry) {
        View title = find(entry, "og_bento_card_title");
        return title instanceof TextView ? String.valueOf(((TextView) title).getText()) : null;
    }

    /** Titles Maps shows for its entries, in this language, and the part each is. A name inside one is "*start*end". */
    private static Map<String, Part> titles(Context context) {
        Resources resources = context.getResources();
        Map<String, Part> titles = new HashMap<>();
        for (Part part : ENTRIES) {
            for (String name : part.strings) {
                int id = resources.getIdentifier(name, "string", context.getPackageName());
                if (id == 0) continue;
                String text;
                try {
                    text = resources.getString(id);
                } catch (Throwable t) {
                    continue;
                }
                if (text.contains("%1$s")) {
                    String[] around = text.split("%1\\$s", -1);
                    titles.put("*" + around[0] + "*" + (around.length > 1 ? around[1] : ""), part);
                } else {
                    titles.put(text, part);
                }
            }
        }
        return titles;
    }

    private static Part lookup(Map<String, Part> titles, String text) {
        if (text == null) return null;
        Part exact = titles.get(text);
        if (exact != null) return exact;
        for (Map.Entry<String, Part> entry : titles.entrySet()) {
            String pattern = entry.getKey();
            if (!pattern.startsWith("*")) continue;
            int star = pattern.indexOf('*', 1);
            String start = pattern.substring(1, star);
            String end = pattern.substring(star + 1);
            if (text.length() > start.length() + end.length() && text.startsWith(start) && text.endsWith(end)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * Takes [view] out of the layout, or puts it back as it was.
     *
     * @param invisible Draw nothing but keep its place, instead of taking its place away.
     * @param height    The height it is given when its place is taken away.
     */
    private static void set(View view, boolean hide, boolean invisible, int height) {
        if (view == null) return;
        Saved before = saved.get(view);
        if (hide) {
            if (before == null) {
                before = new Saved();
                before.visibility = view.getVisibility();
                ViewGroup.LayoutParams params = view.getLayoutParams();
                if (params != null) {
                    before.height = params.height;
                    if (params instanceof ViewGroup.MarginLayoutParams) {
                        ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) params;
                        before.margins = new int[]{m.leftMargin, m.topMargin, m.rightMargin, m.bottomMargin};
                    }
                }
                before.squashed = !invisible;
                saved.put(view, before);
            }
            if (!invisible) squash(view, height);
            if (view.getVisibility() != View.INVISIBLE) view.setVisibility(View.INVISIBLE);
        } else if (before != null) {
            saved.remove(view);
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (before.squashed && params != null) {
                params.height = before.height;
                if (params instanceof ViewGroup.MarginLayoutParams && before.margins != null) {
                    ((ViewGroup.MarginLayoutParams) params).setMargins(
                            before.margins[0], before.margins[1], before.margins[2], before.margins[3]);
                }
                view.setLayoutParams(params);
            }
            view.setVisibility(before.visibility);
        }
    }

    /** Gives a view next to no height and no margins above and below, so that the column it is in lays out without it. */
    private static void squash(View view, int height) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) return;
        boolean changed = params.height != height;
        params.height = height;
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) params;
            if (m.topMargin != 0 || m.bottomMargin != 0) {
                m.topMargin = 0;
                m.bottomMargin = 0;
                changed = true;
            }
        }
        if (changed) view.setLayoutParams(params);
    }
}
