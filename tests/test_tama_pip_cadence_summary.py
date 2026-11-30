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

    def habitat_fixture(self) -> None:
        layer = "ai.tama.assistant.tamav2test/androidx.activity.ComponentActivity(BLAST)#11"
        args = {1: {"Layer name": layer, "Is Buffer?": "Yes"}}
        self.db.create_function("trace_end", 0, lambda: BASE + 100_000_000_000)
        self.db.create_function("extract_arg", 2, lambda index, key: args.get(index, {}).get(key))
        self.db.executescript(f"""
        ALTER TABLE actual_frame_timeline_slice ADD COLUMN id INT;
        ALTER TABLE actual_frame_timeline_slice ADD COLUMN arg_set_id INT;
        UPDATE actual_frame_timeline_slice SET id = rowid, arg_set_id = 1 WHERE upid = 1;
        ALTER TABLE slice ADD COLUMN depth INT DEFAULT 0;
        INSERT INTO thread VALUES (1,10,'RenderThread'),(1,11,'main');
        INSERT INTO thread_track VALUES (100,10),(110,11);
        INSERT INTO slice VALUES
          (100,{BASE + 2_000_000},6000000,'prepareAndDraw 1',0),
          (100,{BASE + 3_000_000},2200000,'Upload Texture [320x320]',1),
          (100,{BASE + 3_100_000},800000,'Texture upload(17) 320x320',2),
          (100,{BASE + 4_000_000},900000,'Texture upload(99) 1024x1024',2),
          (100,{BASE + 9_000_000},200000,'Texture upload(18) 320x320',0),
          (110,{BASE + 3_100_000},7000000,'Texture upload(13) 320x320',2);
        """)

    def habitat_rows(self) -> list[dict[str, str]]:
        cursor = self.db.execute(PROBE["HABITAT_FRAMES"].format(phases=self.phases))
        keys = [c[0] for c in cursor.description]
        return [dict(zip(keys, map(str, r), strict=True)) for r in cursor]

    def test_habitat_rt_animation_upload_and_composite_share_the_presented_chain(self) -> None:
        self.habitat_fixture()
        result = PROBE["summarize_habitat"](self.habitat_rows(), "webp_1")
        self.assertEqual(result["complete_token_chains"], 1)
        self.assertEqual(result["rt_animation_chains"], 1)
        self.assertEqual(result["sf_composite_matched_wall"]["p95_us"], 3000)
        self.assertEqual(result["renderthread_matched_wall"]["p95_us"], 6000)
        self.assertEqual(result["hwui_write_pixels_slices"], 1)
        self.assertEqual(result["hwui_bitmap_proxy_slices"], 1)
        self.assertEqual(result["hwui_write_pixels_wall_per_upload_frame"]["p95_us"], 800)
        self.assertEqual(result["hwui_bitmap_proxy_wall_per_upload_frame"]["p95_us"], 2200)
        self.assertEqual(self.query("HABITAT_UPLOAD_PROBE"), [(4,)])

    def test_habitat_ui_driven_draw_and_resident_pose_need_no_upload_event(self) -> None:
        self.habitat_fixture()
        self.db.execute("UPDATE slice SET name='DrawFrames 1' WHERE name='prepareAndDraw 1'")
        self.db.execute("DELETE FROM slice WHERE depth > 0")
        result = PROBE["summarize_habitat"](self.habitat_rows(), "webp_1")
        self.assertEqual(result["complete_token_chains"], 1)
        self.assertEqual(result["rt_animation_chains"], 0)
        self.assertEqual(result["hwui_bitmap_proxy_wall_per_upload_frame"]["p95_us"], None)

    def test_habitat_rejects_display_hal_end_even_with_a_matching_render_scope(self) -> None:
        self.habitat_fixture()
        self.db.execute(
            "UPDATE actual_frame_timeline_slice SET jank_type='Unknown Jank, Display HAL' WHERE upid=2"
        )
        result = PROBE["summarize_habitat"](self.habitat_rows(), "webp_1")
        for key in ("display_frames", "complete_token_chains", "hwui_write_pixels_slices"):
            self.assertEqual(result[key], 0)

    def test_habitat_does_not_fall_back_to_global_or_ambiguous_scopes(self) -> None:
        self.habitat_fixture()
        self.db.execute("UPDATE slice SET name='composite' WHERE name='composite 200'")
        result = PROBE["summarize_habitat"](self.habitat_rows(), "webp_1")
        self.assertEqual(result["display_frames"], 1)
        self.assertEqual(result["complete_token_chains"], 0)
        self.db.execute("INSERT INTO slice SELECT * FROM slice WHERE name='prepareAndDraw 1'")
        result = PROBE["summarize_habitat"](self.habitat_rows(), "webp_1")
        self.assertEqual(result["renderthread_matched_wall"]["n"], 0)

    def test_habitat_does_not_borrow_another_layer_in_the_same_process(self) -> None:
        self.habitat_fixture()
        self.db.create_function(
            "extract_arg", 2, lambda _, key: "PopupWindow" if key == "Layer name" else "Yes"
        )
        self.assertEqual(self.habitat_rows(), [])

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
