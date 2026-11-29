package io.github.mbanucu.blackviewautostart;

/**
 * The decision {@link BlackviewAutostart#apply} takes before it touches the
 * broadcast: either the trimmed label to send, or the named refusal to return.
 *
 * <p>Everything Android-specific has already been reduced to plain values
 * ({@link Support.Detection}, the accessibility-enabled answer and whether the
 * caller is on the main thread), so the whole decision is a pure function and
 * runs in a JVM test without a device.
 */
final class ApplyPlan {

    /** The trimmed label to send; null when {@link #refusal} is set. */
    final String label;

    /** The outcome to return instead of sending; null when the request may go. */
    final AutostartOutcome refusal;

    private ApplyPlan(String label, AutostartOutcome refusal) {
        this.label = label;
        this.refusal = refusal;
    }

    /**
     * Refuses in the same order, and for the same reasons, as
     * {@link BlackviewAutostart#requestToggle}: no usable label, then an
     * unsupported build, then a disabled service. The main-thread check is
     * last because it only matters when the call would actually block.
     */
    static ApplyPlan of(String rawLabel, Support.Detection support,
            boolean accessibilityEnabled, boolean onMainThread) {
        Target target = Target.parse(rawLabel);
        if (target == null) {
            return refused(AutostartOutcome.refusedBlankLabel());
        }
        if (!support.supported) {
            return refused(AutostartOutcome.unsupported(target.label, support.reason));
        }
        if (!accessibilityEnabled) {
            return refused(AutostartOutcome.serviceOff(target.label));
        }
        if (onMainThread) {
            return refused(AutostartOutcome.refusedOnMainThread(target.label));
        }
        return new ApplyPlan(target.label, null);
    }

    private static ApplyPlan refused(AutostartOutcome refusal) {
        return new ApplyPlan(null, refusal);
    }
}
