package io.github.mbanucu.blackviewautostart;

import java.util.Locale;

/**
 * The DokeOS support decision, as a pure function of the build string and
 * whether the vendor System Manager is installed.
 *
 * <p>The installed System Manager is the gate, exactly as before: a build
 * string alone cannot make a screen walk possible. The string is still part of
 * the seam so a missing, blank or foreign build is reported as a named reason
 * instead of being inspected by the caller.
 */
final class Support {

    private Support() {
    }

    /** The outcome of {@link #detect(String, boolean)}. */
    static final class Detection {
        final boolean supported;
        /** Why not, in words; null when {@link #supported} is true. */
        final String reason;

        private Detection(boolean supported, String reason) {
            this.supported = supported;
            this.reason = reason;
        }
    }

    /**
     * Whether the screen walk can run. {@code managerInstalled} is the only
     * positive signal, matching 0.1.1; {@code buildText} only selects the
     * reason when the answer is no.
     */
    static Detection detect(String buildText, boolean managerInstalled) {
        if (managerInstalled) {
            return new Detection(true, null);
        }
        if (buildText == null || buildText.trim().isEmpty()) {
            return new Detection(false, "no build string and no "
                    + BlackviewAutostart.MANAGER_PACKAGE);
        }
        if (looksLikeDokeOs(buildText)) {
            return new Detection(false, "DokeOS build without "
                    + BlackviewAutostart.MANAGER_PACKAGE);
        }
        return new Detection(false, "not a DokeOS build: " + buildText.trim());
    }

    /** Whether {@code buildText} names the vendor, case-insensitively. */
    static boolean looksLikeDokeOs(String buildText) {
        if (buildText == null) {
            return false;
        }
        String lower = buildText.toLowerCase(Locale.ROOT);
        return lower.contains("dokeos") || lower.contains("blackview")
                || lower.contains("freeme");
    }
}
