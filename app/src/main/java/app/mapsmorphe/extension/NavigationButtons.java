package app.mapsmorphe.extension;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The column of round buttons on the right of the navigation screen.
 * <p>
 * Adds a moon button that opens the power saving screen, quick report buttons and, while the location is spoofed, the
 * drive button ({@link DriveButton}), and hides the buttons turned off in Morphe settings.
 * The moon is a row of Maps' own column (a vertical LinearLayout holding one full width row per button), so it
 * moves with the other buttons and the navigation drawer slides over it like over them.
 * <p>
 * Rows are recognized by resource ids (search, route preview) and by Maps' own labels for the sound and report
 * buttons, read from Maps' resources so they match in any language. The compass is the map's own compass
 * ({@code base_compass_button}), laid over the column's empty top row.
 */
public final class NavigationButtons {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String MOON_ROW_TAG = "morphe_power_saving_row";
    /** Rows of quick report buttons are tagged with this and the report type. */
    private static final String QUICK_ROW_PREFIX = "morphe_quick_report:";
    private static final long NAVIGATION_CHECK_INTERVAL_MS = 2000;

    private enum Row { COMPASS, SEARCH, SOUND, ROUTE_PREVIEW, REPORT, OTHER }

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static Activity current;
    private static Runnable updater;
    private static ViewTreeObserver.OnPreDrawListener frameListener;
    private static ViewTreeObserver observer;
    private static boolean navigating;
    private static final Map<String, Integer> ids = new HashMap<>();
    private static final Map<View, Row> rowKinds = new WeakHashMap<>();
    private static int lastSize;
    /** Where the column's rows ended, in its parent, the last time its layout was right. */
    private static int healthyEnd, healthyKey;
    private static boolean loggedFallback;
    private static long settleUntil;
    /** The last look taken from Maps' search button, for a moon made after the phone turned. */
    private static Bitmap lastCircle;
    private static int lastMoonColor;

    /** Set by the Xposed module when its navigation buttons switch is on. */
    static volatile boolean enabled;

    public static void enable() {
        enabled = true;
    }

