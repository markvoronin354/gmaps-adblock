package app.mapsmorphe.extension;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.View;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The badges under the search box ("Ask Maps", "Work", "Restaurants", ...).
 * <p>
 * Each badge's view model implements one interface with a getter for its label (the only CharSequence one) and
 * one for its view id (the only Integer one). Both are renamed in the bytecode, so they are found by return type.
 * <p>
 * The row ends with an Edit badge, which opens {@link BadgeEditorActivity}, and has a badge for each of the user's
 * {@link SavedPlaces}. Those are stand-ins for that interface, so Maps draws them like its own badges.
 */
@SuppressWarnings("unused")
public final class SearchBadges {
    private static final String TAG = "MapsMorphe";

    /** The view id of the Ask Maps badge: the same in every language. */
    private static final String ASK_MAPS_ID = "ask_maps_mode_assistive_shortcut";

    /**
     * @return The badge's name: its label without what Maps adds after a middle dot, such as the time to Home
     * ("Home · 4 min"), which changes as you move.
     */
    static String name(String label) {
        int dot = label.indexOf('\u00b7');
        // The space before the dot may not break, which trim() would keep.
        return (dot < 0 ? label : label.substring(0, dot)).replace('\u00a0', ' ').trim();
    }

    /** Set by the Xposed module: filter only, without the Edit badge and saved places (Maps lacks their screens). */
    public static volatile boolean filterOnly;

    /** The view models of the rows of badges, to redraw them after editing. */
    private static final Map<Object, Boolean> rows = new WeakHashMap<>();

    /**
     * Injection point: the row's view model, when Maps asks it for the badges.
     */
    public static void setRow(Object row) {
        synchronized (rows) {
            rows.put(row, Boolean.TRUE);
        }
    }

    /**
     * Has Maps ask for the badges again.
     */
    static void refresh() {
        List<Object> current;
        synchronized (rows) {
            current = new ArrayList<>(rows.keySet());
        }
        for (Object row : current) {
            try {
                // The patch makes the view model a Runnable that tells Maps it changed.
                if (row instanceof Runnable) ((Runnable) row).run();
            } catch (Throwable t) {
                Log.e(TAG, "Search badges: could not redraw", t);
            }
        }
    }

    /**
     * The patch replaces this method to make Maps' icon object for a drawable.
     */
    public static Object icon(int drawable) {
        return null;
    }

    /**
     * Injection point: the badges Maps is about to show.
     *
     * @return The badges that are turned on and the saved places, then the Edit badge.
     */
    public static List<?> filter(List<?> badges) {
        try {
            Context context = MorpheSettings.context();
            if (context == null || badges == null) return badges;
            int askMapsId = context.getResources().getIdentifier(ASK_MAPS_ID, "id", context.getPackageName());
            // Without "Customize search badges" the hook is here only to drop Ask Maps (Remove Gemini).
            boolean customize = MorpheSettings.customizeBadges();

            List<Object> shown = new ArrayList<>();
            List<String> names = new ArrayList<>();
            // The saved places go after the badges Maps keeps at the start: Ask Maps, Home and Work.
            int placesAt = 0;
            for (Object badge : badges) {
                Class<?> type = viewModelInterface(badge.getClass());
                Object id = type == null ? null : get(type, badge, Integer.class);
                if (askMapsId != 0 && Integer.valueOf(askMapsId).equals(id)) {
                    if (MorpheSettings.showAskMapsBadge()) {
                        shown.add(badge);
                        placesAt = shown.size();
                    }
                    continue;
                }
                Object label = type == null ? null : get(type, badge, CharSequence.class);
                String name = label == null ? "" : name(label.toString());
                if (!name.isEmpty()) {
                    names.add(name);
                    if (customize && !MorpheSettings.showBadge(name)) continue;
                }
                shown.add(badge);
                if (name.equals("Home") || name.equals("Work")) placesAt = shown.size();
            }
            MorpheSettings.rememberBadges(names);
            if (!badges.isEmpty() && !filterOnly) {
                // Whatever a stand-in doesn't change is taken from Maps' last badge.
                Object template = badges.get(badges.size() - 1);
                shown.addAll(placesAt, placeBadges(context, template));
                Object edit = standIn(context, template, "edit", "Edit", "Edit search badges", "",
                        SearchBadges::openEditor);
                if (edit != null) shown.add(edit);
            }
            return shown;
        } catch (Throwable t) {
            Log.e(TAG, "Search badges: could not filter", t);
            return badges;
        }
    }

