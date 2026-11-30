#!/usr/bin/env python3
"""Device-free tests for the recorded-run parser.

The suite's phone half is one screen walk; its answers are two plain facts in
snapshot JSON: the switch on the labelled row, and the sample's outcome text.
These tests keep the parser honest without an emulator or a phone.
"""

import json
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import report  # noqa: E402


def node(node_id="", text="", checked=False, children=None, bounds=None):
    return {
        "id": node_id,
        "class": "android.widget.TextView",
        "text": text,
        "checked": checked,
        "bounds": bounds,
        "children": children or [],
    }


def row(label, checked, top=None):
    title = node("com.blackview.systemmanager:id/autoboot_item_title", label)
    switch = node("com.blackview.systemmanager:id/autoboot_item_switch", "",
                  checked)
    if top is not None:
        title["bounds"] = [240, top, 700, top + 86]
        switch["bounds"] = [1176, top - 1, 1352, top + 87]
    return node(children=[title, switch])


def snapshot(*rows, outcome=None, package="com.blackview.systemmanager"):
    children = list(rows)
    if outcome is not None:
        children.append(node(
            "io.github.mbanucu.blackviewautostart.sample:id/outcome", outcome))
    return {"package": package, "root": node(children=children)}


class ReportTests(unittest.TestCase):

    def setUp(self):
        self.documents = [
            snapshot(row("Phone link proxy", True), row("Other", False)),
            snapshot(row("Phone link proxy", False), row("Other", False)),
            snapshot(row("Phone link proxy", True), row("Other", False)),
        ]

    def test_the_sequence_is_read_from_the_labelled_row(self):
        self.assertEqual([True, False, True], report.switch_sequence(
            self.documents, "Phone link proxy"))

    def test_another_row_is_not_mistaken_for_the_label(self):
        only_other = [snapshot(row("Other", True))]
        self.assertEqual([], report.switch_sequence(
            only_other, "Phone link proxy"))

    def test_bounds_pair_the_label_with_its_own_switch(self):
        # The vendor list puts every title and switch under the same list node,
        # so the row must come from the overlapping bounds, not the first
        # switch in the snapshot.
        documents = [snapshot(row("Other", True, top=579),
                             row("Phone link proxy", False, top=819))]
        self.assertEqual([False], report.switch_sequence(
            documents, "Phone link proxy"))

    def test_document_order_pairs_them_when_bounds_are_absent(self):
        documents = [snapshot(row("Phone link proxy", False),
                              row("Other", True))]
        self.assertEqual([False], report.switch_sequence(
            documents, "Phone link proxy"))

    def test_a_scrolled_snapshot_does_not_guess(self):
        scrolled = snapshot(row("Pirika", False))
        self.assertIsNone(report.switch_for_label(scrolled, "Phone link proxy"))

    def test_the_outcome_is_the_sample_node(self):
        document = snapshot(outcome="result=allowed\nlabel=Phone link proxy\n"
                                    "before=off\nafter=on")
        self.assertEqual("result=allowed\nlabel=Phone link proxy\n"
                         "before=off\nafter=on", report.outcome_text(document))

    def test_a_running_outcome_is_not_settled(self):
        documents = [
            snapshot(outcome="outcome: running Phone link proxy…"),
            snapshot(outcome="error=no requested label in the autostart list"),
        ]
        self.assertEqual([], report.switch_sequence(documents, "Phone link proxy"))
        self.assertEqual("error=no requested label in the autostart list",
                         report.settled_outcome(documents))

    def test_snapshots_load_in_recording_order(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            for index, document in enumerate(self.documents, start=1):
                (Path(tmp) / ("ui-%05d.json" % index)).write_text(
                    json.dumps(document), encoding="utf-8")
            loaded = report.read_snapshots(tmp)
        self.assertEqual(3, len(loaded))
        self.assertEqual([True, False, True], report.switch_sequence(
            loaded, "Phone link proxy"))

    def test_an_unreadable_snapshot_is_skipped(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "ui-00001.json").write_text("{not json", encoding="utf-8")
            (Path(tmp) / "ui-00002.json").write_text(
                json.dumps(self.documents[1]), encoding="utf-8")
            loaded = report.read_snapshots(tmp)
        self.assertEqual(1, len(loaded))
        self.assertEqual([False], report.switch_sequence(
            loaded, "Phone link proxy"))


if __name__ == "__main__":
    unittest.main()
