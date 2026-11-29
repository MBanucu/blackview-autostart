package io.github.mbanucu.blackviewautostart;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Device-free tests for the row decision: the vendor IDs are the primary key
 * and label/vertical overlap is the fallback.
 */
public class RowMatcherTest {

    private static final String VENDOR = "com.blackview.systemmanager:id/";
    private static final String TITLE = VENDOR + "autoboot_item_title";
    private static final String SWITCH = VENDOR + "autoboot_item_switch";

    @Test
    public void switchWithTheVendorIdWinsEvenWithoutOverlap() {
        List<RowMatcher.Node> nodes = new ArrayList<>();
        nodes.add(node(0, -1, null, null, false, 0, 1200));      // root
        nodes.add(node(1, 0, null, null, false, 0, 1200));       // list
        nodes.add(node(2, 1, null, null, false, 0, 120));        // row
        nodes.add(node(3, 2, null, null, false, 10, 110));       // title holder
        nodes.add(node(4, 3, TITLE, "Phone link proxy", false, 20, 80));
        nodes.add(node(5, 2, null, null, false, 600, 680));      // control area
        // The switch is in the same row but its band does not touch the label's:
        // only the ID, through the row's common ancestor, can pair these two.
        nodes.add(node(6, 5, SWITCH, null, true, 600, 680));

        RowMatcher.Match match = RowMatcher.find(nodes, "phone link proxy");

        assertNotNull(match);
        assertTrue(match.byId);
        assertEquals("Phone link proxy", match.label);
        assertSame(nodes.get(6), match.box);
    }

    @Test
    public void switchFromAnotherRowIsNotBorrowed() {
        List<RowMatcher.Node> nodes = new ArrayList<>();
        nodes.add(node(0, -1, null, null, false, 0, 1200));      // root
        nodes.add(node(1, 0, null, null, false, 0, 1200));       // list
        nodes.add(node(2, 1, null, null, false, 20, 120));       // row A
        nodes.add(node(3, 2, TITLE, "Phone link proxy", false, 40, 100));
        nodes.add(node(4, 1, null, null, false, 220, 320));      // row B
        nodes.add(node(5, 4, TITLE, "Other app", false, 240, 300));
        nodes.add(node(6, 4, SWITCH, null, true, 260, 320));

        RowMatcher.Match match = RowMatcher.find(nodes, "Phone link proxy");

        // Row A exists and has no switch; the neighbour's switch must not be
        // toggled in its place.
        assertNotNull(match);
        assertFalse(match.byId);
        assertEquals("Phone link proxy", match.label);
        assertNull(match.box);

        // The neighbour still resolves through its own ID pair.
        RowMatcher.Match other = RowMatcher.find(nodes, "Other app");
        assertNotNull(other);
        assertTrue(other.byId);
        assertSame(nodes.get(6), other.box);
    }

    @Test
    public void overlapStillPairsWhenTheIdsAreAbsent() {
        List<RowMatcher.Node> nodes = new ArrayList<>();
        nodes.add(node(0, -1, null, null, false, 0, 1200));      // root
        nodes.add(node(1, 0, null, null, false, 0, 120));        // row
        nodes.add(node(2, 1, null, "Phone link proxy", false, 20, 80));
        nodes.add(node(3, 1, null, null, true, 30, 90));

        RowMatcher.Match match = RowMatcher.find(nodes, "Phone link proxy");

        assertNotNull(match);
        assertFalse(match.byId);
        assertEquals("Phone link proxy", match.label);
        assertSame(nodes.get(3), match.box);
    }

    @Test
    public void rowWithoutASwitchIsReportedAsSuch() {
        List<RowMatcher.Node> nodes = new ArrayList<>();
        nodes.add(node(0, -1, null, null, false, 0, 1200));      // root
        nodes.add(node(1, 0, null, null, false, 0, 120));        // row
        nodes.add(node(2, 1, TITLE, "Phone link proxy", false, 20, 80));

        RowMatcher.Match match = RowMatcher.find(nodes, "Phone link proxy");

        assertNotNull(match);
        assertEquals("Phone link proxy", match.label);
        assertNull(match.box);
    }

    @Test
    public void absentLabelHasNoRow() {
        List<RowMatcher.Node> nodes = new ArrayList<>();
        nodes.add(node(0, -1, null, null, false, 0, 1200));
        nodes.add(node(1, 0, TITLE, "Other app", false, 20, 80));

        assertNull(RowMatcher.find(nodes, "Phone link proxy"));
    }

    private static RowMatcher.Node node(int index, int parent, String viewId, String text,
            boolean checkable, int top, int bottom) {
        return new RowMatcher.Node(index, parent, viewId, text, checkable, false,
                0, top, 500, bottom);
    }
}