    static void start(Activity activity) {
        if (!enabled || !MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
        stop(current);
        current = activity;
        // Checking for navigation asks the system, so only now and then.
        updater = new Runnable() {
            @Override
            public void run() {
                if (current != activity) return;
                navigating = PowerSavingMode.isNavigating(activity);
                update(activity);
                matchColors(activity);
                handler.postDelayed(this, NAVIGATION_CHECK_INTERVAL_MS);
            }
        };
        handler.post(updater);
        // Maps rebuilds its rows now and then, so hidden buttons are hidden again right before every frame.
        View content = activity.findViewById(android.R.id.content);
        if (content != null) {
            frameListener = () -> {
                if (current == activity) update(activity);
                return true;
            };
            observer = content.getViewTreeObserver();
            observer.addOnPreDrawListener(frameListener);
        }
    }

    static void stop(Activity activity) {
        if (activity == null || activity != current) return;
        handler.removeCallbacks(updater);
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(frameListener);
        observer = null;
        frameListener = null;
        current = null;
        updater = null;
    }

    private static void update(Activity activity) {
        try {
            long now = android.os.SystemClock.uptimeMillis();
            android.content.res.Configuration configuration = activity.getResources().getConfiguration();
            int size = configuration.orientation * 100000 + configuration.screenWidthDp;
            if (size != lastSize) {
                lastSize = size;
                // Maps fades and re-draws its buttons while the phone turns: wait before copying how they look.
                settleUntil = now + 2500;
            }
            // The compass shown next to the column is the map's own compass, laid over the column's empty top row.
            // Hidden only during navigation, so the compass of the normal map stays.
            View compass = activity.findViewById(id(activity, "base_compass_button"));
            if (compass != null) {
                boolean hideCompass = navigating && !MorpheSettings.showCompassButton();
                applyHiddenBySize(compass, hideCompass);
                clipAway(compass, hideCompass);
                clipToRing(compass);
                // The badges' shadow, cast along the ring it is clipped to.
                float elevation = hideCompass ? 0 : ELEVATION_DP * activity.getResources().getDisplayMetrics().density;
                if (compass.getElevation() != elevation) compass.setElevation(elevation);
            }

            LinearLayout column = findColumn(activity);
            if (column == null) return;
            // Maps animates the column's rows appearing and disappearing. Rows hidden here change the column's
            // height every time Maps lays it out again, and an animation that is interrupted midway leaves the
            // column as tall as it was with every row showing: the buttons then float up the screen.
            if (column.getLayoutTransition() != null) column.setLayoutTransition(null);

            View routePreviewRow = null, searchRow = null, moonRow = null, reportRow = null, soundRow = null,
                    driveRow = null;
            // Whether Maps shows its buttons now, told by the rows of those that are switched on: Maps sets them all
            // GONE while a sheet such as search along route's results covers the bottom of the screen. With every
            // one of them switched off there is nothing to tell by, and the buttons added here show.
            boolean anyOn = false, anyShown = false;
            for (int i = 0; i < column.getChildCount(); i++) {
                View row = column.getChildAt(i);
                if (MOON_ROW_TAG.equals(row.getTag())) {
                    moonRow = row;
                    continue;
                }
                if (isDriveRow(row)) {
                    driveRow = row;
                    continue;
                }
                if (isQuickRow(row)) continue;
                Row kind = kind(activity, row);
                if (kind == Row.ROUTE_PREVIEW) routePreviewRow = row;
                if (kind == Row.SEARCH) searchRow = row;
                if (kind == Row.REPORT) reportRow = row;
                if (kind == Row.SOUND) soundRow = row;
                applyHidden(row, kind != Row.OTHER && !shown(kind));
                if (kind != Row.OTHER && shown(kind)) {
                    anyOn = true;
                    if (row.getVisibility() == View.VISIBLE) anyShown = true;
                }
            }
            boolean mapsShowsButtons = !anyOn || anyShown;

            keepColumnAtBottom(activity, column);
            clipButtons(activity, column);
            GlowRemover.update(activity, true);

            // The round buttons added here copy the look and place of one of Maps' own, whichever shows.
            View template = measurableRow(activity, searchRow, routePreviewRow, reportRow, soundRow);
            // What the column has room for beyond Maps' own buttons: the moon first, then the quick report buttons.
            int extras = Integer.MAX_VALUE;
            if (template != null) {
                int capacity = rowCapacity(activity, column, template);
                if (capacity != Integer.MAX_VALUE) extras = Math.max(0, capacity - stockRows(column));
            }
            boolean driveOn = MorpheSettings.showDriveButton() && LocationSpoof.onDrive();
            int taken = driveOn ? 1 : 0;
            boolean moonOn = navigating && MorpheSettings.powerSavingButton() && extras >= taken + 1;
            if (moonOn) taken++;
            int quickRoom = extras == Integer.MAX_VALUE ? extras : Math.max(0, extras - taken);
            syncDrive(activity, column, template, driveRow, soundRow, driveOn, mapsShowsButtons);
            syncQuickReports(activity, column, template, reportRow, quickRoom, mapsShowsButtons);
            layOutStale(column);
            boolean showMoon = moonOn && mapsShowsButtons;

            if (moonRow == null) {
                if (!showMoon || template == null) return;
                moonRow = createMoonRow(activity, template);
                if (moonRow == null) return;
            }
            // Right below the route preview button, or at the bottom of the buttons.
            int target = routePreviewRow != null ? column.indexOfChild(routePreviewRow) + 1 : -1;
            int index = column.indexOfChild(moonRow);
            if (index < 0 || (target >= 0 && index != target && index != target - 1)) {
                if (index >= 0) column.removeView(moonRow);
                int at = routePreviewRow != null ? column.indexOfChild(routePreviewRow) + 1 : column.getChildCount() - 1;
                column.addView(moonRow, Math.max(0, at));
            }
            // Turned off it is GONE; hidden with Maps' buttons it keeps its room, like the quick report buttons.
            int visibility = !moonOn ? View.GONE : mapsShowsButtons ? View.VISIBLE : View.INVISIBLE;
            if (moonRow.getVisibility() != visibility) {
                moonRow.setVisibility(visibility);
            }
            if (showMoon && template != null) alignMoon(activity, template, moonRow);
        } catch (Throwable t) {
            Log.e(TAG, "Navigation buttons: could not update", t);
        }
    }

    // region No glow, and the buttons' edge in line with the dock

    /** A button's drawn ring is this much of the square it is drawn in; the rest is Maps' soft glow. */
    private static final float RING_RATIO = 0.875f;
    /** The ring is about 2 px thick at the edge of that: the buttons are clipped this much inside it, which leaves it out. */
    private static final float RING_CUT_PX = 3f;
    /**
     * The elevation of the badges under the search bar (Maps' chips): the round buttons here cast that shadow in place
     * of Maps' glow, like the other floating pieces.
     */
    static final float ELEVATION_DP = 3f;

    private static final android.view.ViewOutlineProvider RING = new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View view, android.graphics.Outline outline) {
            float side = Math.min(view.getWidth(), view.getHeight());
            float inset = side * (1 - RING_RATIO) / 2f + RING_CUT_PX;
            outline.setOval(Math.round((view.getWidth() - side) / 2f + inset), Math.round((view.getHeight() - side) / 2f + inset),
                    Math.round((view.getWidth() + side) / 2f - inset), Math.round((view.getHeight() + side) / 2f - inset));
        }
    };

    /** Clips a button to its ring, which leaves out the glow Maps draws around it. Its shadow follows the ring too. */
    private static void clipToRing(View button) {
        if (button.getOutlineProvider() != RING || !button.getClipToOutline()) {
            button.setOutlineProvider(RING);
            button.setClipToOutline(true);
        }
    }

    /** The view that is a row's round button: the one with the ring, or null for a row that has none. */
    private static View buttonOf(Activity activity, View row) {
        if (isOwnRow(row) && row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0) {
            return ((ViewGroup) row).getChildAt(0);
        }
        View icon = fabIconOf(activity, fabOf(activity, row));
        if (icon != null) return icon;
        return findSoundButton(activity, row);
    }

    private static View findSoundButton(Activity activity, View view) {
        if (hasOwnLabel(activity, view, "MUTE_BUTTON_MUTE_SELECTED_CONTENT_DESCRIPTION",
                "MUTE_BUTTON_UNMUTED_SELECTED_CONTENT_DESCRIPTION", "MUTE_BUTTON_MINIMAL_SELECTED_CONTENT_DESCRIPTION")) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findSoundButton(activity, group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean hasOwnLabel(Activity activity, View view, String... stringNames) {
        CharSequence description = view.getContentDescription();
        if (description == null) return false;
        for (String name : stringNames) {
            String label = labels.get(name);
            if (label == null) {
                int string = activity.getResources().getIdentifier(name, "string", activity.getPackageName());
                label = string == 0 ? "" : activity.getString(string);
                labels.put(name, label);
            }
            if (!label.isEmpty() && label.contentEquals(description)) return true;
        }
        return false;
    }

    /** The ring of each row's button, in the row: what the row is clipped to. */
    private static final Map<View, Rect> rowRings = new WeakHashMap<>();

    private static final android.view.ViewOutlineProvider ROW_RING = new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View view, android.graphics.Outline outline) {
            Rect ring = rowRings.get(view);
            if (ring != null) outline.setOval(ring);
            else outline.setRect(0, 0, view.getWidth(), view.getHeight());
        }
    };

    /**
     * Clips each row to its button's ring, which takes off the glow Maps draws around the button whatever view of
     * the row draws it (the buttons added here are pictures of Maps' button, glow included), and has the row cast the
     * badges' shadow from the ring instead; lines the buttons' right edge up with the turn card's and the dock's. The
     * sound button opens sideways into a row of choices: its row is left whole while it is open.
     */
    private static void clipButtons(Activity activity, LinearLayout column) {
        float density = activity.getResources().getDisplayMetrics().density;
        float elevation = ELEVATION_DP * density;
        float ringRadius = 0;
        View aligned = null;
        for (int i = 0; i < column.getChildCount(); i++) {
            View row = column.getChildAt(i);
            if (row.getVisibility() == View.GONE || row.getWidth() == 0 || row.getHeight() == 0) continue;
            View button = buttonOf(activity, row);
            if (button == null || button.getWidth() == 0) continue;
            boolean open = DriveButton.isOpen(row);
            if (button.getParent() instanceof ViewGroup && !isOwnRow(row)
                    && fabIconOf(activity, fabOf(activity, row)) == null) {
                // The sound button: its parent holds a view that takes the tap and a view for each choice. Only the
                // chosen one shows while it is closed, all of them while it is open.
                ViewGroup parent = (ViewGroup) button.getParent();
                int choices = 0;
                for (int c = 0; c < parent.getChildCount(); c++) {
                    View child = parent.getChildAt(c);
                    if (child.getClass() != View.class && child.getVisibility() == View.VISIBLE) choices++;
                }
                open = choices >= 2;
            }
            if (open) {
                if (row.getClipToOutline()) {
                    row.setClipToOutline(false);
                    row.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
                    row.setElevation(0);
                }
            } else {
                Rect rect = new Rect(0, 0, button.getWidth(), button.getHeight());
                if (row != button && row instanceof ViewGroup) ((ViewGroup) row).offsetDescendantRectToMyCoords(button, rect);
                float side = Math.min(rect.width(), rect.height());
                int radius = Math.round(side * RING_RATIO / 2f - RING_CUT_PX);
                Rect ring = new Rect(rect.centerX() - radius, rect.centerY() - radius, rect.centerX() + radius,
                        rect.centerY() + radius);
                if (!ring.equals(rowRings.get(row))) {
                    rowRings.put(row, ring);
                    row.invalidateOutline();
                }
                if (row.getOutlineProvider() != ROW_RING || !row.getClipToOutline()) {
                    row.setOutlineProvider(ROW_RING);
                    row.setClipToOutline(true);
                }
                if (row.getElevation() != elevation) row.setElevation(elevation);
            }
            if (aligned == null) {
                aligned = button;
                ringRadius = Math.min(button.getWidth(), button.getHeight()) * RING_RATIO / 2f - RING_CUT_PX;
            }
        }

        // Right edge: the ring's, in line with the turn card's and the dock's, which are 8 dp from the screen's edge.
        float shiftX = 0;
        if (aligned != null && MorpheSettings.floatingNavigationDock()
                && activity.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            int[] at = new int[2];
            aligned.getLocationOnScreen(at);
            float centerX = at[0] - column.getTranslationX() + aligned.getWidth() / 2f;
            float wanted = column.getRootView().getWidth() - NavigationDock.gaps(column)[0];
            shiftX = wanted - (centerX + ringRadius);
            if (Math.abs(shiftX) > 40 * density) shiftX = 0;
        }
        if (column.getTranslationX() != shiftX) column.setTranslationX(shiftX);
        columnShiftX = shiftX;
        View compass = activity.findViewById(id(activity, "base_compass_button"));
        if (compass != null && compass.getTranslationX() != shiftX) compass.setTranslationX(shiftX);
    }

    private static float columnShiftX;

    // endregion

    private static boolean isQuickRow(View row) {
        return row.getTag() instanceof String && ((String) row.getTag()).startsWith(QUICK_ROW_PREFIX);
    }

    private static boolean isDriveRow(View row) {
        return DriveButton.ROW_TAG.equals(row.getTag());
    }

    /** A row added here, not one of Maps' own. */
    private static boolean isOwnRow(View row) {
        return MOON_ROW_TAG.equals(row.getTag()) || isQuickRow(row) || isDriveRow(row);
    }

    /**
     * The drive button, right under the sound button, while the location is spoofed and navigation has a route. Hidden
     * with Maps' own buttons, like the quick report buttons.
     */
    private static void syncDrive(Activity activity, LinearLayout column, View template, View row, View soundRow,
            boolean on, boolean mapsShowsButtons) {
        if (!on) {
            if (row != null) {
                column.removeView(row);
                column.requestLayout();
            }
            return;
        }
        boolean changed = false;
        if (row == null) {
            if (!mapsShowsButtons || template == null) return;
            int size = Math.round(24 * activity.getResources().getDisplayMetrics().density);
            row = createButtonRow(activity, template, DriveButton.ROW_TAG, "Start the drive", new DriveButton.Icon(size),
                    DriveButton::toggle);
            if (row == null) return;
            DriveButton.attach(activity, row);
            changed = true;
        }
        int index = column.indexOfChild(row);
        int sound = soundRow == null ? -1 : column.indexOfChild(soundRow);
        // Under the sound button, or at the bottom of the buttons, above the spacer that ends the column.
        if (index < 0 || (sound >= 0 && index != sound + 1)) {
            if (index >= 0) column.removeView(row);
            sound = soundRow == null ? -1 : column.indexOfChild(soundRow);
            column.addView(row, sound >= 0 ? sound + 1 : Math.max(0, column.getChildCount() - 1));
            changed = true;
        }
        int visibility = mapsShowsButtons ? View.VISIBLE : View.INVISIBLE;
        if (row.getVisibility() != visibility) row.setVisibility(visibility);
        if (template != null) alignMoon(activity, template, row);
        if (changed) column.requestLayout();

        View button = ((ViewGroup) row).getChildAt(0);
        ViewGroup.LayoutParams params = button.getLayoutParams();
        if (params instanceof FrameLayout.LayoutParams && params.width > 0) {
            int ring = Math.round(params.width * RING_RATIO / 2f - RING_CUT_PX) * 2;
            int margin = ((FrameLayout.LayoutParams) params).getMarginEnd() + (params.width - ring) / 2;
            DriveButton.update(activity, row, ring, margin, discColor(activity));
        }
    }

    /** The round button inside one of Maps' rows: search, route preview and add a report share one structure. */
    private static View fabOf(Activity activity, View row) {
        View fab = row.findViewById(id(activity, "nav_search_fab_button"));
        if (fab == null) fab = row.findViewById(id(activity, "nav_overview_fab"));
        if (fab == null) fab = row.findViewById(id(activity, "nav_report_incident_fab_button"));
        return fab;
    }

    /** The button's circle and ring: the {@code fab_icon} view of the fab, or the fab itself. */
    private static View fabIconOf(Activity activity, View fab) {
        View icon = fab == null ? null : fab.findViewById(id(activity, "fab_icon"));
        return icon != null ? icon : fab;
    }

    /** The first of these rows whose button has a size: one that shows, so its look and place can be copied. */
    private static View measurableRow(Activity activity, View... rows) {
        for (View row : rows) {
            // A row hidden here keeps its old size until the next layout: only one that shows can be copied.
            if (row == null || row.getWidth() == 0 || row.getVisibility() != View.VISIBLE) continue;
            View icon = buttonOf(activity, row);
            if (icon != null && icon.getWidth() > 0) return row;
        }
        return null;
    }

    /** Said once: some of the chosen quick report buttons don't fit. */
    private static boolean toldAboutRoom;

    /**
     * How many rows the column holds: Maps lays the column out from the bottom up, and a row that goes past the turn
     * card gets no room at all (and the others shift). The room is what lies between the turn card and the column's
     * bottom, in rows of the size the visible ones are spaced at.
     *
     * @return The number of rows, or a large number if it can't be told.
     */
    private static int rowCapacity(Activity activity, LinearLayout column, View template) {
        View card = activity.findViewById(id(activity, "step_instruction_container"));
        if (card == null || !card.isShown() || card.getHeight() == 0) return Integer.MAX_VALUE;
        int[] at = new int[2];
        card.getLocationOnScreen(at);
        int cardBottom = at[1] + card.getHeight();
        // The card of the step after it ("Then ..."), when it shows, hangs below the turn card.
        View next = activity.findViewById(id(activity, "next_step_instruction_container"));
        if (next != null && next.isShown() && next.getHeight() > 0) {
            next.getLocationOnScreen(at);
            cardBottom = Math.max(cardBottom, at[1] + next.getHeight());
        }
        column.getLocationOnScreen(at);
        int columnBottom = Math.round(at[1] - column.getTranslationY()) + column.getHeight();
        // The rows' spacing: from one visible row to the next.
        int step = 0;
        View previous = null;
        for (int i = 0; i < column.getChildCount(); i++) {
            View row = column.getChildAt(i);
            // Maps ends the column with a spacer that has a height and no width: not a button.
            if (row.getVisibility() != View.VISIBLE || row.getHeight() == 0 || row.getWidth() == 0) continue;
            if (previous != null) step = row.getTop() - previous.getTop();
            previous = row;
        }
        ViewGroup.LayoutParams params = template.getLayoutParams();
        int height = Math.max(template.getHeight(), 1);
        if (step <= 0 && params instanceof ViewGroup.MarginLayoutParams) {
            step = height + ((ViewGroup.MarginLayoutParams) params).topMargin
                    + ((ViewGroup.MarginLayoutParams) params).bottomMargin;
        }
        if (step <= 0) return Integer.MAX_VALUE;
        // The last row has no spacing after it, and a little air is left under the turn card.
        int room = columnBottom - cardBottom - dp(activity, 4);
        return Math.max(1, (room + (step - height)) / step);
    }

    /**
     * The rows of Maps' own buttons that are turned on, by what is asked for them rather than the size they got: a row
     * that did not fit has none. The spacer that ends the column has no width asked for.
     */
    private static int stockRows(LinearLayout column) {
        int count = 0;
        for (int i = 0; i < column.getChildCount(); i++) {
            View row = column.getChildAt(i);
            if (isOwnRow(row) || row.getVisibility() != View.VISIBLE) continue;
            ViewGroup.LayoutParams params = row.getLayoutParams();
            if (params != null && params.width != 0 && params.height != 0) count++;
        }
        return count;
    }

    /** The report types that have a button of their own now, in the order of the choice list. */
    private static void syncQuickReports(Activity activity, LinearLayout column, View template, View reportRow, int room,
            boolean mapsShowsButtons) {
        java.util.Set<String> chosen = navigating && MapReports.patched()
                ? MorpheSettings.quickReportTypes() : java.util.Collections.<String>emptySet();
        // As many as the column has room for, after the buttons Maps and the moon show.
        java.util.Set<String> wanted = chosen;
        if (!chosen.isEmpty() && template != null) {
            int allowed = room;
            if (allowed < chosen.size()) {
                wanted = new java.util.HashSet<>();
                for (String[] choice : MapReports.quickChoices()) {
                    if (wanted.size() < allowed && chosen.contains(choice[0])) wanted.add(choice[0]);
                }
                if (!toldAboutRoom) {
                    toldAboutRoom = true;
                    android.widget.Toast.makeText(activity, "Only " + allowed + " quick report button"
                            + (allowed == 1 ? " fits" : "s fit") + " with the other buttons. Turn one off for more.",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            }
        }
        Map<String, View> existing = new HashMap<>();
        boolean changed = false;
        for (int i = column.getChildCount() - 1; i >= 0; i--) {
            View row = column.getChildAt(i);
            if (!isQuickRow(row)) continue;
            String type = ((String) row.getTag()).substring(QUICK_ROW_PREFIX.length());
            if (wanted.contains(type)) existing.put(type, row);
            else {
                column.removeView(row);
                changed = true;
            }
        }
        if (wanted.isEmpty() || template == null) {
            // No template while Maps hides all of its buttons: the rows there are hidden with them all the same.
            for (View row : existing.values()) {
                int visibility = mapsShowsButtons ? View.VISIBLE : View.INVISIBLE;
                if (row.getVisibility() != visibility) row.setVisibility(visibility);
            }
            if (changed) column.requestLayout();
            return;
        }
        int at = reportRow != null ? column.indexOfChild(reportRow) + 1 : column.getChildCount();
        for (String[] choice : MapReports.quickChoices()) {
            String type = choice[0];
            if (!wanted.contains(type)) continue;
            View row = existing.get(type);
            if (row == null) {
                row = createButtonRow(activity, template, QUICK_ROW_PREFIX + type, MapReports.quickLabel(activity, type),
                        MapReports.quickIcon(activity, type), () -> MapReports.quickReport(activity, type));
                if (row == null) continue;
                column.addView(row, Math.min(at, column.getChildCount()));
                changed = true;
            } else if (column.indexOfChild(row) != at) {
                column.removeView(row);
                column.addView(row, Math.min(at, column.getChildCount()));
                changed = true;
            }
            // Hidden with Maps' own buttons, so none is left half under a sheet that covers them. INVISIBLE, not GONE:
            // Maps keeps as many rows showing while it hides its buttons (an empty one takes their place), and the
            // column it measured without a row is not measured again when the row comes back, which leaves the row
            // below the column, under the dock.
            int visibility = mapsShowsButtons ? View.VISIBLE : View.INVISIBLE;
            if (row.getVisibility() != visibility) row.setVisibility(visibility);
            alignMoon(activity, template, row);
            at++;
        }
        // Maps lays the column out itself: a row added after it was laid out has no size until it is asked again.
        if (changed) column.requestLayout();
    }

    /** Where the column's rows end, in its own coordinates: the bottom of the lowest row that shows. */
    private static int rowsBottom(LinearLayout column) {
        int bottom = 0;
        for (int i = 0; i < column.getChildCount(); i++) {
            View row = column.getChildAt(i);
            if (row.getVisibility() != View.GONE && row.getWidth() > 0) bottom = Math.max(bottom, row.getBottom());
        }
        return bottom;
    }

    /**
     * Keeps the buttons where they belong, at the bottom of the column.
     * <p>
     * The column's rows are laid out from its top, and its height is meant to be that of the rows that show, which
     * is how it sits just above the footer. While the phone turns, or a sheet comes up, Maps shows every row and
     * lays the column out that way, and the rows hidden here leave their room empty: the buttons float up the
     * screen, and for as long as Maps keeps showing the rows again nothing lays the column out right. Rather than
     * waiting for that, the column is moved down by the empty room, which puts the buttons where they belong
     * whatever the layout says. Only portrait is looked after: in landscape the column is legitimately taller
     * than its rows.
     */
    /** How often each row whose layout is stale has been laid out again. */
    private static final Map<View, Integer> relayouts = new WeakHashMap<>();
    private static final int MOST_RELAYOUTS = 3;

    /**
     * Lays the column out again where a button added here was left without a size, or at an old one. Android drops a
     * layout request made while an earlier one is still marked pending, as happens when Maps is switched back to: the
     * row added or resized then would stay invisible, or small and out of line, until navigation is restarted. Marking
     * every view up to the window makes the new request reach it. A row that still doesn't get its size has no room, and
     * is left alone after a few tries.
     */
    private static void layOutStale(LinearLayout column) {
        if (column.getWidth() == 0 || column.isInLayout()) return;
        for (int i = 0; i < column.getChildCount(); i++) {
            View row = column.getChildAt(i);
            if (!isOwnRow(row) || row.getVisibility() == View.GONE || !(row instanceof ViewGroup)) continue;
            View button = ((ViewGroup) row).getChildAt(0);
            ViewGroup.LayoutParams asked = button == null ? null : button.getLayoutParams();
            if (asked == null) continue;
            if (row.getWidth() > 0 && row.getHeight() > 0 && button.getWidth() == asked.width
                    && button.getHeight() == asked.height) {
                relayouts.remove(row);
                continue;
            }
            Integer tries = relayouts.get(row);
            if (tries != null && tries >= MOST_RELAYOUTS) continue;
            relayouts.put(row, tries == null ? 1 : tries + 1);
            // Not now: this runs before a frame is drawn, after its layout.
            column.post(() -> {
                button.forceLayout();
                for (View view = row; view != null;
                        view = view.getParent() instanceof View ? (View) view.getParent() : null) {
                    view.forceLayout();
                }
                column.getRootView().requestLayout();
            });
        }
    }

    private static void keepColumnAtBottom(Activity activity, LinearLayout column) {
        int shift = 0;
        if (activity.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            int rows = rowsBottom(column);
            // Where the rows end on the screen, as the layout has them (the column's own shift left out).
            int end = column.getTop() + rows;
            // Rows end a few pixels short of the column's bottom when it is laid out right.
            int empty = column.getHeight() - rows - dp(activity, 4);
            android.content.res.Configuration configuration = activity.getResources().getConfiguration();
            int key = configuration.screenWidthDp * 10000 + configuration.screenHeightDp;
            if (rows > 0 && empty <= dp(activity, 20)) {
                // Laid out right: this is where the buttons belong.
                healthyEnd = end;
                healthyKey = key;
            } else if (rows > 0 && healthyEnd != 0 && healthyKey == key) {
                // The layout is wrong, and Maps may lay it out one wrong way and another with every frame: the
                // buttons go where they last were right, whichever it is.
                shift = healthyEnd - end;
            } else if (rows > 0 && empty > dp(activity, 20)) {
                // The layout has been wrong since navigation began (Maps shows every row again before each frame, so
                // it was never seen right): the column's bottom is where its last button belongs, so the rows are
                // moved down by the room left empty under them.
                shift = empty;
                if (!loggedFallback) {
                    loggedFallback = true;
                    Log.d(TAG, "Navigation buttons: never laid out right, moved down by " + empty + " px");
                }
            }
        }
        // The dock moved down: the buttons keep the same distance from it.
        shift += NavigationDock.columnShift();
        baseShift = shift;
        baseColumn = new java.lang.ref.WeakReference<>(column);
        // The media panel lifts this column above its card (MediaPanel): both are added, whichever is written last.
        float total = shift + MediaPanel.liftOf(column);
        if (column.getTranslationY() != total) {
            if (shift != 0 && column.getTranslationY() == 0) {
                Log.d(TAG, "Navigation buttons: the column is " + column.getHeight() + " px tall for its rows, moved by "
                        + shift + " px");
            }
            column.setTranslationY(total);
        }
    }

    private static float baseShift;
    private static java.lang.ref.WeakReference<View> baseColumn = new java.lang.ref.WeakReference<>(null);

    /** The shift that keeps {@code column} at the bottom, when it is the button column (zero for any other view). */
    static float baseShiftOf(View column) {
        return column != null && column == baseColumn.get() ? baseShift : 0;
    }

    /**
     * Puts the moon right under the search button, whatever its first guess was. The moon is placed when it is made,
     * which can be while Maps still lays the screen out after the phone turned.
     */
    private static void alignMoon(Activity activity, View searchRow, View moonRow) {
        if (!(moonRow instanceof ViewGroup) || ((ViewGroup) moonRow).getChildCount() == 0) return;
        View button = ((ViewGroup) moonRow).getChildAt(0);
        View fab = buttonOf(activity, searchRow);
        if (fab == null || fab.getWidth() == 0 || searchRow.getWidth() == 0) return;
        ViewGroup.LayoutParams params = button.getLayoutParams();
        if (!(params instanceof FrameLayout.LayoutParams)) return;
        int[] rowLocation = new int[2], fabLocation = new int[2];
        searchRow.getLocationInWindow(rowLocation);
        fab.getLocationInWindow(fabLocation);
        int margin = Math.max(0, rowLocation[0] + searchRow.getWidth() - (fabLocation[0] + fab.getWidth()));
        // The buttons are not the same size upright and sideways: the moon takes the search button's size as it is.
        int size = Math.min(fab.getWidth(), fab.getHeight());
        FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) params;
        boolean changed = false;
        if (Math.abs(layout.getMarginEnd() - margin) > 1) {
            layout.setMarginEnd(margin);
            changed = true;
        }
        if (layout.width != size || layout.height != size) {
            layout.width = size;
            layout.height = size;
            changed = true;
        }
        if (changed) {
            button.setLayoutParams(layout);
        }
        ViewGroup group = (ViewGroup) button;
        for (int i = 0; i < group.getChildCount(); i++) {
            ViewGroup.LayoutParams child = group.getChildAt(i).getLayoutParams();
            if (child.width != size || child.height != size) {
                child.width = size;
                child.height = size;
                group.getChildAt(i).setLayoutParams(child);
            }
        }
    }

    private static boolean shown(Row kind) {
        switch (kind) {
            case COMPASS: return MorpheSettings.showCompassButton();
            case SEARCH: return MorpheSettings.showSearchButton();
            case SOUND: return MorpheSettings.showSoundButton();
            case ROUTE_PREVIEW: return MorpheSettings.showRoutePreviewButton();
            case REPORT: return MorpheSettings.showReportButton();
            default: return true;
        }
    }

    /** Rows hidden here, so they can be shown again when their switch is turned back on. */
    private static final Map<View, Boolean> hiddenRows = new WeakHashMap<>();

    /** A hidden row's own height and margins, which it gets back when it is shown again. */
    private static final Map<View, int[]> rowSizes = new WeakHashMap<>();

    /**
     * Hides a row, or shows it again if it was hidden here. Rows Maps hides itself are left alone.
     * <p>
     * A hidden row is also given no height and no margins. Maps shows its rows again now and then, most of all
     * while the phone turns, and the column is measured before this hides them once more: with their full size
     * the column is as tall as with every button showing, and its buttons float up the screen for as long as it
     * takes for another layout to come.
     */
    private static void applyHidden(View row, boolean hide) {
        ViewGroup.LayoutParams params = row.getLayoutParams();
        if (hide) {
            // A row that is GONE is not drawn, so hiding one needs no new frame: only its layout is stale.
            if (row.getVisibility() != View.GONE) row.setVisibility(View.GONE);
            hiddenRows.put(row, Boolean.TRUE);
            if (params instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) params;
                if (layout.height != 0 || layout.topMargin != 0 || layout.bottomMargin != 0) {
                    // Maps gave the row its size (again).
                    rowSizes.put(row, new int[]{layout.height, layout.topMargin, layout.bottomMargin});
                    layout.height = 0;
                    layout.topMargin = 0;
                    layout.bottomMargin = 0;
                    row.setLayoutParams(layout);
                }
            }
        } else if (hiddenRows.remove(row) != null) {
            int[] size = rowSizes.remove(row);
            if (size != null && params instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) params;
                layout.height = size[0];
                layout.topMargin = size[1];
                layout.bottomMargin = size[2];
                row.setLayoutParams(layout);
            }
            row.setVisibility(View.VISIBLE);
        }
    }

    /**
     * Draws nothing of a view while it is hidden, whatever Maps does to its layout. Maps puts the compass's size
     * back many times a second, most of all while the phone turns, and each time one frame is drawn before it can
     * be sized to nothing again; a view clipped to an empty rectangle shows nothing in that frame either.
     */
    private static void clipAway(View view, boolean hide) {
        Rect clip = view.getClipBounds();
        if (hide) {
            if (clip == null || !clip.isEmpty()) view.setClipBounds(new Rect());
        } else if (clip != null && clip.isEmpty()) {
            view.setClipBounds(null);
        }
    }

    /** The compass's own size and margins, which it gets back when it is shown again. */
    private static final Map<View, int[]> compassSizes = new WeakHashMap<>();

    /**
     * Hides a view by giving it no size, leaving its visibility to Maps. The map's compass is shown by Maps again
     * with every frame, and hiding it again each time asked for a new layout every frame.
     */
    private static void applyHiddenBySize(View view, boolean hide) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) {
            applyHidden(view, hide);
            return;
        }
        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
        if (hide) {
            if (layout.width != 0 || layout.height != 0 || layout.leftMargin != 0 || layout.topMargin != 0
                    || layout.rightMargin != 0 || layout.bottomMargin != 0) {
                compassSizes.put(view, new int[]{layout.width, layout.height, layout.leftMargin, layout.topMargin,
                        layout.rightMargin, layout.bottomMargin});
                layout.width = 0;
                layout.height = 0;
                layout.setMargins(0, 0, 0, 0);
                view.setLayoutParams(layout);
            }
        } else {
            int[] size = compassSizes.remove(view);
            if (size != null) {
                layout.width = size[0];
                layout.height = size[1];
                layout.setMargins(size[2], size[3], size[4], size[5]);
                view.setLayoutParams(layout);
            }
        }
    }

    private static LinearLayout findColumn(Activity activity) {
        View search = activity.findViewById(id(activity, "nav_search_fab_button"));
        if (search == null) search = activity.findViewById(id(activity, "nav_overview_fab"));
        // Hidden buttons are still in the layout, so this also works while the search button is turned off.
        ViewParent parent = search == null ? null : search.getParent();
        while (parent instanceof View) {
            if (parent instanceof LinearLayout && ((LinearLayout) parent).getOrientation() == LinearLayout.VERTICAL
                    && ((LinearLayout) parent).getChildCount() >= 4) {
                return (LinearLayout) parent;
            }
            parent = parent.getParent();
        }
        return null;
    }

    private static Row kind(Activity activity, View row) {
        Row known = rowKinds.get(row);
        if (known != null && known != Row.OTHER) return known;
        Row kind = Row.OTHER;
        if (row.findViewById(id(activity, "base_compass_button")) != null) kind = Row.COMPASS;
        else if (row.findViewById(id(activity, "nav_search_fab_button")) != null) kind = Row.SEARCH;
        else if (row.findViewById(id(activity, "nav_overview_fab")) != null) kind = Row.ROUTE_PREVIEW;
        else if (hasLabel(activity, row, "ADD_REPORT_TITLE")) kind = Row.REPORT;
        else if (hasLabel(activity, row, "MUTE_BUTTON_MUTE_SELECTED_CONTENT_DESCRIPTION",
                "MUTE_BUTTON_UNMUTED_SELECTED_CONTENT_DESCRIPTION", "MUTE_BUTTON_MINIMAL_SELECTED_CONTENT_DESCRIPTION")) {
            kind = Row.SOUND;
        }
        rowKinds.put(row, kind);
        return kind;
    }

    private static final Map<String, String> labels = new HashMap<>();

    private static boolean hasLabel(Activity activity, View view, String... stringNames) {
        CharSequence description = view.getContentDescription();
        if (description != null) {
            for (String name : stringNames) {
                String label = labels.get(name);
                if (label == null) {
                    int string = activity.getResources().getIdentifier(name, "string", activity.getPackageName());
                    label = string == 0 ? "" : activity.getString(string);
                    labels.put(name, label);
                }
                if (!label.isEmpty() && label.contentEquals(description)) return true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasLabel(activity, group.getChildAt(i), stringNames)) return true;
            }
        }
        return false;
    }

    private static int id(Activity activity, String name) {
        Integer cached = ids.get(name);
        if (cached == null) {
            cached = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
            ids.put(name, cached);
        }
        return cached;
    }

    /**
     * A row laid out like the search button's row, with the moon where the search button is.
     */
    private static View createMoonRow(Activity activity, View templateRow) {
        MoonDrawable moonDrawable = new MoonDrawable(0xFF1F1F1F, dp(activity, 24));
        View row = createButtonRow(activity, templateRow, MOON_ROW_TAG, "Power saving mode", moonDrawable, () -> {
            try {
                PowerSavingMode.openScreen(activity);
            } catch (Throwable t) {
                Log.e(TAG, "Power saving button: could not open the power saving screen", t);
            }
        });
        return row;
    }

    /**
     * A row laid out like the template row (one of Maps' own), with a round button of the same size and look where
     * its button is: Maps' circle underneath, {@code icon} on top.
     */
    private static View createButtonRow(Activity activity, View templateRow, String tag, String description,
                                        Drawable icon, Runnable onClick) {
        View fab = buttonOf(activity, templateRow);
        if (fab == null || fab.getWidth() == 0 || icon == null) return null;

        int size = Math.min(fab.getWidth(), fab.getHeight());
        int[] rowLocation = new int[2], fabLocation = new int[2];
        templateRow.getLocationInWindow(rowLocation);
        fab.getLocationInWindow(fabLocation);
        int endMargin = rowLocation[0] + templateRow.getWidth() - (fabLocation[0] + fab.getWidth());

        FrameLayout row = new FrameLayout(activity);
        row.setTag(tag);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setLayoutParams(new LinearLayout.LayoutParams((LinearLayout.LayoutParams) templateRow.getLayoutParams()));
        // A template Maps hides here has no height or margins: the row gets the size of the button instead.
        LinearLayout.LayoutParams rowParams = (LinearLayout.LayoutParams) row.getLayoutParams();
        int[] size0 = rowSizes.get(templateRow);
        if (size0 != null && rowParams.height == 0) {
            rowParams.height = size0[0];
            rowParams.topMargin = size0[1];
            rowParams.bottomMargin = size0[2];
        }

        // Maps' circle image underneath, the icon on top.
        FrameLayout button = new FrameLayout(activity);
        button.setContentDescription(description);
        button.setClipChildren(false);
        button.setClipToPadding(false);
        ImageView circle = new ImageView(activity);
        GradientDrawable fallback = new GradientDrawable();
        fallback.setShape(GradientDrawable.OVAL);
        fallback.setColor(0xFFFFFFFF);
        circle.setImageDrawable(fallback);
        button.addView(circle, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER);
        image.setImageDrawable(icon);
        button.addView(image, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        button.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
            onClick.run();
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.END | Gravity.CENTER_VERTICAL);
        params.setMarginEnd(Math.max(0, endMargin));
        row.addView(button, params);

        // A button made now, say after the phone turned, starts with the look it had, not a plain white circle.
        if (lastCircle != null && icon instanceof TintedIcon) ((TintedIcon) icon).setColor(lastMoonColor);
        if (lastCircle != null) {
            circle.setScaleType(ImageView.ScaleType.FIT_XY);
            circle.setImageDrawable(new BitmapDrawable(activity.getResources(), lastCircle));
        }
        matchColors(activity, button);
        return row;
    }

    /**
     * A plain disc in the color of the dock, for a button made while none of Maps' own round buttons shows to copy
     * the look of (only the compass and the sound button are turned on). The disc is clipped to the ring like the
     * others, so it has no glow or outline either.
     */
    private static void solidDisc(Activity activity, View button) {
        if (!(button instanceof ViewGroup) || ((ViewGroup) button).getChildCount() < 2) return;
        ImageView circle = (ImageView) ((ViewGroup) button).getChildAt(0);
        int color = discColor(activity);
        if (Integer.valueOf(color).equals(circle.getTag())) return;
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(color);
        circle.setScaleType(ImageView.ScaleType.FIT_XY);
        circle.setImageDrawable(disc);
        circle.setTag(color);
        Drawable drawn = ((ImageView) ((ViewGroup) button).getChildAt(1)).getDrawable();
        if (drawn instanceof TintedIcon) ((TintedIcon) drawn).setColor(Color.luminance(color) < 0.5f ? 0xFFE3E3E3 : 0xFF1F1F1F);
    }

    /** The navigation sheet's color as last seen. */
    private static Integer sheetColor;

    /**
     * The color of the navigation sheet, which the round buttons share: black at night, white by day. While Maps shows
     * a card in the sheet's place (a note on the route's traffic) there is no sheet, and the buttons keep its color:
     * the screen's night mode says nothing, being day in a dark navigation screen.
     */
    static int discColor(Activity activity) {
        View sheet = activity.findViewById(id(activity, "nav_sheet"));
        if (sheet != null && sheet.getBackground() instanceof GradientDrawable) {
            android.content.res.ColorStateList color = ((GradientDrawable) sheet.getBackground()).getColor();
            if (color != null) return sheetColor = color.getDefaultColor() | 0xFF000000;
        }
        if (sheetColor != null) return sheetColor;
        return SettingsStyle.isDark(activity) ? 0xFF000000 : 0xFFFFFFFF;
    }

    private static void matchColors(Activity activity) {
        LinearLayout column = findColumn(activity);
        if (column == null) return;
        for (int i = 0; i < column.getChildCount(); i++) {
            View row = column.getChildAt(i);
            if (isOwnRow(row) && row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0) {
                matchColors(activity, ((ViewGroup) row).getChildAt(0));
            }
        }
    }

    /**
     * Gives the moon the look of Maps' search button: its circle, thin ring and glow, without its icon.
     * <p>
     * Maps draws a button in layers inside its {@code fab_icon} view: a background, then a child with the circle
     * image, then a child with the icon. The first two are drawn into a picture that becomes the moon's circle.
     * It's taken again every few seconds, so the moon follows Maps between its day and night looks.
     */
    private static void matchColors(Activity activity, View button) {
        try {
            LinearLayout column = findColumn(activity);
            View search = null, icon = null;
            if (column != null) {
                for (int i = 0; i < column.getChildCount() && icon == null; i++) {
                    View row = column.getChildAt(i);
                    if (isOwnRow(row) || row.getWidth() == 0 || row.getVisibility() != View.VISIBLE) continue;
                    View candidate = fabOf(activity, row);
                    View candidateIcon = fabIconOf(activity, candidate);
                    if (candidateIcon instanceof ViewGroup && ((ViewGroup) candidateIcon).getChildCount() >= 2
                            && candidateIcon.getWidth() > 0) {
                        search = candidate;
                        icon = candidateIcon;
                    }
                }
            }
            if (!(button instanceof ViewGroup) || ((ViewGroup) button).getChildCount() < 2) return;
            if (!(icon instanceof ViewGroup) || ((ViewGroup) icon).getChildCount() < 2) {
                // None of Maps' round buttons with a picture to copy shows.
                solidDisc(activity, button);
                return;
            }
            int w = icon.getWidth(), h = icon.getHeight();
            if (w == 0 || h == 0) return;

            // Maps fades its buttons in while the phone turns: a picture of that would not have its colors.
            if (android.os.SystemClock.uptimeMillis() < settleUntil) return;
            if (search.getAlpha() < 1f || icon.getAlpha() < 1f || !search.isShown()) return;

            Bitmap picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(picture);
            Drawable background = icon.getBackground();
            if (background != null) {
                background.setBounds(0, 0, w, h);
                background.draw(canvas);
            }
            ((ViewGroup) icon).getChildAt(0).draw(canvas);

            // Nothing drawn where the button's color is: it isn't painted yet.
            if (Color.alpha(picture.getPixel(w / 2, Math.round(h * 0.3f))) < 250) {
                picture.recycle();
                return;
            }

            ImageView circle = (ImageView) ((ViewGroup) button).getChildAt(0);
            Drawable old = circle.getDrawable();
            if (old instanceof BitmapDrawable && ((BitmapDrawable) old).getBitmap().sameAs(picture)) {
                picture.recycle();
                return;
            }
            circle.setScaleType(ImageView.ScaleType.FIT_XY);
            circle.setImageDrawable(new BitmapDrawable(activity.getResources(), picture));

            // A light moon on a dark circle and the other way around.
            int fill = picture.getPixel(w / 2, Math.round(h * 0.3f)) | 0xFF000000;
            Drawable drawn = ((ImageView) ((ViewGroup) button).getChildAt(1)).getDrawable();
            if (drawn instanceof TintedIcon) {
                ((TintedIcon) drawn).setColor(Color.luminance(fill) < 0.5f ? 0xFFE3E3E3 : 0xFF1F1F1F);
            }
            lastCircle = picture;
            lastMoonColor = Color.luminance(fill) < 0.5f ? 0xFFE3E3E3 : 0xFF1F1F1F;
        } catch (Throwable t) {
            Log.w(TAG, "Power saving button: could not match the look", t);
        }
    }

    private static int dp(Activity activity, int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }

    /** An icon drawn in code, because the extension has no resources, in the color that suits its button. */
    abstract static class TintedIcon extends Drawable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int size;

        TintedIcon(int color, int size) {
            this.size = size;
            paint.setColor(color);
        }

        void setColor(int color) {
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidateSelf();
            }
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A crescent moon. */
    private static final class MoonDrawable extends TintedIcon {
        MoonDrawable(int color, int size) {
            super(color, size);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float radius = size * 0.42f;
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            Path moon = new Path();
            moon.addCircle(cx, cy, radius, Path.Direction.CW);
            Path bite = new Path();
            bite.addCircle(cx + radius * 0.55f, cy - radius * 0.45f, radius * 0.85f, Path.Direction.CW);
            moon.op(bite, Path.Op.DIFFERENCE);
            canvas.drawPath(moon, paint);
        }
    }
}