    private static List<Object> placeBadges(Context context, Object template) {
        List<Object> places = new ArrayList<>();
        SharedPreferences preferences = MorpheSettings.preferences(context);
        for (SavedPlaces.Place place : SavedPlaces.load(context)) {
            String key = place.showKey();
            if (!preferences.getBoolean(key, MorpheSettings.defaultValue(key))) continue;
            Object badge = standIn(context, template, place.icon, place.name, "Directions to " + place.name,
                    place.address, () -> SavedPlaces.open(context, place));
            if (badge != null) places.add(badge);
        }
        return places;
    }

    /**
     * @param template One of Maps' badges: whatever the stand-in doesn't change is taken from it.
     * @param iconName The end of the name of one of the badge icons the patch adds.
     * @param target   What the tap leads to, to tell apart badges that look the same.
     */
    private static Object standIn(Context context, Object template, String iconName, String label,
                                  String description, String target, Runnable onTap) {
        try {
            Class<?> type = viewModelInterface(template.getClass());
            if (type == null) return null;
            String theme = SettingsStyle.isDark(context) ? "_dark" : "_light";
            int drawable = context.getResources().getIdentifier(
                    "morphe_maps_badge_" + iconName + theme, "drawable", context.getPackageName());
            Object icon = drawable == 0 ? null : icon(drawable);
            return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                    new StandInBadge(template, icon, label, description, target, onTap));
        } catch (Throwable t) {
            Log.e(TAG, "Search badges: could not add the " + iconName + " badge", t);
            return null;
        }
    }

    /**
     * A badge of our own. The interface's methods are renamed in the bytecode, so they are told apart by their types.
     */
    private static final class StandInBadge implements InvocationHandler {
        private final Object template;
        private final Object icon;
        private final String label;
        private final String description;
        private final String target;
        private final Runnable onTap;

        StandInBadge(Object template, Object icon, String label, String description, String target, Runnable onTap) {
            this.template = template;
            this.icon = icon;
            this.label = label;
            this.description = description;
            this.target = target;
            this.onTap = onTap;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            Class<?> returns = method.getReturnType();
            int parameters = method.getParameterTypes().length;
            if (method.getDeclaringClass() == Object.class) {
                if ("hashCode".equals(method.getName())) return label.hashCode();
                if ("toString".equals(method.getName())) return "StandInBadge " + label;
                // Equal to a badge that looks and does the same, so Maps doesn't redraw it for nothing.
                Object other = args[0];
                if (other == null || !Proxy.isProxyClass(other.getClass())) return false;
                InvocationHandler handler = Proxy.getInvocationHandler(other);
                if (!(handler instanceof StandInBadge)) return false;
                StandInBadge badge = (StandInBadge) handler;
                return badge.icon == icon && badge.label.equals(label) && badge.target.equals(target);
            }
            if (parameters == 0) {
                if (returns == CharSequence.class) return label;
                if (returns == String.class) return description;
                if (returns == Integer.class) return null;
                if (returns == boolean.class) return true;
                if (returns == void.class || returns == View.OnAttachStateChangeListener.class) return null;
                // The icon. The color getter's type is narrower, so the icon is not an instance of it.
                if (returns != Object.class && returns.isInstance(icon)) return icon;
            }
            // The tap.
            if (parameters == 1 && returns == void.class) {
                onTap.run();
                return null;
            }
            method.setAccessible(true);
            return method.invoke(template, args);
        }
    }

    private static void openEditor() {
        try {
            Context context = MorpheSettings.context();
            context.startActivity(new Intent(context, BadgeEditorActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.e(TAG, "Search badges: could not open the editor", t);
        }
    }

    private static Class<?> viewModelInterface(Class<?> badgeClass) {
        for (Class<?> c = badgeClass; c != null; c = c.getSuperclass()) {
            for (Class<?> type : c.getInterfaces()) {
                Class<?> found = search(type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Class<?> search(Class<?> type) {
        if (getter(type, CharSequence.class) != null && getter(type, Integer.class) != null) return type;
        for (Class<?> parent : type.getInterfaces()) {
            Class<?> found = search(parent);
            if (found != null) return found;
        }
        return null;
    }

    private static Method getter(Class<?> type, Class<?> returnType) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getReturnType() == returnType && method.getParameterTypes().length == 0) return method;
        }
        return null;
    }

    private static Object get(Class<?> type, Object badge, Class<?> returnType) throws ReflectiveOperationException {
        Method method = getter(type, returnType);
        if (method == null) return null;
        method.setAccessible(true);
        return method.invoke(badge);
    }
}
