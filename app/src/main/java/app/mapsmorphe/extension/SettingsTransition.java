package app.mapsmorphe.extension;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.PathInterpolator;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Slides between Maps' own settings pages.
 * <p>
 * Maps shows full screen pages in one of two holders, one on top of the other, and swaps them for each new page. It
 * animates a page that comes in over the map, but one full screen page replaces another at once. Here the two holders
 * are moved instead: opening a page, it comes in from the right over the one before, which moves a little to the
 * left. Going back, the page being left goes out to the right and uncovers the earlier one.
 * <p>
 * Both pages are the real ones. For that the list of the page being left keeps its rows, which Maps would take away.
 */
@SuppressWarnings("unused")
public final class SettingsTransition {
    private static final String TAG = "MorpheTransition";
    private static final long DURATION_MS = 450;
    /** The new page is not moved in sooner than this, which covers its unfinished first frames. */
    private static final long MIN_WAIT_MS = 50;
    /** The new page is moved in after this even if its layout is still changing. */
    private static final long MAX_WAIT_MS = 100;
    /** How many frames in a row the layout has to stay the same. */
    private static final int STABLE_FRAMES = 2;
    /** How far the page underneath moves, as a part of the width. */
    private static final float PARALLAX = 0.3f;

    /** A page is only moved in this soon after it was made. */
    private static final long NEW_PAGE_MS = 1000;

    /** The views of the settings pages. */
    private static final WeakHashMap<View, Page> pages = new WeakHashMap<>();
    /** The classes of the pages that lead to the one on screen, that one last. */
    private static final List<String> trail = new ArrayList<>();
    private static String creating;
    /** The move under way, if any. */
    private static Move current;

    private SettingsTransition() {
    }

    /** Injection point: a settings page is about to make its view. */
    public static void pageCreating(Object page) {
        creating = page == null ? null : page.getClass().getName();
    }

    /** Injection point: a settings page made its view. */
    public static void pageCreated(View view) {
        if (creating != null && view != null) pages.put(view, new Page(creating));
        creating = null;
    }

    /**
     * Injection point: a preference page is going away and is about to take the rows off its list.
     *
     * @return Whether the list is to keep them, so the page can still be seen while it moves out.
     */
    public static boolean keepList(View list) {
        try {
            for (ViewParent parent = list == null ? null : list.getParent(); parent instanceof View;
                    parent = parent.getParent()) {
                if (pages.containsKey((View) parent)) return true;
            }
        } catch (Throwable error) {
            Log.w(TAG, "List left to Maps", error);
        }
        return false;
    }

    /**
     * Injection point: Maps just put a full screen page into {@code incoming} and shows it without an animation.
     * The page before it is still in the other holder.
     */
    public static void pagesSwapped(ViewGroup incoming) {
        try {
            ViewParent parent = incoming.getParent();
            if (!(parent instanceof ViewGroup)) return;
            ViewGroup holders = (ViewGroup) parent;
            // The incoming holder is the one on top.
            if (holders.getChildCount() != 2 || holders.getChildAt(1) != incoming) return;
            View outgoing = holders.getChildAt(0);

            Page page = pageIn(incoming, 3);
            String to = page == null ? null : page.name;
            // The same page shown again while its move is under way.
            if (current != null && current.incoming == incoming && current.to != null && current.to.equals(to)) {
                current.keepOutgoingShown();
                return;
            }
            if (current != null) current.finish();

            Page left = pageIn(outgoing, 3);
            String from = left == null ? null : left.name;
            // The same page again (a rotation, a theme change) is not a move. Nor is Maps showing again a page that
            // was already moved in, or one that has been there a while: the other holder only has an old page then.
            if (to == null || from == null || to.equals(from) || page.moved
                    || SystemClock.uptimeMillis() - page.made > NEW_PAGE_MS) {
                return;
            }
            page.moved = true;

            int at = trail.indexOf(from);
            if (at < 0) {
                trail.clear();
                trail.add(from);
            } else {
                trail.subList(at + 1, trail.size()).clear();
            }
            at = trail.indexOf(to);
            boolean back = at >= 0;
            if (back) {
                trail.subList(at + 1, trail.size()).clear();
            } else {
                trail.add(to);
            }

            Log.i(TAG, from + " -> " + to + (back ? " (back)" : ""));
            if (!ValueAnimator.areAnimatorsEnabled()) return;
            current = new Move(holders, incoming, outgoing, to, !back);
            current.start();
        } catch (Throwable error) {
            // Never break the page over its animation.
            Log.w(TAG, "Pages left as they are", error);
            if (current != null) current.finish();
        }
    }

