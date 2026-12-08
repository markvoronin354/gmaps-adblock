package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Outline;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The icon at the start of the home screen's search box: the pin of the app icon (see {@link AppIcon}).
 * <p>
 * Two settings change it: one hides it, and another swaps it for an image from the phone. The image is shrunk and
 * kept in the app's own files, so it stays when the original is deleted. When the search box's icon is the locate
 * button instead (see {@link SearchBarPosition}), that takes over and nothing here applies.
 * <p>
 * Maps lays the box out and sets the icon again and again, so it is set back right before every frame while the
 * home screen shows. Only the home screen is changed: other screens use the same view for their back arrow.
 */
@SuppressWarnings("unused")
public final class SearchBarIcon {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String FILE_NAME = "morphe_search_bar_icon.png";
    /** The longest side of the saved image, in pixels: the icon is about 24dp. */
    private static final int MAX_SIDE = 256;
    /** The room the hint gets at the start of the box when the icon is hidden. */
    private static final int HIDDEN_PADDING_DP = 18;

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;

    /** The icons changed here, and what they were. */
    private static final Map<ImageView, State> changed = new WeakHashMap<>();

    /** The picture last loaded from the file: the version of the file it came from, and the picture. */
    private static long loadedVersion = -1;
    private static Bitmap loaded;

    private static final class State {
        Drawable original;
        ColorStateList originalTint;
        int originalVisibility;
        /** What was set last, to notice when Maps sets its own again. */
        Drawable applied;
        String key;
        boolean hidden;
        boolean rounded;
        /** The hint beside the icon, and its padding before the icon was hidden. */
        TextView text;
        int textPaddingStart;
    }

