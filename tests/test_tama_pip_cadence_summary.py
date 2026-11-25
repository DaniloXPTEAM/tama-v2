# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic fixtures for the trace readback. No APK, media, device, or network."""

from __future__ import annotations

import runpy
import sqlite3
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts/android"
PROBE = runpy.run_path(str(SCRIPTS / "summarize-pip-cadence.py"))
BASE = 10_000_000_000


class ReadbackTests(unittest.TestCase):
    def setUp(self) -> None:
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.bounds = Path(folder.name) / "windows.tsv"
        self.bounds.write_text(
            "".join(
                f"{mode}\t{BASE + i * 20_000_000_000}\t{BASE + i * 20_000_000_000 + 12_600_000_000}\t432\n"
                for i, mode in enumerate(PROBE["MODES"])
            ),
            encoding="ascii",
        )
        self.phases = PROBE["window_query"](self.bounds)
        self.db.executescript(f"""
        CREATE TABLE process (upid INT, pid INT, name TEXT);
        CREATE TABLE thread (upid INT, utid INT, name TEXT);
        CREATE TABLE thread_track (id INT, utid INT);
        CREATE TABLE slice (track_id INT, ts INT, dur INT, name TEXT);
        CREATE TABLE actual_frame_timeline_slice (
          upid INT, ts INT, dur INT, display_frame_token INT, surface_frame_token INT,
          present_type TEXT, jank_type TEXT
        );
        INSERT INTO process VALUES (1,432,'Test'),(2,567,'/system/bin/surfaceflinger'),(3,789,'other');
        INSERT INTO thread VALUES (2,20,'surfaceflinger'),(3,30,'other');
        INSERT INTO thread_track VALUES (200,20),(300,30);
        INSERT INTO actual_frame_timeline_slice VALUES
          (1,{BASE + 1_000_000},{12_000_000},200,1,'On-time Present','None'),
          (2,{BASE + 5_000_000},{25_000_000},200,NULL,'On-time Present','None'),
          (1,{BASE + 90_000_000},{9_000_000},201,2,'Dropped Frame','App Deadline Missed'),
          (2,{BASE + 95_000_000},{20_000_000},201,NULL,'Late Present','None'),
          (3,{BASE + 750_000},{22_000_000},200,3,'On-time Present','None');
        INSERT INTO slice VALUES
          (200,{BASE + 6_000_000},{3_000_000},'composite 200'),
          (200,{BASE + 6_000_000},{4_000_000},'composite 999'),
          (200,{BASE + 96_000_000},{5_000_000},'composite 201'),
          (300,{BASE + 6_000_000},{999_000_000},'composite 200');
        """)

    def query(self, key: str) -> list[tuple]:
        return self.db.execute(PROBE[key].format(phases=self.phases)).fetchall()

    def test_display_needs_surface_and_compositor_tokens(self) -> None:
        actual = self.query("PRESENT")
        self.assertEqual(len(actual), 2)
        # Actual SurfaceFlinger endpoint, not the end of the app frame.
        self.assertEqual(
            actual[0],
            (
                "webp_1",
                200,
                1,
                "On-time Present",
                "None",
                BASE + 30_000_000,
                29_000_000,
                17_000_000,
            ),
        )
        self.assertEqual(actual[1][3], "Dropped Frame")

    def test_only_matching_compositor_slice_counts(self) -> None:
        self.assertEqual(self.query("COMPOSITION"), [("webp_1", 3_000_000)])
        self.assertCountEqual(
            self.query("COMPOSITOR_WINDOW"), [("webp_1", i * 1_000_000) for i in (3, 4, 5)]
        )

    def test_ambiguous_duplicate_is_not_measured(self) -> None:
        self.db.execute(
            "INSERT INTO slice SELECT * FROM slice WHERE track_id=200 AND name='composite 200'"
        )
        self.assertEqual(self.query("COMPOSITION"), [])

    def test_composition_is_independent_of_a_valid_present_fence(self) -> None:
        self.db.execute(
            "UPDATE actual_frame_timeline_slice SET present_type='Unknown Present' WHERE upid=2"
        )
        self.assertIsNone(self.query("PRESENT")[0][5])
        self.assertEqual(self.query("COMPOSITION"), [("webp_1", 3_000_000)])
        self.db.execute(
            "UPDATE slice SET name='composite' WHERE track_id=200 AND name='composite 200'"
        )
        self.assertEqual(self.query("COMPOSITION"), [])

    def test_duplicate_display_token_is_ambiguous(self) -> None:
        self.db.execute(
            "INSERT INTO actual_frame_timeline_slice SELECT * FROM actual_frame_timeline_slice WHERE upid=2 AND display_frame_token=200"
        )
        self.assertIsNone(self.query("PRESENT")[0][5])
        self.assertEqual(self.query("COMPOSITION"), [])

    def test_repeated_and_invalid_timestamps_are_not_presented_twice(self) -> None:
        valid = dict(
            mode="webp_1",
            surface_frame_token="1",
            display_frame_token="200",
            present_type="On-time Present",
            jank_type="None",
            display_ns="3000000",
            app_to_present_ns="2000000",
            ready_to_present_ns="1000000",
        )
        same_display = dict(valid, surface_frame_token="9")
        invalid = dict(valid, display_frame_token="201", display_ns="", app_to_present_ns="")
        rows = [valid, valid, same_display, invalid]
        summary = PROBE["summarize"](rows, "webp_1")
        self.assertEqual((summary["surface_events"], summary["display_frames"]), (3, 1))
        rows.append(dict(same_display, display_ns="7000000"))
        self.assertEqual(PROBE["summarize"](rows, "webp_1")["display_frames"], 1)

    def test_incoherent_process_is_rejected(self) -> None:
        self.bounds.write_text(self.bounds.read_text().replace("432", "678", 1))
        with self.assertRaises(ValueError):
            PROBE["window_query"](self.bounds)

    def test_missing_mode_is_rejected(self) -> None:
        self.bounds.write_text("\n".join(self.bounds.read_text().splitlines()[:3]))
        with self.assertRaises(ValueError):
            PROBE["window_query"](self.bounds)


if __name__ == "__main__":
    unittest.main()