    /** The settings page shown under {@code view}, or null. */
    private static Page pageIn(View view, int depth) {
        Page page = pages.get(view);
        if (page != null || depth == 0 || !(view instanceof ViewGroup)) return page;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount() && page == null; i++) {
            page = pageIn(group.getChildAt(i), depth - 1);
        }
        return page;
    }

    private static final class Page {
        /** The page's class. */
        final String name;
        final long made = SystemClock.uptimeMillis();
        boolean moved;

        Page(String name) {
            this.name = name;
        }
    }

    /** One move from the page in {@code outgoing} to the page in {@code incoming}. */
    private static final class Move {
        private final ViewGroup holders;
        final View incoming;
        private final View outgoing;
        final String to;
        private final boolean forward;
        private ValueAnimator animator;
        private boolean finished;

        Move(ViewGroup holders, View incoming, View outgoing, String to, boolean forward) {
            this.holders = holders;
            this.incoming = incoming;
            this.outgoing = outgoing;
            this.to = to;
            this.forward = forward;
        }

        /** Maps has just hidden the page being left. */
        void keepOutgoingShown() {
            outgoing.setVisibility(View.VISIBLE);
        }

        void start() {
            keepOutgoingShown();
            // Going back, the page being left is the one on top.
            if (!forward) outgoing.setTranslationZ(1);
            place(0);

            long began = SystemClock.uptimeMillis();
            incoming.postOnAnimation(new Runnable() {
                private int lastLayout;
                private int stable;

                @Override
                public void run() {
                    if (finished) return;
                    try {
                        int layout = layoutOf(incoming);
                        stable = layout == lastLayout ? stable + 1 : 0;
                        lastLayout = layout;

                        long waited = SystemClock.uptimeMillis() - began;
                        if (waited < MAX_WAIT_MS && (waited < MIN_WAIT_MS || stable < STABLE_FRAMES)) {
                            place(0);
                            incoming.postOnAnimation(this);
                            return;
                        }
                        animate();
                    } catch (Throwable error) {
                        Log.w(TAG, "Move stopped", error);
                        finish();
                    }
                }
            });
        }

        private void animate() {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(DURATION_MS);
            animator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
            animator.addUpdateListener(a -> place((float) a.getAnimatedValue()));
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    finish();
                }
            });
            animator.start();
        }

        /** @param done How far the move is, from 0 to 1. */
        private void place(float done) {
            int width = holders.getWidth() > 0 ? holders.getWidth()
                    : holders.getResources().getDisplayMetrics().widthPixels;
            if (forward) {
                incoming.setTranslationX(width * (1 - done));
                outgoing.setTranslationX(-width * PARALLAX * done);
            } else {
                incoming.setTranslationX(-width * PARALLAX * (1 - done));
                outgoing.setTranslationX(width * done);
            }
        }

        /** Puts both holders back the way Maps left them. */
        void finish() {
            if (finished) return;
            finished = true;
            if (current == this) current = null;
            if (animator != null) animator.cancel();
            incoming.setTranslationX(0);
            outgoing.setTranslationX(0);
            outgoing.setTranslationZ(0);
            // Unless Maps swapped again meanwhile, and this holder now has the page on screen.
            if (holders.getChildAt(0) == outgoing) outgoing.setVisibility(View.INVISIBLE);
        }
    }

    /** Changes whenever a view below {@code view} is added, removed, resized or moved by the layout. */
    private static int layoutOf(View view) {
        int hash = view.getVisibility();
        hash = 31 * hash + view.getLeft();
        hash = 31 * hash + view.getTop();
        hash = 31 * hash + view.getRight();
        hash = 31 * hash + view.getBottom();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                hash = 31 * hash + layoutOf(group.getChildAt(i));
            }
        }
        return hash;
    }
}