    /** Whether the search box shows a picture of the user's choosing. */
    static boolean isCustom(Context context) {
        return MorpheSettings.searchBarIconVersion() != 0 && file(context).exists();
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    // region Saving the image

    /**
     * Shrinks the image at the URI, saves it as the search box's icon, and starts using it.
     *
     * @return Whether it worked.
     */
    static boolean save(Context context, Uri uri) {
        try {
            ContentResolver resolver = context.getContentResolver();
            Bitmap bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri), (decoder, info, source) -> {
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                float scale = Math.min(1f, (float) MAX_SIDE / Math.max(width, height));
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                // A hardware bitmap can't be written to a file.
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            File target = file(context);
            File temporary = new File(target.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return false;
            }
            if (!temporary.renameTo(target)) return false;
            // Each image gets a number, so a screen showing the last one knows to load the new one.
            MorpheSettings.setSearchBarIconVersion(context, System.currentTimeMillis());
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Search bar icon: could not save the image", t);
            return false;
        }
    }

    /** Goes back to the app icon's pin. */
    static void reset(Context context) {
        MorpheSettings.setSearchBarIconVersion(context, 0);
        file(context).delete();
    }

    // endregion

    // region Showing it

    public static synchronized void register(Context context) {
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
        frameListener = () -> {
            if (current == activity) update(activity);
            return true;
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
    }

    private static void update(Activity activity) {
        try {
            ImageView icon = icon(activity);
            if (icon == null) return;
            State state = changed.get(icon);

            boolean wanted = isHome(activity) && !MorpheSettings.locateInSearchBar();
            boolean hide = wanted && !MorpheSettings.showSearchBarIcon();
            Bitmap custom = wanted && !hide && MorpheSettings.searchBarIconVersion() != 0 ? picture(activity) : null;
            // Without a picture of the user's own, the pin is the app icon's.
            int pin = wanted && !hide && custom == null ? AppIcon.searchPin(activity) : 0;
            if (!hide && custom == null && pin == 0) {
                if (state != null) restore(icon, state);
                return;
            }
            if (state == null) {
                state = new State();
                state.original = icon.getDrawable();
                state.originalTint = icon.getImageTintList();
                state.originalVisibility = icon.getVisibility();
                changed.put(icon, state);
            }

            if (hide) {
                if (icon.getVisibility() != View.GONE) icon.setVisibility(View.GONE);
                // Without the icon the hint would touch the edge of the box: give it the icon's room.
                if (!state.hidden) {
                    state.text = hint(icon);
                    if (state.text != null) state.textPaddingStart = state.text.getPaddingStart();
                }
                state.hidden = true;
                if (state.text != null) {
                    int padding = state.textPaddingStart + dp(activity, HIDDEN_PADDING_DP);
                    if (state.text.getPaddingStart() != padding) {
                        state.text.setPaddingRelative(padding, state.text.getPaddingTop(),
                                state.text.getPaddingEnd(), state.text.getPaddingBottom());
                    }
                }
                return;
            }
            if (state.hidden) restoreHidden(icon, state);

            boolean round = custom != null && MorpheSettings.roundSearchBarIcon();
            String key = custom == null ? "pin" + pin : loadedVersion + (round ? "round" : "square");
            if (!key.equals(state.key) || icon.getDrawable() != state.applied) {
                // Maps set its own again: keep that as the one to give back.
                if (icon.getDrawable() != state.applied) {
                    state.original = icon.getDrawable();
                    state.originalTint = icon.getImageTintList();
                }
                // The picture keeps its own colors.
                icon.setImageTintList(null);
                state.applied = custom == null ? activity.getDrawable(pin)
                        : new BitmapDrawable(activity.getResources(), custom);
                icon.setImageDrawable(state.applied);
                state.key = key;
            }
            if (round != state.rounded || round && !icon.getClipToOutline()) {
                setRound(icon, round);
                state.rounded = round;
            }
        } catch (Throwable t) {
            Log.e(TAG, "Search bar icon: could not update", t);
            stop(activity);
        }
    }

    private static void restoreHidden(ImageView icon, State state) {
        // Maps changes the icon's visibility while it is held hidden here, and that is not seen (GONE stays GONE):
        // the search screen has it GONE, and giving back what it was on the home screen made the pin appear there.
        // The hint beside it is shown and hidden together with it, so the hint tells what Maps wants now.
        icon.setVisibility(state.text != null ? state.text.getVisibility() : state.originalVisibility);
        if (state.text != null) {
            state.text.setPaddingRelative(state.textPaddingStart, state.text.getPaddingTop(),
                    state.text.getPaddingEnd(), state.text.getPaddingBottom());
        }
        state.hidden = false;
    }

    private static TextView hint(ImageView icon) {
        ViewGroup box = (ViewGroup) icon.getParent();
        for (int i = 0; i < box.getChildCount(); i++) {
            if (box.getChildAt(i) instanceof TextView) return (TextView) box.getChildAt(i);
        }
        return null;
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    private static void restore(ImageView icon, State state) {
        if (state.hidden) restoreHidden(icon, state);
        if (state.applied != null) {
            icon.setImageTintList(state.originalTint);
            icon.setImageDrawable(state.original);
        }
        if (state.rounded) setRound(icon, false);
        changed.remove(icon);
    }

    private static void setRound(ImageView icon, boolean round) {
        if (round) {
            icon.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            icon.setClipToOutline(true);
        } else {
            icon.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            icon.setClipToOutline(false);
        }
    }

    /** The saved picture, read again only when it changes. */
    static Bitmap picture(Context context) {
        long version = MorpheSettings.searchBarIconVersion();
        if (loaded == null || loadedVersion != version) {
            File file = file(context);
            Bitmap bitmap = file.exists() ? android.graphics.BitmapFactory.decodeFile(file.getPath()) : null;
            loaded = bitmap;
            loadedVersion = version;
        }
        return loaded;
    }

    /** The icon at the start of the search box. */
    private static ImageView icon(Activity activity) {
        View view = find(activity, "search_omnibox_text_box");
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup box = (ViewGroup) view;
        for (int i = 0; i < box.getChildCount(); i++) {
            if (box.getChildAt(i) instanceof ImageView) return (ImageView) box.getChildAt(i);
        }
        return null;
    }

    /** The home screen is the one where the search box shows its hint. */
    private static boolean isHome(Activity activity) {
        return SearchBarPosition.isHome(activity);
    }

    private static View find(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    // endregion
}
