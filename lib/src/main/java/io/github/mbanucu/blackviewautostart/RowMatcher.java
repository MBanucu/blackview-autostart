package io.github.mbanucu.blackviewautostart;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pairs an autostart row's label with the switch drawn beside it.
 *
 * <p>DokeOS gives the two halves stable view IDs —
 * {@code com.blackview.systemmanager:id/autoboot_item_title} and
 * {@code com.blackview.systemmanager:id/autoboot_item_switch} — so the ID path
 * is the primary key: the switch is taken from the title's own row (the nearest
 * common ancestor that holds exactly one title and one switch), not from screen
 * geometry. A row whose switch lives elsewhere must not borrow its neighbour's.
 *
 * <p>Older builds, and the ROM's own fallback screen, expose no such IDs, and
 * the label is not clickable. The original pairing stays as the fallback: a
 * checkable node is paired with the label whose vertical bounds overlap it most.
 * That path is why a caller can still request a row by label alone.
 *
 * <p>This class knows nothing about {@code AccessibilityNodeInfo};
 * {@link AutostartService} snapshots the tree into {@link Node}s first, so the
 * decision runs in a plain JVM test without a device.
 */
final class RowMatcher {

    /** Resource name (the part after {@code :id/}) of a row's label. */
    static final String TITLE_ID = "autoboot_item_title";

    /** Resource name of the checkable switch beside a row's label. */
    static final String SWITCH_ID = "autoboot_item_switch";

    private RowMatcher() {
    }

    /** A plain description of one accessibility node, in tree order. */
    static final class Node {
        /** Unique index into the snapshot; the service uses it to get the node back. */
        final int index;
        /** Index of the parent, or {@code -1} for the root. */
        final int parent;
        /** Full view-id resource name, or null when the node has none. */
        final String viewId;
        /** Visible text, already falling back to the content description. */
        final String text;
        final boolean checkable;
        final boolean checked;
        final int left;
        final int top;
        final int right;
        final int bottom;

        Node(int index, int parent, String viewId, String text,
                boolean checkable, boolean checked,
                int left, int top, int right, int bottom) {
            this.index = index;
            this.parent = parent;
            this.viewId = viewId;
            this.text = text;
            this.checkable = checkable;
            this.checked = checked;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    /** The row a label resolves to; {@link #box} is null when it has no switch. */
    static final class Match {
        /** The row's label as the screen shows it. */
        final String label;
        /** The switch to tap, or null for a row without one. */
        final Node box;
        /** Whether the pairing came from the vendor IDs rather than overlap. */
        final boolean byId;

        Match(String label, Node box, boolean byId) {
            this.label = label;
            this.box = box;
            this.byId = byId;
        }
    }

    /**
     * Resolves {@code label} to a row. ID pairing wins; the overlap walk is the
     * fallback when the IDs are absent or do not describe one row.
     *
     * @return null when no row carries the label; a match with a null box when
     *     the row exists but has no switch
     */
    static Match find(List<Node> nodes, String label) {
        String want = normalize(label);
        if (want.isEmpty()) {
            return null;
        }
        Tree tree = new Tree(nodes);

        Node title = titleWithId(tree, want);
        if (title != null) {
            Node box = switchInSameRow(tree, title);
            if (box != null) {
                return new Match(labelOf(title), box, true);
            }
            // The IDs are there but do not form one row (or the switch is not
            // checkable). Never take a switch from another row: use the old
            // geometry walk, which requires an overlap of its own.
            Match fallback = byOverlap(tree, want);
            if (fallback != null) {
                return fallback;
            }
            return new Match(labelOf(title), null, false);
        }

        Match fallback = byOverlap(tree, want);
        if (fallback != null) {
            return fallback;
        }
        // No checkable node shares the label's band, but the row itself is
        // there. Report it as a row without a switch rather than "not found".
        Node text = firstTextContaining(tree, want);
        return text == null ? null : new Match(labelOf(text), null, false);
    }

    private static Node titleWithId(Tree tree, String want) {
        for (Node node : tree.nodes) {
            if (hasId(node, TITLE_ID) && contains(node.text, want)) {
                return node;
            }
        }
        return null;
    }

    /**
     * The switch in {@code title}'s row. A candidate is accepted only when the
     * lowest common ancestor it shares with the title contains no second title
     * and no second switch, so a switch in the row below is never borrowed.
     */
    private static Node switchInSameRow(Tree tree, Node title) {
        Node best = null;
        int bestDepth = -1;
        for (Node candidate : tree.nodes) {
            if (!candidate.checkable || !hasId(candidate, SWITCH_ID)) {
                continue;
            }
            Node row = tree.lowestCommonAncestor(title, candidate);
            if (row == null || !isOneRow(tree, row, title, candidate)) {
                continue;
            }
            int depth = tree.depthOf(row);
            if (depth > bestDepth) {
                best = candidate;
                bestDepth = depth;
            }
        }
        return best;
    }

    private static boolean isOneRow(Tree tree, Node row, Node title, Node box) {
        int titles = 0;
        int switches = 0;
        for (Node node : tree.nodes) {
            if (!tree.inSubtree(node, row)) {
                continue;
            }
            if (hasId(node, TITLE_ID)) {
                if (node != title) {
                    return false;
                }
                titles++;
            }
            if (hasId(node, SWITCH_ID)) {
                if (node != box) {
                    return false;
                }
                switches++;
            }
        }
        return titles == 1 && switches == 1;
    }

    /** The original walk: the label with the most vertical overlap wins. */
    private static Match byOverlap(Tree tree, String want) {
        for (Node box : tree.nodes) {
            if (!box.checkable) {
                continue;
            }
            Node best = null;
            int bestOverlap = 0;
            for (Node node : tree.nodes) {
                if (node.checkable || node.text == null || node.text.trim().isEmpty()) {
                    continue;
                }
                int overlap = Math.min(node.bottom, box.bottom)
                        - Math.max(node.top, box.top);
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = node;
                }
            }
            if (best != null && contains(best.text, want)) {
                return new Match(labelOf(best), box, false);
            }
        }
        return null;
    }

