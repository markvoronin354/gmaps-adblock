package app.mapsmorphe.extension;

import android.app.Activity;
import android.graphics.Outline;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import java.lang.ref.WeakReference;

/**
 * Maps' sliding sheets with the look of the floating navigation dock: the sheet floats with the dock's gap on every side
 * and rounded corners, at every height it is pulled to, and the map's buttons (Layers, locate, Street View) are the same
 * distance from the edges. This is the directions preview (the route with its Drive / Transit / Walk tabs and the Start
 * button) and every other sheet in the same slider: places, dropped pins and search results. Each has its own switch.
 * <p>
 * The sheet is the view around {@code content_container}, a card with a rounded top and an elevation, in a slider two
 * screens tall. It gets the gap at its sides and is clipped to a rounded rectangle that ends the gap above the bottom of
 * the screen; the content is padded by the gap at the bottom, so a list scrolls to its end inside the card and a bar at
 * the bottom of a place sheet sits in it. In the directions preview the bar with Start, Add stops and Share under the
 * sheet is a separate view: it gets the same sides and a clip whose top corners are out of sight, so the two read as one
 * card, and the card with the start and destination has the gap at its sides. The map's buttons are drawn by Compose in
 * one view over the whole screen: that view is made wider or narrower than the screen by the difference between the gap
 * and Maps' own 12 dp, which moves what is at its edges.
 */
final class DirectionsDock {
    private static final String TAG = "MapsMorphe";
    /** The distance from the screen's edge to the map's buttons that Maps draws. */
    private static final int MAPS_SPACING_DP = 12;

    private static boolean idsResolved;
    private static int tabsId, contentId, headerId, controlsId, footerId;
    private static WeakReference<View> footerRef = new WeakReference<>(null);
    private static WeakReference<View> pictureCardRef = new WeakReference<>(null);
    private static int[] footerOriginal;  // left and right padding
    private static ViewOutlineProvider footerProvider;
    private static boolean footerClips;
    /** The spacer before the first chip of the bar, and its width before it was made narrower. */
    private static WeakReference<View> chipSpacerRef = new WeakReference<>(null);
    private static int chipSpacerWidth;

    private static boolean changed;
    private static WeakReference<View> sheetRef = new WeakReference<>(null);
    private static WeakReference<View> topCardRef = new WeakReference<>(null);
    private static WeakReference<View> controlsRef = new WeakReference<>(null);
    private static int[] sheetOriginal, cardOriginal, controlsOriginal;
    /** The content of a sheet other than the directions preview, padded at the bottom, and its own bottom padding. */
    private static WeakReference<View> contentRef = new WeakReference<>(null);
    private static int contentPadding;
    private static ViewOutlineProvider originalProvider;
    private static boolean originalClips;

