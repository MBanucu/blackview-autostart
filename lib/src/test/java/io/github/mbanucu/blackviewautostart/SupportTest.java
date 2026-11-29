package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Device-free tests for the DokeOS support decision. The installed System
 * Manager is the gate; the build string selects the named reason when the
 * answer is no.
 */
public class SupportTest {

    private static final String DOKE = "Blackview XPLORE 2 Android 15 DokeOS";
    private static final String MANAGER = BlackviewAutostart.MANAGER_PACKAGE;

    @Test
    public void dokeOsBuildWithTheManagerIsSupported() {
        Support.Detection detection = Support.detect(DOKE, true);

        assertTrue(detection.supported);
        assertNull(detection.reason);
    }

    @Test
    public void theManagerAloneIsSupportedEvenWithNoBuildString() {
        // 0.1.1 only looked at the package. A null build must not turn a
        // working DokeOS phone into an unsupported one.
        Support.Detection detection = Support.detect(null, true);

        assertTrue(detection.supported);
        assertNull(detection.reason);
    }

    @Test
    public void aBlankBuildStringDoesNotHideAnInstalledManager() {
        Support.Detection detection = Support.detect("   \t", true);

        assertTrue(detection.supported);
        assertNull(detection.reason);
    }

    @Test
    public void aDokeOsBuildWithoutTheManagerIsNotSupported() {
        Support.Detection detection = Support.detect(DOKE, false);

        assertFalse(detection.supported);
        assertNotNull(detection.reason);
        assertTrue(detection.reason.contains(MANAGER));
        assertTrue(detection.reason.contains("DokeOS build without"));
    }

    @Test
    public void anAbsentBuildAndNoManagerIsNotSupported() {
        Support.Detection detection = Support.detect(null, false);

        assertFalse(detection.supported);
        assertNotNull(detection.reason);
        assertTrue(detection.reason.contains(MANAGER));
        assertTrue(detection.reason.contains("no build string"));
    }

    @Test
    public void aBlankBuildAndNoManagerIsNotSupported() {
        Support.Detection detection = Support.detect(" \n ", false);

        assertFalse(detection.supported);
        assertNotNull(detection.reason);
        assertTrue(detection.reason.contains("no build string"));
    }

    @Test
    public void aForeignBuildWithoutTheManagerIsNotSupported() {
        Support.Detection detection = Support.detect("LineageOS 22 unofficial", false);

        assertFalse(detection.supported);
        assertNotNull(detection.reason);
        assertTrue(detection.reason.contains("not a DokeOS build"));
    }

    @Test
    public void buildTextRecognitionRejectsAbsentAndBlankValues() {
        assertFalse(Support.looksLikeDokeOs(null));
        assertFalse(Support.looksLikeDokeOs(""));
        assertFalse(Support.looksLikeDokeOs("  "));
        assertFalse(Support.looksLikeDokeOs("LineageOS 22"));
    }

    @Test
    public void buildTextRecognitionIsCaseInsensitive() {
        assertTrue(Support.looksLikeDokeOs("BLACKVIEW XPLORE 2"));
        assertTrue(Support.looksLikeDokeOs("Freeme OS 15"));
        assertTrue(Support.looksLikeDokeOs("dokeos-4.0"));
    }
}
