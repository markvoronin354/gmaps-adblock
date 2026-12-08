package app.mapsmorphe.extension;

/**
 * Hide Ask Maps: Maps' Gemini chat is offered from no button. Maps decides each button from data, so the patch hands
 * that data through here, and it reads as missing while the switch is on.
 */
@SuppressWarnings("unused")
public final class AskMaps {
    private AskMaps() {}

    /**
     * Injection point: a place action is about to be added to the place sheet (its row of chips and the bar at the
     * bottom of the expanded sheet).
     *
     * @param type The action's type, an enum that keeps its constant names.
     * @return Whether to leave it out: the Ask action while Ask Maps is hidden.
     */
    public static boolean hideAction(Object type) {
        return type instanceof Enum && "ASK_MAPS".equals(((Enum<?>) type).name()) && MorpheSettings.hideAskMaps();
    }

    /**
     * Injection point: a place action is about to be added, and the server drew it with one of its own icons. The Ask
     * chip and the Ask button of most place sheets are such actions, with Ask Maps' search spark icon.
     *
     * @param icon      The icon, as the case of the switch that picks its drawable.
     * @param askMaps   The case of the search spark.
     * @return Whether to leave the action out.
     */
    public static boolean hideIcon(int icon, int askMaps) {
        return icon == askMaps && MorpheSettings.hideAskMaps();
    }

    /**
     * Injection point: a place's Ask Maps entry points, the server's message that holds a prompt for each part of the
     * place sheet that offers the chat. The "Know before you go" card (Gemini's notes from reviews, with an Ask Maps
     * chip and suggested questions) is one of them. Every reader takes a missing message as one without entry points.
     *
     * @return null while Ask Maps is hidden.
     */
    public static Object placeEntryPoints(Object entryPoints) {
        return MorpheSettings.hideAskMaps() ? null : entryPoints;
    }

    /**
     * Injection point: the Ask Maps button of a directions bar, just made. Every bar takes a missing button as one it
     * was not given.
     *
     * @return null while Ask Maps is hidden.
     */
    public static Object directionsButton(Object button) {
        return MorpheSettings.hideAskMaps() ? null : button;
    }

    /** Whether navigation's Ask button may show. */
    static boolean navigationButton() {
        return !MorpheSettings.hideAskMaps();
    }
}
