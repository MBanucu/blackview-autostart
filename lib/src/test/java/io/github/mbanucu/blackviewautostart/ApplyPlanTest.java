package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Device-free tests for the decision {@link BlackviewAutostart#apply} takes
 * before it sends anything. The Android answers arrive as plain values, so the
 * refusal paths are exercised without a Context, a service or Robolectric.
 */
public class ApplyPlanTest {

    private static final String LABEL = "Phone link proxy";
    private static final String DOKE = "Blackview XPLORE 2 Android 15 DokeOS";
    private static final String FOREIGN = "LineageOS 22 unofficial";

    private static Support.Detection supported() {
        return Support.detect(DOKE, true);
    }

    private static Support.Detection unsupported() {
        return Support.detect(FOREIGN, false);
    }

    @Test
    public void aUsableRequestCarriesTheTrimmedLabel() {
        ApplyPlan plan = ApplyPlan.of("  " + LABEL + "\n", supported(), true, false);

        assertNull(plan.refusal);
        assertEquals(LABEL, plan.label);
    }

    @Test
    public void aNullLabelIsRefused() {
        ApplyPlan plan = ApplyPlan.of(null, supported(), true, false);

        assertNull(plan.label);
        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.REFUSED, plan.refusal.state());
        assertEquals("error=blank label: there is no row to walk",
                plan.refusal.format());
    }

    @Test
    public void aBlankLabelIsRefused() {
        ApplyPlan plan = ApplyPlan.of(" \t\n", supported(), true, false);

        assertNull(plan.label);
        assertNotNull(plan.refusal);
        assertEquals("error=blank label: there is no row to walk",
                plan.refusal.format());
    }

    @Test
    public void anUnsupportedBuildIsRefusedWithSupportDetectionsReason() {
        Support.Detection detection = unsupported();
        ApplyPlan plan = ApplyPlan.of(LABEL, detection, true, false);

        assertNull(plan.label);
        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.UNSUPPORTED, plan.refusal.state());
        assertEquals(LABEL, plan.refusal.label());
        assertEquals("error=" + detection.reason, plan.refusal.format());
    }

    @Test
    public void aDokeOsBuildWithoutTheManagerKeepsTheMissingPackageInTheMessage() {
        ApplyPlan plan = ApplyPlan.of(LABEL, Support.detect(DOKE, false), true, false);

        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.UNSUPPORTED, plan.refusal.state());
        assertTrue(plan.refusal.format().contains(BlackviewAutostart.MANAGER_PACKAGE));
    }

    @Test
    public void aDisabledServiceIsRefused() {
        ApplyPlan plan = ApplyPlan.of(LABEL, supported(), false, false);

        assertNull(plan.label);
        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.SERVICE_OFF, plan.refusal.state());
        assertEquals("error=accessibility service is not enabled",
                plan.refusal.format());
        assertEquals(LABEL, plan.refusal.label());
    }

    @Test
    public void theMainThreadIsRefusedInsteadOfBlocked() {
        ApplyPlan plan = ApplyPlan.of(LABEL, supported(), true, true);

        assertNull(plan.label);
        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.REFUSED, plan.refusal.state());
        assertTrue(plan.refusal.format().contains("background thread"));
    }

    @Test
    public void aBlankLabelOutranksEveryOtherReason() {
        ApplyPlan plan = ApplyPlan.of("  ", unsupported(), false, true);

        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.REFUSED, plan.refusal.state());
        assertTrue(plan.refusal.format().startsWith("error=blank label"));
    }

    @Test
    public void anUnsupportedBuildOutranksTheServiceAndTheThread() {
        ApplyPlan plan = ApplyPlan.of(LABEL, unsupported(), false, true);

        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.UNSUPPORTED, plan.refusal.state());
    }

    @Test
    public void aDisabledServiceOutranksTheMainThread() {
        ApplyPlan plan = ApplyPlan.of(LABEL, supported(), false, true);

        assertNotNull(plan.refusal);
        assertEquals(AutostartOutcome.State.SERVICE_OFF, plan.refusal.state());
    }
}
