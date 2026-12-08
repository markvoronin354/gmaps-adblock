package app.mapsmorphe.extension;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sorts search results by distance unless another order is chosen.
 * <p>
 * The server sorts by distance only when the sort changes on a search it already answered, so this repeats a new
 * search with the distance sort when its results come in, as picking "Distance" in the sort dropdown does.
 * <p>
 * The chosen filters are a class (renamed in the bytecode) whose only Map holds the chosen values per refinement
 * type, as sets of protobuf ByteStrings. The sort has type 17, and its values are small messages that hold the sort
 * order in {@code 10.1}: 1 for relevance, 2 for distance.
 */
@SuppressWarnings({"unused", "unchecked", "rawtypes"})
public final class SearchSort {
    private static final String TAG = "MapsMorphe";

    /** RefinementType.SORT. */
    private static final int SORT = 17;
    private static final int RELEVANCE = 1;
    private static final int DISTANCE = 2;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    /** The filters of the sort dropdown update in progress. Updates run on the main thread. */
    private static Object updatingRefinements;
    /** The filters of the filter panel update in progress. */
    private static Object panelRefinements;
    /** Filters of a new search whose results offer the distance sort, with no sort chosen. */
    private static Object sortableRefinements;

    /**
     * Injection point: start of the filter chips panel's update from a search's filters.
     */
    public static void filtersUpdating(Object refinements) {
        panelRefinements = refinements;
    }

    /**
     * Injection point: end of the filter chips panel's update, after the sort dropdown's update.
     * <p>
     * Picks "Distance" for a new search the way the dropdown does: a copy of the filters with the distance sort goes
     * to the panel's apply method, apply(filters, interaction), which repeats the search with them.
     */
    public static void filtersUpdated(Object panel) {
        Object refinements = panelRefinements;
        panelRefinements = null;
        if (refinements == null || refinements != sortableRefinements) return;
        sortableRefinements = null;
        // Not while the panel is being updated.
        handler.post(() -> {
            try {
                Class<?> type = refinements.getClass();
                Object sorted = type.getConstructor(type).newInstance(refinements);
                Method choose = null;
                for (Method method : type.getDeclaredMethods()) {
                    Class<?>[] parameters = method.getParameterTypes();
                    if (parameters.length == 3 && parameters[0] == int.class && parameters[2] == int.class
                            && isByteString(parameters[1])) {
                        choose = method;
                    }
                }
                Method apply = null;
                for (Method method : panel.getClass().getDeclaredMethods()) {
                    Class<?>[] parameters = method.getParameterTypes();
                    if (parameters.length == 2 && parameters[0] == type && method.getReturnType() == void.class) {
                        apply = method;
                    }
                }
                if (choose == null || apply == null) {
                    Log.e(TAG, "Search sort: filter methods not found");
                    return;
                }
                // choose(type, value, 2): the only value of the type.
                choose.setAccessible(true);
                choose.invoke(sorted, SORT, byteString(choose.getParameterTypes()[1], sortBytes(DISTANCE)), 2);
                apply.setAccessible(true);
                apply.invoke(panel, sorted, defaultInstance(apply.getParameterTypes()[1]));
            } catch (Throwable t) {
                Log.e(TAG, "Search sort: could not sort by distance", t);
            }
        });
    }

    /**
     * Injection point: start of the sort dropdown view model's update from a search's filters.
     */
    public static void sortOptionsUpdating(Object refinements) {
        updatingRefinements = refinements;
    }

    /**
     * Injection point: end of the sort dropdown view model's update.
     *
     * @param sortViewModel The dropdown's view model. Its only List holds the sort options (messages with the
     *                      option's value as their only ByteString).
     */
    public static void sortOptionsReady(Object sortViewModel) {
        Object refinements = updatingRefinements;
        updatingRefinements = null;
        try {
            if (refinements == null || !MorpheSettings.sortByDistance()) return;
            Map selected = selected(refinements);
            // A sort was chosen, by the user or by this class before.
            if (selected == null || selected.containsKey(SORT)) return;
            for (Field field : sortViewModel.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                List options = (List) field.get(sortViewModel);
                if (options != null && indexOf(options, DISTANCE) >= 0) sortableRefinements = refinements;
            }
        } catch (Throwable t) {
            Log.e(TAG, "Search sort: could not read the sort options", t);
        }
    }

    /**
     * Injection point: replaces clearing a refinement type of the chosen filters.
     * <p>
     * Choosing "Relevance" clears the sort, which would look like no choice, so the relevance value is stored
     * instead. Other types are cleared as before.
     */
    public static void clear(Object refinements, int type) {
        Map selected = null;
        try {
            selected = selected(refinements);
        } catch (Throwable t) {
            Log.e(TAG, "Search sort: could not read the filters", t);
        }
        if (selected == null) return;
        Set values = (Set) selected.get(type);
        if (values != null) values.clear();
        if (type != SORT || !MorpheSettings.sortByDistance()) return;
        try {
            Object relevance = sortValue(refinements, RELEVANCE);
            if (relevance == null) return;
            if (values == null) {
                values = new LinkedHashSet();
                selected.put(SORT, values);
            }
            values.add(relevance);
        } catch (Throwable t) {
            Log.e(TAG, "Search sort: could not keep relevance", t);
        }
    }

    private static Map selected(Object refinements) throws IllegalAccessException {
        for (Field field : refinements.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && Map.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                return (Map) field.get(refinements);
            }
        }
        return null;
    }

    /** The index of the option whose value is the given sort order, or -1. */
    private static int indexOf(List options, int order) throws ReflectiveOperationException {
        for (int i = 0; i < options.size(); i++) {
            Object option = options.get(i);
            for (Field field : option.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !isByteString(field.getType())) continue;
                field.setAccessible(true);
                Object value = field.get(option);
                if (value != null && value.equals(byteString(field.getType(), sortBytes(order)))) return i;
            }
        }
        return -1;
    }

    /** The empty instance a class keeps in a static field of its own type, as Maps passes for "no interaction". */
    private static Object defaultInstance(Class<?> type) throws IllegalAccessException {
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == type) {
                field.setAccessible(true);
                return field.get(null);
            }
        }
        return null;
    }

    /** A sort value of the ByteString type the filters use (the type of one of their fields). */
    private static Object sortValue(Object refinements, int order) throws ReflectiveOperationException {
        for (Field field : refinements.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && isByteString(field.getType())) {
                return byteString(field.getType(), sortBytes(order));
            }
        }
        return null;
    }

    /** Field 10 holding a message with the sort order in field 1. */
    private static byte[] sortBytes(int order) {
        return new byte[]{0x52, 0x02, 0x08, (byte) order};
    }

    private static boolean isByteString(Class<?> type) {
        return !type.isPrimitive() && !type.getName().startsWith("java") && factory(type) != null;
    }

    private static Object byteString(Class<?> type, byte[] bytes) throws ReflectiveOperationException {
        Method factory = factory(type);
        return factory == null ? null : factory.invoke(null, (Object) bytes);
    }

    /** ByteString's static factory that copies a byte array. */
    private static Method factory(Class<?> type) {
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) && method.getReturnType() == type
                    && method.getParameterTypes().length == 1 && method.getParameterTypes()[0] == byte[].class) {
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }
}
