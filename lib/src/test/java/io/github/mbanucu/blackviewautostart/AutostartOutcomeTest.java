package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Device-free tests for the reply text a consumer keeps. Every case starts
 * from an outcome built out of plain values; nothing here loads a Bundle or a
 * ResultReceiver.
 */
public class AutostartOutcomeTest {

    private static final String LABEL = "Phone link proxy";

    @Test
    public void anAllowedRowPrintsTheConsumerReply() {
        AutostartOutcome outcome = AutostartOutcome.row(LABEL, false, true);

        assertEquals(AutostartOutcome.State.ALLOWED, outcome.state());
        assertEquals("result=allowed\n"
                + "label=Phone link proxy\n"
                + "before=off\n"
                + "after=on", outcome.format());
    }

    @Test
    public void aBlockedRowPrintsTheSameShape() {
        AutostartOutcome outcome = AutostartOutcome.row(LABEL, true, false);

        assertEquals(AutostartOutcome.State.BLOCKED, outcome.state());
        assertEquals("result=blocked\n"
                + "label=Phone link proxy\n"
                + "before=on\n"
                + "after=off", outcome.format());
    }

    @Test
    public void aRowThatStayedOnReadsAllowedWithBothStatesOn() {
        AutostartOutcome outcome = AutostartOutcome.row(LABEL, true, true);

        assertEquals("result=allowed\n"
                + "label=Phone link proxy\n"
                + "before=on\n"
                + "after=on", outcome.format());
    }

    @Test
    public void noSwitchIsAnErrorLine() {
        AutostartOutcome outcome = AutostartOutcome.noSwitch(LABEL);

        assertEquals(AutostartOutcome.State.NO_SWITCH, outcome.state());
        assertEquals("error=no switch for Phone link proxy", outcome.format());
        assertFalse(outcome.hasRowState());
        assertNotNull(outcome.message());
    }

    @Test
    public void notFoundIsAnErrorLine() {
        AutostartOutcome outcome = AutostartOutcome.notFound(LABEL);

        assertEquals(AutostartOutcome.State.NOT_FOUND, outcome.state());
        assertEquals("error=not found: Phone link proxy", outcome.format());
    }

    @Test
    public void serviceOffIsAnErrorLine() {
        AutostartOutcome outcome = AutostartOutcome.serviceOff(LABEL);

        assertEquals(AutostartOutcome.State.SERVICE_OFF, outcome.state());
        assertEquals("error=accessibility service is not enabled", outcome.format());
    }

    @Test
    public void unsupportedCarriesTheSameReasonTheFacadeLogs() {
        Support.Detection detection = Support.detect("LineageOS 22 unofficial", false);
        AutostartOutcome outcome =
                AutostartOutcome.unsupported(LABEL, detection.reason);

        assertEquals(AutostartOutcome.State.UNSUPPORTED, outcome.state());
        assertEquals("error=not a DokeOS build: LineageOS 22 unofficial", outcome.format());
    }

    @Test
    public void timeoutNamesTheWait() {
        AutostartOutcome outcome = AutostartOutcome.timeout(LABEL, 1000);

        assertEquals(AutostartOutcome.State.TIMEOUT, outcome.state());
        assertEquals("error=no reply from the accessibility service within 1000 ms",
                outcome.format());
    }

    @Test
    public void aBlankLabelIsRefusedBeforeThereIsALabel() {
        AutostartOutcome outcome = AutostartOutcome.refusedBlankLabel();

        assertEquals(AutostartOutcome.State.REFUSED, outcome.state());
        assertNull(outcome.label());
        assertEquals("error=blank label: there is no row to walk", outcome.format());
    }

    @Test
    public void aMainThreadCallIsRefusedWithItsOwnMessage() {
        AutostartOutcome outcome = AutostartOutcome.refusedOnMainThread(LABEL);

        assertEquals(AutostartOutcome.State.REFUSED, outcome.state());
        assertEquals(LABEL, outcome.label());
        assertTrue(outcome.format().startsWith("error="));
        assertTrue(outcome.format().contains("background thread"));
    }

    @Test
    public void anEmptyMessageStillPrintsSomething() {
        AutostartOutcome outcome = AutostartOutcome.error(LABEL, "  ");

        assertEquals("error=request failed", outcome.format());
    }

    @Test
    public void toStringIsTheReplyText() {
        AutostartOutcome outcome = AutostartOutcome.row(LABEL, false, true);

        assertEquals(outcome.format(), outcome.toString());
    }

    @Test
    public void theValueIsAValue() {
        assertEquals(AutostartOutcome.row(LABEL, false, true),
                AutostartOutcome.row(LABEL, false, true));
        assertEquals(AutostartOutcome.row(LABEL, false, true).hashCode(),
                AutostartOutcome.row(LABEL, false, true).hashCode());
        assertNotEquals(AutostartOutcome.row(LABEL, false, true),
                AutostartOutcome.row(LABEL, true, true));
        assertNotEquals(AutostartOutcome.notFound(LABEL),
                AutostartOutcome.noSwitch(LABEL));
    }

    @Test
    public void aReportedRowMapsToTheConsumerText() {
        // The service builds this from the switch state it read after the walk;
        // the ResultReceiver hop itself is Android-only and stays device work.
        AutostartOutcome reported = AutostartOutcome.row(LABEL, false, true);

        assertEquals("result=allowed", reported.format().split("\n")[0]);
    }
}
