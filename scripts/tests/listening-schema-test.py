"""Exercise the v8 listening migration and recording-key index in SQLite."""
import sqlite3
import subprocess
import sys


def main():
    *migration, plays = subprocess.check_output(
        ["java", "-cp", sys.argv[1], "com.homeswitch.launcher.MusicVibeTest", "--sql"], text=True
    ).splitlines()
    with sqlite3.connect(":memory:") as db:
        db.executescript("""
            CREATE TABLE playback(profile TEXT, mode TEXT, content_id TEXT, title TEXT, creator TEXT,
                started INTEGER, ended INTEGER, played_ms INTEGER, duration_ms INTEGER, completion TEXT,
                end_reason TEXT, kind TEXT);
            CREATE TABLE feedback_event(profile TEXT, mode TEXT, content_id TEXT, value INTEGER, ts INTEGER);
            INSERT INTO playback VALUES('p', 'm', 'old', 'Song', 'Artist', 20, 40, 180, 200, 'mostly', 'exit', 'song');
            INSERT INTO feedback_event VALUES('p', 'm', 'old', 1, 10);
        """)
        for statement in migration:
            db.execute(statement)
        db.executemany(
            "INSERT INTO playback(profile,mode,content_id,title,creator,started,ended,played_ms,duration_ms,completion,"
            "end_reason,kind,recording_key,music_part) VALUES('p', ?, ?, 'Song', 'Artist', ?, 60, 200, 200, 'completed',"
            " 'ended', 'song', 'artist|song', 'MORNING')",
            [("m", "first", 30), ("m", "alternate", 40), ("other", "private", 50)],
        )
        args = ("p", "m", "artist|song", 35)
        assert [row[1] for row in db.execute(plays, args)] == ["alternate"]
        assert any("playback_listening" in row[3] for row in db.execute("EXPLAIN QUERY PLAN " + plays, args))
        assert db.execute("SELECT value,ts,recording_key FROM feedback_event").fetchone() == (1, 10, None)
        legacy = plays.replace("recording_key IS ?", "recording_key IS NULL")
        assert [row[1] for row in db.execute(legacy, ("p", "m", 10))] == ["old"]
        assert db.execute("SELECT recommended_at FROM playback WHERE content_id='old'").fetchone() == (None,)
        db.execute("UPDATE playback SET recommended_at=25 WHERE content_id='first'")
        assert db.execute("SELECT recommended_at,started,played_ms FROM playback WHERE content_id='first'").fetchone() == (25, 30, 200)
    print("History v6 → v8 listening migration, upload aliases, and recommendation timestamps passed.")


if __name__ == "__main__":
    main()
