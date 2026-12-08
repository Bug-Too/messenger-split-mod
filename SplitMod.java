package splitmod;

import android.app.Activity;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import java.util.ArrayDeque;
import java.util.WeakHashMap;

/**
 * Lays Messenger's chat list and open conversation side by side on wide screens.
 *
 * Messenger's main screen is one FrameLayout ("host") holding several full-screen
 * FrameLayout layers. The first layer is the chat list; the last one is the open
 * conversation. Messenger hides the chat list whenever a conversation opens.
 * This class narrows the first layer, shifts the last layer to the right of it,
 * and keeps the chat list visible. Nothing here depends on Messenger's obfuscated
 * names or resource ids, so it should survive app updates unless the screen
 * structure itself changes.
 */
public final class SplitMod implements ViewTreeObserver.OnGlobalLayoutListener {
    private static final String TAG = "SplitMod";
    private static final WeakHashMap<Activity, SplitMod> ATTACHED = new WeakHashMap<>();

    /** Split only when the window is at least this wide (dp). */
    private static final int MIN_SPLIT_WIDTH_DP = 700;
    /** Chat list takes this fraction of the width, clamped to the dp range below. */
    private static final float LIST_FRACTION = 0.36f;
    private static final int LIST_MIN_DP = 280;
    private static final int LIST_MAX_DP = 440;

    private final Activity activity;
    private boolean loggedMissingHost;

    private SplitMod(Activity a) {
        activity = a;
    }

    /** Called from MainActivity.onWindowFocusChanged (the one line patched into Messenger). */
    public static void attach(Activity a) {
        try {
            synchronized (ATTACHED) {
                if (ATTACHED.containsKey(a)) return;
                SplitMod m = new SplitMod(a);
                ATTACHED.put(a, m);
                a.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(m);
                registerCallWatcher(a);
                Log.i(TAG, "attached to " + a.getClass().getName());
                m.apply();
            }
        } catch (Throwable t) {
            Log.e(TAG, "attach failed", t);
        }
    }

    @Override
    public void onGlobalLayout() {
        try {
            apply();
        } catch (Throwable t) {
            Log.e(TAG, "apply failed", t);
        }
    }

    /** Finds the FrameLayout whose children are all FrameLayout layers (at least 5 of them). */
    private ViewGroup findHost() {
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return null;
        ArrayDeque<ViewGroup> q = new ArrayDeque<>();
        q.add((ViewGroup) content);
        int seen = 0;
        while (!q.isEmpty() && seen++ < 40) {
            ViewGroup g = q.poll();
            int n = g.getChildCount();
            if (g instanceof FrameLayout && n >= 5 && g != content) {
                boolean all = true;
                for (int i = 0; i < n; i++) {
                    if (!(g.getChildAt(i) instanceof FrameLayout)) {
                        all = false;
                        break;
                    }
                }
                if (all) return g;
            }
            for (int i = 0; i < n; i++) {
                View c = g.getChildAt(i);
                if (c instanceof ViewGroup) q.add((ViewGroup) c);
            }
        }
        return null;
    }

    private void apply() {
        ViewGroup host = findHost();
        if (host == null) {
            if (!loggedMissingHost) {
                loggedMissingHost = true;
                Log.w(TAG, "layer host not found; Messenger's screen structure may have changed");
            }
            return;
        }
        int w = host.getWidth();
        if (w == 0 || host.getHeight() == 0) return;
        float d = activity.getResources().getDisplayMetrics().density;
        boolean split = w >= (int) (MIN_SPLIT_WIDTH_DP * d);

        View list = host.getChildAt(0);
        View thread = host.getChildAt(host.getChildCount() - 1);
        int listW = Math.max((int) (LIST_MIN_DP * d),
                Math.min((int) (w * LIST_FRACTION), (int) (LIST_MAX_DP * d)));

        if (split) {
            setBox(list, listW, 0);
            setBox(thread, w - listW, listW);
            if (list instanceof ViewGroup && ((ViewGroup) list).getChildCount() > 0) {
                View inbox = ((ViewGroup) list).getChildAt(0);
                if (inbox.getVisibility() != View.VISIBLE) inbox.setVisibility(View.VISIBLE);
            }
        } else {
            setBox(list, ViewGroup.LayoutParams.MATCH_PARENT, 0);
            setBox(thread, ViewGroup.LayoutParams.MATCH_PARENT, 0);
        }
    }

