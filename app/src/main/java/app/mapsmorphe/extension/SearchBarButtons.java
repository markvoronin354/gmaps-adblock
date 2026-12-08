package app.mapsmorphe.extension;

/**
 * Hides search bar buttons. The search bar leaves a button out when its view model is null.
 */
@SuppressWarnings("unused")
public final class SearchBarButtons {

    /**
     * Injection point.
     */
    public static Object voiceSearchViewModel(Object viewModel) {
        return MorpheSettings.hideVoiceSearchButton() ? null : viewModel;
    }

    /**
     * Injection point.
     */
    public static Object lensViewModel(Object viewModel) {
        return MorpheSettings.hideLensButton() ? null : viewModel;
    }
}
