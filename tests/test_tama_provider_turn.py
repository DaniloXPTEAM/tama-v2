# SPDX-License-Identifier: GPL-3.0-or-later
"""Run the actual error UPDATE statements in SQLite, not Android or Room."""

import re
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path

DAO = (
    Path(__file__).resolve().parents[1]
    / "android/src/android/app/src/main/java/com/openminis/app/data/db/ChatDao.kt"
)


def error_query(method: str) -> str:
    source = DAO.read_text(encoding="utf-8")
    match = re.search(
        r'@Query\((?:"""\s*(?P<block>UPDATE[^"]+?)\s*"""|"(?P<line>UPDATE[^"\n]+)")\)'
        r"\s+suspend fun " + re.escape(method) + r"\(",
        source,
    )
    if match is None:
        raise AssertionError(f"Could not find {method} SQL in ChatDao")
    return match["block"] or match["line"]


class ProviderTurnSqliteTest(unittest.TestCase):
    def setUp(self):
        work = self.enterContext(tempfile.TemporaryDirectory(prefix="tama-turn-sqlite-"))
        self.path = Path(work) / "room-shape.db"
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute(
                "CREATE TABLE messages (id TEXT PRIMARY KEY, session_id TEXT, role TEXT,"
                " sort_order INTEGER, error_info TEXT)"
            )
            db.executemany(
                "INSERT INTO messages VALUES (?,?,?,?,?)",
                [
                    ("old-reply", "chat-a", "assistant", 1, None),
                    ("new-user", "chat-a", "user", 2, None),
                    ("other-reply", "chat-b", "assistant", 1, "other-failure"),
                ],
            )
        self.exact = error_query("updateAssistantErrorInfo")

    def rows(self):
        with closing(sqlite3.connect(self.path)) as db:
            return dict(db.execute("SELECT id, error_info FROM messages"))

    def test_legacy_query_reproduces_the_wrong_turn_after_reopen(self):
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute(
                error_query("updateLastAssistantError"),
                {"sessionId": "chat-a", "errorInfo": "synthetic-403"},
            )
        self.assertEqual(self.rows()["old-reply"], "synthetic-403")

    def test_no_reply_wrong_session_and_user_row_cannot_be_stamped(self):
        original = self.rows()
        with closing(sqlite3.connect(self.path)) as db, db:
            for row_id in ("unsaved-reply", "other-reply", "new-user"):
                result = db.execute(
                    self.exact,
                    {"sessionId": "chat-a", "messageId": row_id, "errorInfo": "synthetic-403"},
                )
                self.assertEqual(result.rowcount, 0)
        self.assertEqual(self.rows(), original)

    def test_late_write_and_clear_only_touch_the_saved_assistant(self):
        with closing(sqlite3.connect(self.path)) as db, db:
            db.executemany(
                "INSERT INTO messages VALUES (?,?,?,?,?)",
                [
                    ("failed-tool-turn", "chat-a", "assistant", 3, None),
                    ("later-user", "chat-a", "user", 4, None),
                    ("later-reply", "chat-a", "assistant", 5, "later-failure"),
                ],
            )
        original = self.rows()
        params = {"sessionId": "chat-a", "messageId": "failed-tool-turn"}
        with closing(sqlite3.connect(self.path)) as db, db:
            self.assertEqual(
                db.execute(self.exact, dict(params, errorInfo="synthetic-403")).rowcount, 1
            )
        self.assertEqual(self.rows(), dict(original, **{"failed-tool-turn": "synthetic-403"}))
        with closing(sqlite3.connect(self.path)) as db, db:
            self.assertEqual(db.execute(self.exact, dict(params, errorInfo=None)).rowcount, 1)
        self.assertEqual(self.rows(), original)


if __name__ == "__main__":
    unittest.main()