    private static Node firstTextContaining(Tree tree, String want) {
        for (Node node : tree.nodes) {
            if (!node.checkable && contains(node.text, want)) {
                return node;
            }
        }
        return null;
    }

    private static boolean hasId(Node node, String resourceName) {
        String id = node.viewId;
        if (id == null) {
            return false;
        }
        // Match only the resource name: ":id/name", "id/name" or the name alone.
        return id.equals(resourceName)
                || id.endsWith("/" + resourceName);
    }

    private static String labelOf(Node node) {
        return node.text == null ? "" : node.text.trim();
    }

    private static boolean contains(String text, String want) {
        return text != null && normalize(text).contains(want);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** Parent lookup plus the small tree queries the pairing needs. */
    private static final class Tree {
        final List<Node> nodes;
        final Map<Integer, Node> byIndex = new HashMap<>();

        Tree(List<Node> nodes) {
            this.nodes = nodes;
            for (Node node : nodes) {
                byIndex.put(node.index, node);
            }
        }

        Node parentOf(Node node) {
            return node == null || node.parent < 0 ? null : byIndex.get(node.parent);
        }

        Node lowestCommonAncestor(Node first, Node second) {
            Set<Integer> ancestors = new HashSet<>();
            for (Node node = first; node != null; node = parentOf(node)) {
                ancestors.add(node.index);
            }
            for (Node node = second; node != null; node = parentOf(node)) {
                if (ancestors.contains(node.index)) {
                    return node;
                }
            }
            return null;
        }

        boolean inSubtree(Node node, Node root) {
            int guard = 0;
            for (Node walk = node; walk != null && guard++ <= nodes.size();
                    walk = parentOf(walk)) {
                if (walk == root) {
                    return true;
                }
            }
            return false;
        }

        int depthOf(Node node) {
            int depth = 0;
            int guard = 0;
            for (Node walk = parentOf(node); walk != null && guard++ <= nodes.size();
                    walk = parentOf(walk)) {
                depth++;
            }
            return depth;
        }
    }
}