    /** A rounded rectangle that ends where the card ends: the gap above the bottom of the screen. */
    private static final class Card extends ViewOutlineProvider {
        int bottom, radius, width, side;
        /** Where the rounded rectangle starts in the view: above it for a bar under a sheet, whose top corners are out of sight. */
        int top;

        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(side, top, view.getWidth() - side, bottom > 0 ? bottom : view.getHeight(), radius);
        }
    }

    private static final Card CARD = new Card();
    private static final Card FOOTER = new Card();

    /** Whether this frame changed a view's layout, which only shows after the next layout pass. */
    private static boolean relaid;

    /**
     * Floats the sheet that shows, if its switch is on. Returns whether a view's layout was changed: the frame about to
     * be drawn still has the old layout (a sheet as wide as the screen), so it is better not drawn.
     */
    static boolean update(Activity activity) {
        relaid = false;
        try {
            if (!idsResolved) {
                idsResolved = true;
                String pkg = activity.getPackageName();
                tabsId = activity.getResources().getIdentifier("directions_mode_tabs", "id", pkg);
                contentId = activity.getResources().getIdentifier("content_container", "id", pkg);
                headerId = activity.getResources().getIdentifier("header_container", "id", pkg);
                controlsId = activity.getResources().getIdentifier("map_controls_container", "id", pkg);
                footerId = activity.getResources().getIdentifier("footer_container", "id", pkg);
            }
            View tabs = tabsId == 0 ? null : activity.findViewById(tabsId);
            View content = contentId == 0 ? null : activity.findViewById(contentId);
            View sheet = content != null && content.getParent() instanceof View ? (View) content.getParent() : null;
            // A sheet waiting below the screen floats too: Maps slides it in while it draws, after this has run, so it
            // has to be a card before it shows.
            boolean shown = sheet != null && sheet.isShown() && sheet.getWidth() > 0;
            boolean directions = shown && tabs != null && tabs.isShown() && tabs.getWidth() > 0;
            boolean wanted = directions ? MorpheSettings.floatingDirectionsPreview() : shown && MorpheSettings.floatingSheets();
            if (!wanted || (sheetRef.get() != null && sheetRef.get() != sheet)) {
                if (changed) restore();
                if (!wanted) return false;
            }
            float density = sheet.getResources().getDisplayMetrics().density;
            int[] gaps = NavigationDock.gaps(sheet);
            int side = gaps[0], bottomGap = gaps[1];

            // The sheet: the gap at its sides, raised by the gap, clipped above the bottom edge.
            if (!changed) {
                sheetOriginal = margins(sheet);
                originalProvider = sheet.getOutlineProvider();
                originalClips = sheet.getClipToOutline();
            }
            sheetRef = new WeakReference<>(sheet);
            changed = true;
            if (sheetOriginal != null) setMargins(sheet, side, sheetOriginal[2], sheetOriginal);
            CARD.radius = Math.round(NavigationDock.RADIUS_DP * density);
            if (sheet.getOutlineProvider() != CARD || !sheet.getClipToOutline()) {
                sheet.setOutlineProvider(CARD);
                sheet.setClipToOutline(true);
            }
            int[] at = new int[2];
            NavigationDock.settleScroll(sheet);
            sheet.getLocationOnScreen(at);
            int bottom = Math.max(0, Math.min(sheet.getRootView().getHeight() - bottomGap - at[1], sheet.getHeight()));
            if (bottom != CARD.bottom || CARD.width != sheet.getWidth()) {
                CARD.bottom = bottom;
                CARD.width = sheet.getWidth();
                sheet.invalidateOutline();
            }
            // The sheet runs on to the bottom of the screen, where the card has ended: its content ends there too.
            padContent(directions ? null : content, bottomGap);

            // The home screen keeps its own spacing for the buttons (see SearchBarPosition).
            if (SearchBarPosition.isHome(activity)) restoreControls();
            else controls(activity, side, density);
            streetViewPicture(activity, side, density);

            // A bar under the sheet (the directions preview's Start bar, the Save sheet's Unsave and Done): one card
            // with the sheet. The tab bar lives in the same container and floats on its own.
            View footer = footerId == 0 ? null : activity.findViewById(footerId);
            boolean bar = footer != null && footer.getHeight() > 0 && footer.isShown()
                    && (directions || !NavigationBar.holdsTabBar(footer));
            if (bar) floatFooter(footer, side, bottomGap, directions, -CARD.radius);
            else if (!promptFloated) restoreFooter();

            if (!directions) {
                restoreDirectionsParts();
                return relaid;
            }

            // The card with the start and the destination.
            View header = headerId == 0 ? null : activity.findViewById(headerId);
            View card = header instanceof ViewGroup ? cardIn((ViewGroup) header, 0) : null;
            if (card != null) {
                if (topCardRef.get() != card) {
                    topCardRef = new WeakReference<>(card);
                    cardOriginal = margins(card);
                }
                if (cardOriginal != null) setMargins(card, side, cardOriginal[2], cardOriginal);
            }

        } catch (Throwable t) {
            Log.e(TAG, "Directions dock: could not update", t);
        }
        return relaid;
    }

    /**
     * The bar under the sheet: as wide as the sheet, with rounded bottom corners, as one card with it. Maps' layout of
     * the whole screen ignores the margins of this bar: its contents are narrowed by padding instead, and the card
     * around them is clipped to the same width.
     */
    private static void floatFooter(View footer, int side, int bottomGap, boolean directions, int top) {
        if (footerRef.get() != footer) {
            restoreFooter();
            footerRef = new WeakReference<>(footer);
            footerOriginal = new int[]{footer.getPaddingLeft(), footer.getPaddingRight()};
            footerProvider = footer.getOutlineProvider();
            footerClips = footer.getClipToOutline();
        }
        if (footer.getPaddingLeft() != footerOriginal[0] + side || footer.getPaddingRight() != footerOriginal[1] + side) {
            footer.setPadding(footerOriginal[0] + side, footer.getPaddingTop(), footerOriginal[1] + side, footer.getPaddingBottom());
            relaid = true;
        }
        FOOTER.radius = CARD.radius;
        FOOTER.side = side;
        if (FOOTER.top != top) {
            FOOTER.top = top;
            footer.invalidateOutline();
        }
        if (footer.getOutlineProvider() != FOOTER || !footer.getClipToOutline()) {
            footer.setOutlineProvider(FOOTER);
            footer.setClipToOutline(true);
        }
        // The directions bar's row of chips starts far in, for a bar as wide as the screen.
        if (directions) narrowChipStart(footer);
        int[] footerAt = new int[2];
        footer.getLocationOnScreen(footerAt);
        int footerBottom = Math.max(1, Math.min(footer.getRootView().getHeight() - bottomGap - footerAt[1], footer.getHeight()));
        if (footerBottom != FOOTER.bottom || FOOTER.width != footer.getWidth()) {
            FOOTER.bottom = footerBottom;
            FOOTER.width = footer.getWidth();
            footer.invalidateOutline();
        }
    }

    private static void restoreFooter() {
        View footer = footerRef.get();
        if (footer != null && footerOriginal != null) {
            footer.setPadding(footerOriginal[0], footer.getPaddingTop(), footerOriginal[1], footer.getPaddingBottom());
            footer.setOutlineProvider(footerProvider != null ? footerProvider : ViewOutlineProvider.BACKGROUND);
            footer.setClipToOutline(footerClips);
        }
        footerRef = new WeakReference<>(null);
        FOOTER.bottom = 0;
    }

    private static boolean promptFloated;
    private static int promptId;

    /**
     * Navigation's prompts, such as the menu of report types: Maps shows them in the container of the bars under its
     * sheets, as a sheet across the screen with rounded top corners. They float like the dock: the gap at the sides
     * and below, rounded on every corner. Called before every frame by {@link NavigationDock}; returns whether a
     * layout was changed.
     */
    static boolean floatPrompt(Activity activity) {
        relaid = false;
        try {
            if (promptId == 0) promptId = activity.getResources().getIdentifier("navigation_prompt", "id", activity.getPackageName());
            View footer = footerId == 0 ? null : activity.findViewById(footerId);
            View prompt = footer == null || promptId == 0 ? null : footer.findViewById(promptId);
            boolean wanted = MorpheSettings.floatingNavigationDock() && prompt != null && prompt.isShown()
                    && prompt.getHeight() > 0 && !(changed && sheetOnScreen());
            if (!wanted) {
                if (promptFloated) {
                    promptFloated = false;
                    restoreFooter();
                }
                return false;
            }
            promptFloated = true;
            int[] gaps = NavigationDock.gaps(footer);
            CARD.radius = Math.round(NavigationDock.RADIUS_DP * footer.getResources().getDisplayMetrics().density);
            // The card starts where the prompt does: its own rounded top, some way down the container.
            int[] footerAt = new int[2], promptAt = new int[2];
            footer.getLocationOnScreen(footerAt);
            prompt.getLocationOnScreen(promptAt);
            floatFooter(footer, gaps[0], gaps[1], false, Math.max(0, promptAt[1] - footerAt[1]));
        } catch (Throwable t) {
            Log.e(TAG, "Directions dock: could not float a navigation prompt", t);
        }
        return relaid;
    }

    /** Whether a floating sheet shows on the screen, not only waiting below it. */
    static boolean sheetOnScreen() {
        View sheet = sheetRef.get();
        return changed && sheet != null && sheet.isShown() && CARD.bottom > 0;
    }

    /**
     * The map's buttons: their view is wider or narrower than the screen, so their 12 dp is the gap. The home screen's
     * spacing may have padded the buttons' container already, which counts toward it.
     */
    private static void controls(Activity activity, int side, float density) {
        View controls = controlsId == 0 ? null : activity.findViewById(controlsId);
        if (!(controls instanceof ViewGroup) || ((ViewGroup) controls).getChildCount() == 0) return;
        View inner = ((ViewGroup) controls).getChildAt(0);
        if (controlsRef.get() != inner) {
            if (controlsRef.get() != null && controlsOriginal != null) restoreMargins(controlsRef.get(), controlsOriginal);
            controlsRef = new WeakReference<>(inner);
            controlsOriginal = margins(inner);
        }
        int extra = side - Math.round(MAPS_SPACING_DP * density) - controls.getPaddingLeft();
        if (controlsOriginal != null) setMargins(inner, extra, controlsOriginal[2], controlsOriginal);
    }

    private static void restoreControls() {
        View inner = controlsRef.get();
        if (inner != null && controlsOriginal != null) restoreMargins(inner, controlsOriginal);
        controlsRef = new WeakReference<>(null);
    }

    /** The Street View picture is drawn a few pixels further in than the buttons: its edge on the gap too. */
    private static void streetViewPicture(Activity activity, int side, float density) {
        int pictureId = activity.getResources().getIdentifier("street_view_thumbnail", "id", activity.getPackageName());
        View picture = pictureId == 0 ? null : activity.findViewById(pictureId);
        View pictureCard = null;
        for (android.view.ViewParent up = picture == null ? null : picture.getParent(); up instanceof View && pictureCard == null; up = up.getParent()) {
            if (up.getClass().getName().endsWith("MaterialCardView")) pictureCard = (View) up;
        }
        if (pictureCard != null && pictureCard.getWidth() > 0) {
            int[] pictureAt = new int[2];
            pictureCard.getLocationOnScreen(pictureAt);
            float natural = pictureAt[0] - pictureCard.getTranslationX();
            float shift = side - natural;
            if (Math.abs(shift) > 20 * density) shift = 0;
            if (pictureCard.getTranslationX() != shift) pictureCard.setTranslationX(shift);
            pictureCardRef = new WeakReference<>(pictureCard);
        }
    }

    /** Pads a sheet's content at the bottom by the gap, or puts the padding back for null. */
    private static void padContent(View content, int bottomGap) {
        View old = contentRef.get();
        if (old != null && old != content) {
            old.setPadding(old.getPaddingLeft(), old.getPaddingTop(), old.getPaddingRight(), contentPadding);
            contentRef = new WeakReference<>(null);
        }
        if (content == null) return;
        if (contentRef.get() != content) {
            contentRef = new WeakReference<>(content);
            contentPadding = content.getPaddingBottom();
        }
        int wanted = contentPadding + bottomGap;
        if (content.getPaddingBottom() != wanted) {
            content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), wanted);
            relaid = true;
        }
    }

    /** {left, right, top} margins of a view, or null if it has none to change. */
    private static int[] margins(View view) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return null;
        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
        return new int[]{layout.leftMargin, layout.rightMargin, layout.topMargin};
    }

    /** Sets the side margins to {@code side} added to what a view had (zero added for a card that had its own). */
    private static void setMargins(View view, int side, int top, int[] original) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
        if (layout.leftMargin != side || layout.rightMargin != side || layout.topMargin != top) {
            layout.leftMargin = side;
            layout.rightMargin = side;
            layout.topMargin = top;
            view.setLayoutParams(layout);
            relaid = true;
        }
    }

    private static View cardIn(ViewGroup group, int depth) {
        if (depth > 6) return null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getClass().getName().endsWith("MaterialCardView") && child.getWidth() > 0) return child;
            if (child instanceof ViewGroup) {
                View found = cardIn((ViewGroup) child, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * The row of chips starts 37 px in from the screen's edge (a 30 px spacer and 7 px of padding), which was right
     * for a bar as wide as the screen: in the narrower card it leaves a wide gap. The spacer is made half as wide.
     */
    private static void narrowChipStart(View footer) {
        View spacer = chipSpacerRef.get();
        if (spacer == null || !spacer.isAttachedToWindow()) {
            spacer = firstSpacer(footer, 0);
            if (spacer == null || spacer.getLayoutParams() == null || spacer.getLayoutParams().width <= 0) return;
            if (chipSpacerRef.get() != spacer) {
                chipSpacerRef = new WeakReference<>(spacer);
                chipSpacerWidth = spacer.getLayoutParams().width;
            }
        }
        int wanted = chipSpacerWidth / 2;
        if (spacer.getLayoutParams().width != wanted) {
            spacer.getLayoutParams().width = wanted;
            spacer.requestLayout();
        }
    }

    private static View firstSpacer(View view, int depth) {
        if (depth > 8) return null;
        if (view instanceof android.widget.Space) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = firstSpacer(group.getChildAt(i), depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void restore() {
        changed = false;
        View sheet = sheetRef.get();
        if (sheet != null && sheetOriginal != null) {
            ViewGroup.LayoutParams params = sheet.getLayoutParams();
            if (params instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
                layout.leftMargin = sheetOriginal[0];
                layout.rightMargin = sheetOriginal[1];
                layout.topMargin = sheetOriginal[2];
                sheet.setLayoutParams(layout);
            }
            sheet.setOutlineProvider(originalProvider != null ? originalProvider : ViewOutlineProvider.BACKGROUND);
            sheet.setClipToOutline(originalClips);
        }
        padContent(null, 0);
        restoreControls();
        View pictureCard = pictureCardRef.get();
        if (pictureCard != null) pictureCard.setTranslationX(0);
        pictureCardRef = new WeakReference<>(null);
        sheetRef = new WeakReference<>(null);
        CARD.bottom = 0;
        restoreFooter();
        restoreDirectionsParts();
    }

    /** Puts back what only the directions preview changes: the start and destination card and the bar's chips. */
    private static void restoreDirectionsParts() {
        View card = topCardRef.get();
        if (card != null && cardOriginal != null) restoreMargins(card, cardOriginal);
        topCardRef = new WeakReference<>(null);
        View spacer = chipSpacerRef.get();
        if (spacer != null && chipSpacerWidth > 0 && spacer.getLayoutParams() != null) {
            spacer.getLayoutParams().width = chipSpacerWidth;
            spacer.requestLayout();
        }
        chipSpacerRef = new WeakReference<>(null);
    }

    private static void restoreMargins(View view, int[] original) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
        layout.leftMargin = original[0];
        layout.rightMargin = original[1];
        layout.topMargin = original[2];
        view.setLayoutParams(layout);
    }
}
