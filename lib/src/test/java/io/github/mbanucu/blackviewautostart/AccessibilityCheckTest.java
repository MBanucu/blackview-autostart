package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Device-free tests for the accessibility-enabled decision, driven by a fake
 * list of enabled service components instead of AccessibilityManager.
 */
public class AccessibilityCheckTest {

    private static final String PKG = "io.github.mbanucu.blackviewautostart";
    private static final String CLS = PKG + ".AutostartService";
    private static final String EXPECTED = PKG + "/" + CLS;

    @Test
    public void theExpectedServiceIsEnabled() {
        assertTrue(AccessibilityCheck.isEnabled(EXPECTED,
                Collections.singletonList(EXPECTED)));
    }

    @Test
    public void aServiceFromAnotherAppIsNotTheExpectedOne() {
        assertFalse(AccessibilityCheck.isEnabled(EXPECTED,
                Collections.singletonList("com.example/io.github.mbanucu."
                        + "blackviewautostart.AutostartService")));
    }

    @Test
    public void packageAndClassMustBothMatch() {
        List<String> enabled = Arrays.asList(
                PKG + "/com.example.OtherService",
                "com.example/" + CLS);

        assertFalse(AccessibilityCheck.isEnabled(EXPECTED, enabled));
    }

    @Test
    public void emptyOrNullSettingsMeanDisabled() {
        assertFalse(AccessibilityCheck.isEnabled(EXPECTED,
                Collections.<String>emptyList()));
        assertFalse(AccessibilityCheck.isEnabled(EXPECTED, null));
        assertFalse(AccessibilityCheck.isEnabled(null,
                Collections.singletonList(EXPECTED)));
    }

    @Test
    public void nullAndMalformedEntriesAreIgnored() {
        List<String> enabled = Arrays.asList(null, PKG, EXPECTED);

        assertTrue(AccessibilityCheck.isEnabled(EXPECTED, enabled));
        assertFalse(AccessibilityCheck.isEnabled(EXPECTED,
                Collections.singletonList((String) null)));
    }

    @Test
    public void aHalfComponentIsNotAComponent() {
        assertNull(AccessibilityCheck.component(null, CLS));
        assertNull(AccessibilityCheck.component(PKG, null));
        assertNull(AccessibilityCheck.component("", CLS));
        assertNull(AccessibilityCheck.component(PKG, ""));
        assertEquals(EXPECTED, AccessibilityCheck.component(PKG, CLS));
    }
}
