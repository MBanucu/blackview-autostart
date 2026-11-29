package io.github.mbanucu.blackviewautostart;

import android.os.Bundle;

/**
 * What one {@link BlackviewAutostart#apply} request came to.
 *
 * <p>Immutable. The value is the reply the accessibility service sends back
 * after it has settled the row, so a caller can keep the "what happened" text
 * its users and scripts already read instead of walking the screen itself.
 *
 * <p>{@link #format()} is the whole rendering and is a pure function of the
 * value: a settled row prints {@code result=allowed} or {@code result=blocked}
 * followed by the label and the before/after states, and every failure prints
 * {@code error=<message>}.
 *
 * <pre>
 * result=allowed
 * label=Phone link proxy
 * before=off
 * after=on
 * </pre>
 */
public final class AutostartOutcome {

    /** Every way one request can end. */
    public enum State {
        /** The row was read and is allowed (switch on) at the end. */
        ALLOWED,
        /** The row was read and is not allowed (switch off) at the end. */
        BLOCKED,
        /** The label matched a row, but that row has no checkable switch. */
        NO_SWITCH,
        /** No row in the autostart list matched the label. */
        NOT_FOUND,
        /** The phone is not a DokeOS build with the vendor System Manager. */
        UNSUPPORTED,
        /** The user has not enabled the accessibility service. */
        SERVICE_OFF,
        /** The service did not report within the caller's timeout. */
        TIMEOUT,
        /** The call was refused before anything was sent. */
        REFUSED,
        /** The walk itself failed, for example the list could not be opened. */
        ERROR
    }

    private static final String KEY_STATE = "state";
    private static final String KEY_LABEL = "label";
    private static final String KEY_BEFORE = "before";
    private static final String KEY_AFTER = "after";
    private static final String KEY_MESSAGE = "message";

    private final State state;
    private final String label;
    private final boolean before;
    private final boolean after;
    private final String message;

    private AutostartOutcome(State state, String label, boolean before, boolean after,
            String message) {
        this.state = state;
        this.label = label;
        this.before = before;
        this.after = after;
        this.message = message;
    }

    /** The settled state, or the reason the request did not settle. */
    public State state() {
        return state;
    }

    /** The trimmed label the request used; null only when there was no label. */
    public String label() {
        return label;
    }

    /** Whether the row read allowed before the walk; only meaningful with a row state. */
    public boolean before() {
        return before;
    }

    /** Whether the row read allowed after the walk; only meaningful with a row state. */
    public boolean after() {
        return after;
    }

    /** Whether this outcome carries a row state ({@link State#ALLOWED} or {@link State#BLOCKED}). */
    public boolean hasRowState() {
        return state == State.ALLOWED || state == State.BLOCKED;
    }

    /** Why the request failed, in words; null when the row settled. */
    public String message() {
        return message;
    }

    /**
     * The consumer-facing reply, exactly:
     *
     * <pre>
     * result=allowed
     * label=Phone link proxy
     * before=off
     * after=on
     * </pre>
     *
     * or {@code error=<message>}. No trailing newline is included.
     */
    public String format() {
        if (!hasRowState()) {
            return "error=" + message;
        }
        return "result=" + (state == State.ALLOWED ? "allowed" : "blocked")
                + "\nlabel=" + label
                + "\nbefore=" + onOff(before)
                + "\nafter=" + onOff(after);
    }

    /** The same text as {@link #format()}, so a log line reads like the reply. */
    @Override
    public String toString() {
        return format();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AutostartOutcome)) {
            return false;
        }
        AutostartOutcome that = (AutostartOutcome) other;
        return before == that.before
                && after == that.after
                && state == that.state
                && equal(label, that.label)
                && equal(message, that.message);
    }

    @Override
    public int hashCode() {
        int hash = state.hashCode();
        hash = 31 * hash + (label == null ? 0 : label.hashCode());
        hash = 31 * hash + (before ? 1 : 0);
        hash = 31 * hash + (after ? 1 : 0);
        hash = 31 * hash + (message == null ? 0 : message.hashCode());
        return hash;
    }

    // --- the service's report, packed for a ResultReceiver ---------------------

    /** Packs this outcome into the bundle a {@code ResultReceiver} carries. */
    Bundle toBundle() {
        Bundle data = new Bundle();
        data.putString(KEY_STATE, state.name());
        data.putString(KEY_LABEL, label);
        data.putBoolean(KEY_BEFORE, before);
        data.putBoolean(KEY_AFTER, after);
        data.putString(KEY_MESSAGE, message);
        return data;
    }

    /** Unpacks what {@link #toBundle()} wrote; null from an unreadable bundle. */
    static AutostartOutcome fromBundle(Bundle data) {
        if (data == null) {
            return null;
        }
        String name = data.getString(KEY_STATE);
        if (name == null) {
            return null;
        }
        State parsed;
        try {
            parsed = State.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
        return new AutostartOutcome(parsed, data.getString(KEY_LABEL),
                data.getBoolean(KEY_BEFORE), data.getBoolean(KEY_AFTER),
                data.getString(KEY_MESSAGE));
    }

    // --- the states, built where they happen ----------------------------------

    /** A row that was read and settled; {@code after} picks allowed or blocked. */
    static AutostartOutcome row(String label, boolean before, boolean after) {
        return new AutostartOutcome(after ? State.ALLOWED : State.BLOCKED,
                label, before, after, null);
    }

    static AutostartOutcome notFound(String label) {
        return failure(State.NOT_FOUND, label, "not found: " + label);
    }

    static AutostartOutcome noSwitch(String label) {
        return failure(State.NO_SWITCH, label, "no switch for " + label);
    }

    static AutostartOutcome unsupported(String label, String reason) {
        return failure(State.UNSUPPORTED, label, reason);
    }

    static AutostartOutcome serviceOff(String label) {
        return failure(State.SERVICE_OFF, label, "accessibility service is not enabled");
    }

    static AutostartOutcome timeout(String label, long timeoutMs) {
        return failure(State.TIMEOUT, label,
                "no reply from the accessibility service within " + timeoutMs + " ms");
    }

    static AutostartOutcome refusedBlankLabel() {
        return failure(State.REFUSED, null, "blank label: there is no row to walk");
    }

    static AutostartOutcome refusedOnMainThread(String label) {
        return failure(State.REFUSED, label,
                "apply() waits for the accessibility service; call it from a background thread");
    }

    static AutostartOutcome error(String label, String message) {
        return failure(State.ERROR, label, message);
    }

    private static AutostartOutcome failure(State state, String label, String message) {
        if (message == null || message.trim().isEmpty()) {
            message = "request failed";
        }
        return new AutostartOutcome(state, label, false, false, message);
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    private static boolean equal(Object left, Object right) {
        return left == null ? right == null : left.equals(right);
    }
}
