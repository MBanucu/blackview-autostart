package io.github.mbanucu.blackviewautostart;

/**
 * Parses the boot record out of the four stored values.
 *
 * <p>{@link BootStart} supplies a {@link Source} backed by its
 * device-protected SharedPreferences. Keeping the parse here means the record
 * is testable from plain values without Android.
 *
 * <p>{@code elapsedMs < 0} is the sentinel for "no boot broadcast was ever
 * recorded". A read that fails propagates exactly as it did when
 * {@code SharedPreferences.getLong} was called directly; unreadable or
 * malformed storage is not turned into a silent "not seen".
 */
final class BootRecord {

    private BootRecord() {
    }

    /** The four stored values, in the order the record reads them. */
    interface Source {
        /** {@code SystemClock.elapsedRealtime()} of the first signal, or -1. */
        long elapsedMs();

        long wallMs();

        boolean beforeUnlock();

        int signals();
    }

    static BootStart.Record read(Source source) {
        long elapsed = source.elapsedMs();
        if (elapsed < 0) {
            return new BootStart.Record(false, 0, 0, false, 0);
        }
        return new BootStart.Record(true, elapsed, source.wallMs(),
                source.beforeUnlock(), source.signals());
    }
}
