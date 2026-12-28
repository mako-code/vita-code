import sqlite3
import unittest
from pathlib import Path
from check_frames import compare


def report(cpu=5, late=0):
    return {"context": {"build": {"fingerprint": "pixel"}, "compilationMode": "verify"},
            "benchmarks": [{"name": "scrollConversation", "sampledMetrics": {
                "frameDurationCpuMs": {"runs": [[cpu] * 100] * 2},
                "frameOverrunMs": {"runs": [[1] * late + [-1] * (100 - late)] * 2},
            }}]}


class FrameChecks(unittest.TestCase):
    def test_presentations_use_the_display_clock_and_ignore_other_layers(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.executescript("""
            CREATE TABLE process(upid, name);
            CREATE TABLE thread(utid, upid);
            CREATE TABLE thread_track(id, utid);
            CREATE TABLE slice(id, track_id, name, ts, dur);
            INSERT INTO process VALUES (1, 'dev.mako.vita.code');
            CREATE TABLE actual_frame_timeline_slice(
                upid, layer_name, surface_frame_token, display_frame_token, ts, dur, present_type);
            INSERT INTO actual_frame_timeline_slice VALUES
                (1, 'dev.mako.vita.code.MainActivity', 11, 1, 0, 100, 'On-time Present'),
                (1, 'dev.mako.vita.code.MainActivity', 12, 1, 0, 200, 'Late Present'),
                (1, 'Wave', 13, 2, 0, 300, 'On-time Present'),
                (1, 'dev.mako.vita.code.MainActivity', 14, 3, 0, 400, 'Late Present'),
                (1, 'dev.mako.vita.code.MainActivity', 15, 4, 0, 500, 'Dropped Frame'),
                (1, 'dev.mako.vita.code.MainActivity', 16, 5, 0, 600, 'Late Present'),
                (2, NULL, NULL, 1, 0, 1000000, 'On-time Present'),
                (2, NULL, NULL, 2, 0, 5000000, 'On-time Present'),
                (2, NULL, NULL, 3, 0, 9300000, 'On-time Present');
        """)
        query = Path(__file__).with_name("display_frames.sql").read_text()
        self.assertEqual((5, 1, 1, 1, 1, 0, 0, 8.3), db.execute(query).fetchone())
        db.executescript("""
            INSERT INTO process VALUES (3, 'dev.mako.vita.code.trial');
            INSERT INTO actual_frame_timeline_slice VALUES
                (3, 'TX - VRI-dev.mako.vita.code.trial/dev.mako.vita.code.trial.Launcher#123',
                 20, 1, 0, 100, 'On-time Present'),
                (3, 'TX - Wave#456', 21, 2, 0, 200, 'On-time Present'),
                (3, 'dev.mako.vita.code.MainActivity', 22, 3, 0, 300, 'On-time Present');
        """)
        trial = query.replace("p.name = 'dev.mako.vita.code'", "p.name = 'dev.mako.vita.code.trial'")
        self.assertEqual((2, 0, 0, 1, 1, 0, 0, 8.3), db.execute(trial).fetchone())
        # A trace may start long before the first gesture. Intervals never span two runs.
        db.executescript("""
            INSERT INTO process VALUES (4, 'dev.mako.vita.code.benchmark');
            INSERT INTO thread VALUES (80, 4), (90, 1);
            INSERT INTO thread_track VALUES (8, 80), (9, 90);
            INSERT INTO slice VALUES (1, 8, 'measureBlock', 100, 5000000),
                                     (2, 8, 'measureBlock', 30000000000, 30000000),
                                     (3, 9, 'measureBlock', 0, 10000000);
            INSERT INTO actual_frame_timeline_slice VALUES
                (3, 'dev.mako.vita.code.trial.Launcher', 30, 1, 100, 100, 'On-time Present'),
                (3, 'dev.mako.vita.code.trial.Launcher', 31, 2, 5000100, 100, 'Dropped Frame'),
                (3, 'dev.mako.vita.code.trial.Launcher', 32, 6, 30000000001, 100, 'On-time Present'),
                (3, 'dev.mako.vita.code.trial.Launcher', 33, 7, 30008000000, 100, 'On-time Present'),
                (2, NULL, NULL, 6, 30000000001, 1000000, 'On-time Present'),
                (2, NULL, NULL, 7, 30008000000, 1000000, 'On-time Present');
        """)
        self.assertEqual((3, 0, 0, 1, 1, 0, 0, 8.0), db.execute(trial).fetchone())

    def test_both_budgets(self):
        for cpu, late, expected in [(6, 2, False), (6.1, 0, True), (5, 3, True)]:
            self.assertEqual(expected, compare(report(), report(cpu, late), ["scrollConversation"]))

    def test_clustered_misses_with_unchanged_average(self):
        spread = report()
        spread["benchmarks"][0]["sampledMetrics"]["frameOverrunMs"]["runs"] = [[1, -1] * 50] * 2
        self.assertTrue(compare(spread, report(late=50), ["scrollConversation"]))

    def test_invalid_reports_cannot_pass(self):
        other = report()
        other["context"]["build"]["fingerprint"] = "other"
        partial = report()
        partial["benchmarks"][0]["sampledMetrics"]["frameOverrunMs"]["runs"].pop()
        for candidate in [other, partial, report(float("nan")), {"context": other["context"], "benchmarks": []}]:
            with self.assertRaises(ValueError):
                compare(report(), candidate, ["scrollConversation"])
        with self.assertRaises(ValueError):
            compare(report(), report(), ["switchTabs"])


if __name__ == "__main__":
    unittest.main(buffer=True)
