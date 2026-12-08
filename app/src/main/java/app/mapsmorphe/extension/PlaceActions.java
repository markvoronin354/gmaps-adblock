package app.mapsmorphe.extension;

/**
 * Hide order buttons: the actions a place offers to order food (the Order chip of a place sheet, the Order button at
 * the bottom of an expanded place sheet, and the "Order online" button) are left out.
 * <p>
 * Hide add place rows: a place sheet's "Add a missing place" and "Add your business" rows are not shown.
 */
@SuppressWarnings("unused")
public final class PlaceActions {
    private PlaceActions() {}

    /**
     * Injection point: a place action is about to be added to a place sheet.
     *
     * @param action The action.
     * @param type   The action's type, an enum that keeps its constant names.
     * @return Whether to leave it out: ordering food while the switch is on.
     */
    public static boolean hide(Object action, Object type) {
        if (!(type instanceof Enum)) return false;
        String name = ((Enum<?>) type).name();
        return ("ORDER_FOOD".equals(name) || "ORDER_ON_ASSISTANT".equals(name)) && MorpheSettings.hideOrderButtons();
    }

    /**
     * Injection point: a booking the place offers (reserve a table, book an appointment, order food) is about to get a
     * button in an expanded place sheet's overview, such as "Order online".
     *
     * @param kind The action's booking kind, an enum that keeps its constant names (ORDER_FOOD,
     *             ORDER_FOOD_DELIVERY, ORDER_FOOD_PICKUP for food).
     * @return Whether to leave it out: ordering food while the switch is on.
     */
    public static boolean hideBooking(Object kind) {
        return kind instanceof Enum && ((Enum<?>) kind).name().startsWith("ORDER_FOOD") && MorpheSettings.hideOrderButtons();
    }

    /** Injection point: a place sheet's "Add a missing place" or "Add your business" row is asked whether it shows. */
    public static boolean hideAddPlaceRow() {
        return MorpheSettings.hideAddPlaceRows();
    }
}