    private static void setBox(View v, int width, int left) {
        if (v == null) return;
        ViewGroup.LayoutParams lp0 = v.getLayoutParams();
        if (!(lp0 instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) lp0;
        if (lp.width == width && lp.leftMargin == left) return;
        lp.width = width;
        lp.leftMargin = left;
        v.setLayoutParams(lp);
    }

    // ---- Call screen ----

    private static boolean callWatcherRegistered;

    private static void registerCallWatcher(Activity a) {
        if (callWatcherRegistered) return;
        callWatcherRegistered = true;
        a.getApplication().registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            public void onActivityCreated(Activity x, android.os.Bundle b) {}
            public void onActivityStarted(Activity x) {}
            public void onActivityResumed(Activity x) {
                if (x.getClass().getName().contains("InCallActivity")) CallFix.attach(x);
            }
            public void onActivityPaused(Activity x) {}
            public void onActivityStopped(Activity x) {}
            public void onActivitySaveInstanceState(Activity x, android.os.Bundle b) {}
            public void onActivityDestroyed(Activity x) {}
        });
    }

    /**
     * Messenger's full-screen call header is a horizontal row: a padded frame holding the
     * profile picture, then the name and timer. On a wide screen the padded frame is not
     * square, so its round mask becomes a skewed oval and everything hugs the left edge.
     * This stacks the row vertically, centres it, and makes the picture frame square again.
     */
    static final class CallFix implements ViewTreeObserver.OnGlobalLayoutListener {
        private static final WeakHashMap<Activity, CallFix> CALLS = new WeakHashMap<>();
        private final Activity activity;

        private CallFix(Activity a) {
            activity = a;
        }

        static void attach(Activity a) {
            try {
                synchronized (CALLS) {
                    if (CALLS.containsKey(a)) return;
                    CallFix f = new CallFix(a);
                    CALLS.put(a, f);
                    a.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(f);
                    Log.i(TAG, "call screen attached");
                }
            } catch (Throwable t) {
                Log.e(TAG, "call attach failed", t);
            }
        }

        @Override
        public void onGlobalLayout() {
            try {
                apply();
            } catch (Throwable t) {
                Log.e(TAG, "call apply failed", t);
            }
        }

        private void apply() {
            View status = findByName(activity.getWindow().getDecorView(), "CallStatusView");
            if (!(status instanceof ViewGroup) || status.getVisibility() != View.VISIBLE) return;
            ViewGroup sv = (ViewGroup) status;
            if (sv.getChildCount() == 0 || !(sv.getChildAt(0) instanceof android.widget.LinearLayout)) return;
            float d = activity.getResources().getDisplayMetrics().density;
            if (sv.getWidth() < (int) (MIN_SPLIT_WIDTH_DP * d)) return;

            android.widget.LinearLayout row = (android.widget.LinearLayout) sv.getChildAt(0);
            if (row.getOrientation() != android.widget.LinearLayout.VERTICAL) {
                row.setOrientation(android.widget.LinearLayout.VERTICAL);
            }
            row.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

            View tile = findByName(row, "MaskedProfileTile");
            if (tile != null) {
                squeeze(tile);
                if (tile instanceof ViewGroup) {
                    ViewGroup tg = (ViewGroup) tile;
                    for (int i = 0; i < tg.getChildCount(); i++) squeeze(tg.getChildAt(i));
                }
                if (tile.getParent() instanceof View && tile.getParent() != row) squeeze((View) tile.getParent());
            }
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                if (c instanceof android.widget.LinearLayout) {
                    android.widget.LinearLayout col = (android.widget.LinearLayout) c;
                    col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                    clearMargins(col);
                    for (int j = 0; j < col.getChildCount(); j++) clearMargins(col.getChildAt(j));
                    int top = (int) (12 * d);
                    if (col.getPaddingLeft() != 0 || col.getPaddingRight() != 0 || col.getPaddingTop() != top) {
                        col.setPadding(0, top, 0, col.getPaddingBottom());
                    }
                }
            }
        }

        /** Removes padding and margins so the view is exactly as big as its content. */
        private static void squeeze(View v) {
            if (v.getPaddingLeft() != 0 || v.getPaddingTop() != 0 || v.getPaddingRight() != 0 || v.getPaddingBottom() != 0) {
                v.setPadding(0, 0, 0, 0);
            }
            clearMargins(v);
        }

        private static void clearMargins(View v) {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) lp;
                // Start/end margins override left/right when set, so clear both kinds.
                if (m.leftMargin != 0 || m.topMargin != 0 || m.rightMargin != 0 || m.bottomMargin != 0
                        || m.getMarginStart() != 0 || m.getMarginEnd() != 0) {
                    m.setMargins(0, 0, 0, 0);
                    m.setMarginStart(0);
                    m.setMarginEnd(0);
                    v.setLayoutParams(m);
                }
            }
        }

        private static View findByName(View v, String part) {
            if (v.getClass().getName().contains(part)) return v;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View r = findByName(g.getChildAt(i), part);
                    if (r != null) return r;
                }
            }
            return null;
        }
    }
}
