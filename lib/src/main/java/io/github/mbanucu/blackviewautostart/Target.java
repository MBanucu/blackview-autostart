package io.github.mbanucu.blackviewautostart;

/**
 * The caller's label, resolved once before any Android work.
 *
 * <p>Surrounding whitespace is trimmed, but case, internal spacing and
 * punctuation are kept exactly as supplied. A null or blank label has no
 * target, so the public calls return false and the service queues nothing
 * instead of walking the screen and tapping nothing.
 */
final class Target {

    /** The label exactly as it will be sent and matched. */
    final String label;

    private Target(String label) {
        this.label = label;
    }

    /** The trimmed target, or null when the caller supplied no usable label. */
    static Target parse(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : new Target(trimmed);
    }

    /** The named log line for a label no row on the current page matched. */
    static String notFound(String label) {
        return label + "=not found";
    }

    /** The named log line for a matched row that has no checkable switch. */
    static String noSwitch(String label) {
        return label + "=no switch";
    }
}
