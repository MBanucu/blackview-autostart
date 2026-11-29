package io.github.mbanucu.blackviewautostart;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Drives DokeOS System Manager's autostart list.
 *
 * <p>The ROM gives a row a stable title ID and a stable switch ID
 * ({@code autoboot_item_title} and {@code autoboot_item_switch}), so a row is
 * resolved by ID first and the switch is taken from the title's own row. Older
 * builds expose no IDs and the vendor ties nothing together there; for those
 * the original pairing remains: the label beside a checkable Switch is found by
 * vertical bounds overlap. Either way the list keeps its scroll position
 * between opens, so a scan always rewinds to the top first.
 *
 * <p>DokeOS wants an off/on pair when a row is re-granted; a reinstall silently
 * invalidates the entry while the row still reads on. That is
 * {@link BlackviewAutostart#MODE_TOGGLE}, and it is the default request.
 *
 * <p>Each request ends with exactly one {@link AutostartOutcome}, sent through
 * the {@link ResultReceiver} the caller attached, if any. The report is sent on
 * the walk thread itself, after the row has settled, so no second thread is
 * involved.
 */
public final class AutostartService extends AccessibilityService {

    private static final String TAG = "BlackviewAutostart";
    /** The list can be long; the original walk allowed 40 screens. */
    private static final int MAX_PAGES = 40;
    /** Rows keep their order, so one settled page is worth reading. */
    private static final long PAGE_SETTLE = 450;

    private static volatile AutostartService instance;
    private static volatile Request pending;
    private int page = -1;

    private static final class Request {
        final String label;
        final int mode;
        /** Where to report; null for the fire-and-forget calls. */
        final ResultReceiver reply;

        Request(String label, int mode, ResultReceiver reply) {
            this.label = label;
            this.mode = mode;
            this.reply = reply;
        }
    }

    /** A row's label and the switch drawn beside it; the box is null without one. */
    private static final class Row {
        final String label;
        final AccessibilityNodeInfo box;

        Row(String label, AccessibilityNodeInfo box) {
            this.label = label;
            this.box = box;
        }
    }

    /**
     * One snapshot of the active window: the framework nodes and the plain
     * descriptions the device-free matcher reads. The two lists share indices.
     */
    private static final class Page {
        final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        final List<RowMatcher.Node> plain = new ArrayList<>();
    }

    private static final class Pending {
        final AccessibilityNodeInfo node;
        final int parent;

        Pending(AccessibilityNodeInfo node, int parent) {
            this.node = node;
            this.parent = parent;
        }
    }

    /**
     * Queues a request. A broadcast can arrive before the service is connected,
     * so the latest request waits for {@link #onServiceConnected()}.
     */
    static void request(String label, int mode) {
        request(label, mode, null);
    }

    /**
     * Queues a request that answers through {@code reply} once the row has
     * settled, including when the answer is that nothing could be settled.
     * The reply, when present, is sent exactly once.
     */
    static void request(String label, int mode, ResultReceiver reply) {
        Target target = Target.parse(label);
        if (target == null) {
            Log.i(TAG, "blank label; no request queued");
            report(reply, AutostartOutcome.refusedBlankLabel());
            return;
        }
        Request next = new Request(target.label, mode, reply);
        AutostartService running = instance;
        if (running == null) {
            pending = next;
            Log.i(TAG, "service not connected; queued " + next.label);
            return;
        }
        running.run(next);
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        Log.i(TAG, "service connected");
        Request queued = pending;
        if (queued != null) {
            pending = null;
            run(queued);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Polling, not event driven: the vendor list redraws without telling us.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    private void run(final Request request) {
        final long begin = SystemClock.elapsedRealtime();
        new Thread(new Runnable() {
            @Override
            public void run() {
                AutostartOutcome outcome;
                try {
                    outcome = flow(request);
                } catch (Throwable failed) {
                    Log.i(TAG, request.label + " failed="
                            + failed.getClass().getSimpleName() + ": " + failed.getMessage());
                    outcome = AutostartOutcome.error(request.label,
                            "walk failed: " + failed.getClass().getSimpleName()
                                    + (failed.getMessage() == null ? "" : ": " + failed.getMessage()));
                }
                Log.i(TAG, request.label + " finished in "
                        + (SystemClock.elapsedRealtime() - begin) + " ms");
                // Exactly one report per request, on this same walk thread.
                report(request.reply, outcome);
            }
        }, "blackview-autostart").start();
    }

    private AutostartOutcome flow(Request request) throws InterruptedException {
        if (!openList()) {
            Log.i(TAG, request.label + " failed=autostart list not reachable");
            return AutostartOutcome.error(request.label, "autostart list not reachable");
        }
        Row row = findRow(request.label);
        if (row == null) {
            Log.i(TAG, Target.notFound(request.label));
            return AutostartOutcome.notFound(request.label);
        }
        row = nudgeIntoView(request.label, row);
        if (row.box == null || !row.box.isCheckable()) {
            Log.i(TAG, Target.noSwitch(request.label));
            return AutostartOutcome.noSwitch(request.label);
        }
        switch (request.mode) {
            case BlackviewAutostart.MODE_ON:
                return setAllowed(row, true);
            case BlackviewAutostart.MODE_OFF:
                return setAllowed(row, false);
            default:
                return retoggle(row);
        }
    }

    /**
     * Opens the exported autostart page, and falls back to the launcher path if
     * this ROM build does not export it.
     */
    private boolean openList() throws InterruptedException {
        start(new ComponentName(BlackviewAutostart.MANAGER_PACKAGE,
                "com.freeme.freemanager.autoboot.AutoStartMainActivity"));
        sleep(1800);
        page = -1;
        if (find("Auto Start Management", 3000) != null) {
            return true;
        }

        start(ComponentName.unflattenFromString(BlackviewAutostart.MAIN_ACTIVITY));
        sleep(1500);
        AccessibilityNodeInfo entry = find("App Management", 5000);
        if (entry == null) {
            return false;
        }
        click(entry);
        AccessibilityNodeInfo autostart = find("Auto Start Management", 6000);
        if (autostart == null) {
            return false;
        }
        click(autostart);
        sleep(1500);
        page = -1;
        return true;
    }

    private void start(ComponentName component) {
        if (component == null) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_MAIN).setComponent(component);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (RuntimeException missing) {
            Log.i(TAG, "cannot start " + component.flattenToShortString() + ": "
                    + missing.getMessage());
        }
    }

    private AutostartOutcome retoggle(Row row) throws InterruptedException {
        String label = row.label;
        boolean was = row.box.isChecked();
        tap(row.box);
        Row after = waitChecked(label, !was, 3000);
        if (after == null) {
            Log.i(TAG, label + "=tap ignored");
            // Nothing settled: report the row as it still reads, so a script
            // sees before=after instead of an invented state.
            return AutostartOutcome.row(label, was, was);
        }
        Log.i(TAG, label + " was=" + (was ? "on" : "off"));
        if (was) {
            // It was on, so the first tap removed the allowance. The pair is
            // what makes the vendor write the entry again, and it must end on.
            tap(after.box);
            Row end = waitChecked(label, true, 3000);
            Log.i(TAG, label + " end=" + (end != null ? "on" : "off"));
            return AutostartOutcome.row(label, was, end != null);
        }
        Log.i(TAG, label + " end=on");
        return AutostartOutcome.row(label, was, true);
    }

    private AutostartOutcome setAllowed(Row row, boolean allowed) throws InterruptedException {
        String label = row.label;
        boolean was = row.box.isChecked();
        if (was == allowed) {
            Log.i(TAG, label + " already " + (allowed ? "on" : "off"));
            return AutostartOutcome.row(label, was, allowed);
        }
        tap(row.box);
        Row end = waitChecked(label, allowed, 3000);
        Log.i(TAG, label + " end=" + (end != null ? (allowed ? "on" : "off") : "unchanged"));
        return AutostartOutcome.row(label, was, end != null ? allowed : was);
    }

    /** Sends the one answer a caller may be waiting for; no-op without one. */
    private static void report(ResultReceiver reply, AutostartOutcome outcome) {
        if (reply == null || outcome == null) {
            return;
        }
        try {
            Bundle data = outcome.toBundle();
            reply.send(0, data);
        } catch (RuntimeException dead) {
            // The waiting call may have timed out and been collected; the walk
            // itself is done either way.
            Log.i(TAG, "reply dropped: " + dead.getClass().getSimpleName());
        }
    }

    // --- accessibility helpers -------------------------------------------------

    private Page page() {
        Page page = new Page();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return page;
        }
        ArrayDeque<Pending> queue = new ArrayDeque<>();
        queue.add(new Pending(root, -1));
        while (!queue.isEmpty()) {
            Pending next = queue.poll();
            int index = page.nodes.size();
            page.nodes.add(next.node);
            Rect bounds = new Rect();
            next.node.getBoundsInScreen(bounds);
            page.plain.add(new RowMatcher.Node(index, next.parent,
                    next.node.getViewIdResourceName(), label(next.node),
                    next.node.isCheckable(), next.node.isChecked(),
                    bounds.left, bounds.top, bounds.right, bounds.bottom));
            for (int i = 0; i < next.node.getChildCount(); i++) {
                AccessibilityNodeInfo child = next.node.getChild(i);
                if (child != null) {
                    queue.add(new Pending(child, index));
                }
            }
        }
        return page;
    }

    private List<AccessibilityNodeInfo> nodes() {
        return page().nodes;
    }

    private Row rowOnPage(String label) {
        Page page = page();
        RowMatcher.Match match = RowMatcher.find(page.plain, label);
        if (match == null) {
            return null;
        }
        AccessibilityNodeInfo box = match.box == null ? null : page.nodes.get(match.box.index);
        return new Row(match.label, box);
    }

    private static String label(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        if (text == null) {
            text = node.getContentDescription();
        }
        return text == null ? null : text.toString();
    }

    private Row findRow(String label) throws InterruptedException {
        Row hit = rowOnPage(label);
        if (hit != null) {
            return hit;
        }
        scrollToTop();
        hit = rowOnPage(label);
        for (int i = 0; i < MAX_PAGES && hit == null; i++) {
            if (!scrollForward()) {
                break;
            }
            sleep(PAGE_SETTLE);
            hit = rowOnPage(label);
        }
        return hit;
    }

    /** Keeps a switch that sits at the screen edge from failing the tap. */
    private Row nudgeIntoView(String label, Row row) throws InterruptedException {
        if (row.box == null) {
            return row;
        }
        int height = getResources().getDisplayMetrics().heightPixels;
        for (int attempt = 0; attempt < 3; attempt++) {
            Rect span = new Rect();
            row.box.getBoundsInScreen(span);
            if (span.height() > 0 && span.top >= 0 && span.bottom <= height) {
                return row;
            }
            boolean lower = span.centerY() > height / 2;
            if (lower ? !scrollForward() : !scrollBackward()) {
                return row;
            }
            sleep(500);
            Row again = rowOnPage(label);
            if (again == null) {
                return row;
            }
            row = again;
        }
        return row;
    }

    private void scrollToTop() throws InterruptedException {
        for (int i = 0; i < MAX_PAGES; i++) {
            if (!scrollBackward()) {
                break;
            }
            sleep(250);
        }
        page = 0;
    }

    private boolean scrollForward() {
        AccessibilityNodeInfo scroller = firstScrollable(getRootInActiveWindow());
        boolean moved = scroller != null
                && scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        if (moved && page >= 0) {
            page++;
        }
        return moved;
    }

    private boolean scrollBackward() {
        AccessibilityNodeInfo scroller = firstScrollable(getRootInActiveWindow());
        boolean moved = scroller != null
                && scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        if (moved && page > 0) {
            page--;
        }
        return moved;
    }

    private AccessibilityNodeInfo firstScrollable(AccessibilityNodeInfo root) {
        if (root == null) {
            return null;
        }
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.poll();
            if (node.isScrollable()) {
                return node;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        return null;
    }

    private AccessibilityNodeInfo find(String text, long timeoutMs) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        do {
            for (AccessibilityNodeInfo node : nodes()) {
                String value = label(node);
                if (value != null
                        && value.toLowerCase(java.util.Locale.ROOT)
                        .contains(text.toLowerCase(java.util.Locale.ROOT))) {
                    return node;
                }
            }
            sleep(200);
        } while (SystemClock.elapsedRealtime() < deadline);
        return null;
    }

    private Row waitChecked(String label, boolean expected, long timeoutMs)
            throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        do {
            Row row = rowOnPage(label);
            if (row != null && row.box != null && row.box.isChecked() == expected) {
                return row;
            }
            sleep(150);
        } while (SystemClock.elapsedRealtime() < deadline);
        return null;
    }

    private boolean click(AccessibilityNodeInfo node) {
        if (node == null) {
            return false;
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true;
        }
        AccessibilityNodeInfo parent = node.getParent();
        return parent != null && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private void tap(AccessibilityNodeInfo node) {
        if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            click(node.getParent());
        }
    }

    private static void sleep(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }
}
