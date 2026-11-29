package io.github.mbanucu.blackviewautostart;

import java.util.List;

/**
 * The accessibility-enabled decision over the enabled service components.
 *
 * <p>{@link BlackviewAutostart} adapts {@code AccessibilityManager} into
 * Android's {@code package/class} strings, so the decision itself runs in a
 * plain JVM test without a service, a manager or a device.
 */
final class AccessibilityCheck {

    private AccessibilityCheck() {
    }

    /** A component name in {@code package/class} form, or null if half is missing. */
    static String component(String pkg, String cls) {
        if (pkg == null || cls == null || pkg.isEmpty() || cls.isEmpty()) {
            return null;
        }
        return pkg + "/" + cls;
    }

    /**
     * Whether {@code expected} is in the enabled list. Null entries and
     * half-formed components are not a match.
     */
    static boolean isEnabled(String expected, List<String> enabled) {
        if (expected == null || enabled == null) {
            return false;
        }
        for (String service : enabled) {
            if (expected.equals(service)) {
                return true;
            }
        }
        return false;
    }
}
