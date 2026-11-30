"""Read the evidence from a recorded blackview-autostart run.

The device suite records the vendor screen with screenstream's UI recorder, so
the row's own checked state is in the run's ``ui-*.json`` snapshots, and the
sample activity's ``AutostartOutcome.format()`` text is in the snapshot it
takes while the activity is in front. This module is the device-free half: it
turns those documents into the two facts the suite asserts, so the parser can
be tested without a phone.
"""

from __future__ import annotations

import json
from pathlib import Path


def walk(node):
    """Yield ``node`` and every descendant, depth first."""
    stack = [node]
    while stack:
        current = stack.pop()
        if not isinstance(current, dict):
            continue
        yield current
        stack.extend(reversed(current.get("children") or []))


def nodes(document):
    """Every node in one screenstream UI snapshot."""
    root = document.get("root") if isinstance(document, dict) else None
    return list(walk(root)) if isinstance(root, dict) else []


def _is_switch(node):
    return (node.get("id") or "").endswith("autoboot_item_switch")


def _is_title(node):
    return (node.get("id") or "").endswith("autoboot_item_title")


def _bounds(node):
    bounds = node.get("bounds")
    if isinstance(bounds, list) and len(bounds) == 4:
        try:
            return [int(value) for value in bounds]
        except (TypeError, ValueError):
            return None
    return None


def _vertical_overlap(one, two):
    return min(one[3], two[3]) - max(one[1], two[1])


def switch_for_label(document, label):
    """The checked state of the switch on the row whose text is ``label``.

    DokeOS puts the title and the switch in separate sibling containers under
    ``autoboot_list``, so ancestry cannot pair them: the nearest common parent
    holds every row. The row is the switch whose vertical bounds overlap the
    title's, preferring the largest overlap. When the label is not in this
    snapshot (the list is scrolled elsewhere), the answer is ``None``; the
    suite skips that snapshot instead of guessing from an unrelated row.
    """
    found = nodes(document)
    if not found:
        return None
    switches = [node for node in found if _is_switch(node)]
    for node in found:
        if not _is_title(node):
            continue
        if (node.get("text") or "").strip() != label:
            continue
        title_bounds = _bounds(node)
        if title_bounds is not None:
            pairs = []
            for switch in switches:
                switch_bounds = _bounds(switch)
                if switch_bounds is None:
                    continue
                overlap = _vertical_overlap(title_bounds, switch_bounds)
                if overlap > 0:
                    pairs.append((overlap, switch))
            if pairs:
                pairs.sort(key=lambda pair: pair[0], reverse=True)
                return bool(pairs[0][1].get("checked"))
        # A snapshot without bounds: fall back to document order, which is the
        # order the vendor list draws its rows in.
        index = found.index(node)
        for switch in found[index:]:
            if _is_switch(switch):
                return bool(switch.get("checked"))
    return None


def switch_sequence(documents, label):
    """The checked states, in recording order, of that one row."""
    states = []
    for document in documents:
        state = switch_for_label(document, label)
        if state is not None:
            states.append(state)
    return states


def outcome_text(document):
    """The sample activity's ``AutostartOutcome.format()`` text, or ``None``."""
    for node in nodes(document):
        if (node.get("id") or "").endswith(":id/outcome"):
            text = (node.get("text") or "").strip()
            return text or None
    return None


def settled_outcome(documents):
    """The first outcome text that is a settled reply, not 'running'."""
    for document in documents:
        text = outcome_text(document)
        if text and (text.startswith("result=") or text.startswith("error=")):
            return text
    return None


def read_snapshots(directory):
    """Load ``ui-*.json`` in recording order (the name is the sequence)."""
    documents = []
    for path in sorted(Path(directory).glob("ui-*.json")):
        try:
            documents.append(json.loads(path.read_text(encoding="utf-8")))
        except (OSError, ValueError):
            continue
    return documents


def rows(document):
    """Every ``(label, checked)`` pair the snapshot shows, for a report."""
    pairs = []
    for node in nodes(document):
        if not _is_switch(node):
            continue
        checked = bool(node.get("checked"))
        pairs.append((checked, node.get("id", "")))
    return pairs
