"""Apply the production mix and discovery migrations to SQLite fixtures and check retention."""

from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile


def check(db, statements, discovery_migration):
    *migration, expire, over_mixes, track_counts, over_tracks, ttl, cap, version, scopes, prune = statements
    db.executescript("""
        PRAGMA foreign_keys=ON;
        CREATE TABLE playback (id TEXT PRIMARY KEY, profile TEXT NOT NULL, mode TEXT NOT NULL,
            started INTEGER NOT NULL, title TEXT, tile_label TEXT, music_day TEXT);
        CREATE INDEX playback_scope_start ON playback(profile, mode, started);
        CREATE INDEX playback_music_day ON playback(profile, mode, music_day) WHERE music_day IS NOT NULL;
        CREATE TABLE history_meta (last_prune INTEGER NOT NULL);
        INSERT INTO history_meta VALUES (1);
        INSERT INTO playback VALUES ('existing', 'p1', 'person_1', 20000000000, 'Song', 'Music', '2026-11-19');
        PRAGMA user_version=3;
    """)
    assert db.execute("PRAGMA user_version").fetchone() == (3,)
    db.executescript("BEGIN;\n" + "\n".join(migration) + f"\nPRAGMA user_version={int(version)};\nCOMMIT;")
    assert db.execute("PRAGMA user_version").fetchone() == (4,)
    assert db.execute("SELECT title,tile_label,music_day FROM playback").fetchone() == ("Song", "Music", "2026-11-19")
    assert db.execute("SELECT last_prune FROM history_meta").fetchone() == (1,)
    db.executescript("BEGIN;\n" + "\n".join(discovery_migration) + "\nPRAGMA user_version=5;\nCOMMIT;")
    fields = "strategy, reason_type, related_id, related_title"
    assert db.execute("PRAGMA user_version").fetchone() == (5,)
    assert db.execute(f"SELECT {fields} FROM playback").fetchone() == (None, None, None, None)
    expected = ("related", "liked", "tmdb:movie:1", 'Film "One"')
    db.execute("UPDATE playback SET strategy=?, reason_type=?, related_id=?, related_title=?", expected)
    assert db.execute(f"SELECT {fields} FROM playback").fetchone() == expected
    assert {"mix_track_artist", "mix_track_recording_key"} <= {
        row[1] for row in db.execute("PRAGMA index_list('mix_track')")
    }

    now = 20_000_000_000
    cutoff = now - int(ttl)
    insert = "INSERT INTO mix VALUES (?, 'Mix', 'DJ', 1200000, 'R&B', 2, .8, ?)"
    track = "INSERT INTO mix_track VALUES (?, ?, 1000, NULL, 'Unknown', NULL, .5)"
    db.executemany(insert, [("expired", cutoff), ("near-expiry", cutoff + 1)])
    db.executemany(track, [("expired", 0), ("near-expiry", 0)])
    db.execute("DELETE FROM mix WHERE " + expire, (cutoff,))
    assert db.execute("SELECT video_id FROM mix").fetchall() == [("near-expiry",)]
    assert db.execute("SELECT video_id FROM mix_track").fetchall() == [("near-expiry",)]

    db.executemany(insert, [(f"m{i}", now) for i in range(501)])
    db.execute("DELETE FROM mix WHERE " + over_mixes)
    assert db.execute("SELECT COUNT(*) FROM mix").fetchone() == (500,)
    assert db.execute("SELECT COUNT(*) FROM mix_track").fetchone() == (0,)
    db.executemany(track, ((f"m{i}", j) for i in range(2, 501) for j in range(41)))
    remaining = int(cap)
    for row_id, fetched, count in db.execute(track_counts).fetchall():
        remaining -= count
        if remaining < 0:
            db.execute("DELETE FROM mix WHERE " + over_tracks, (fetched, fetched, row_id))
            break
    assert db.execute("SELECT COUNT(*) FROM mix_track").fetchone() == (int(cap) // 41 * 41,)
    assert db.execute("SELECT COUNT(*) FROM mix_track WHERE video_id='m500'").fetchone() == (41,)
    assert db.execute("PRAGMA foreign_key_check").fetchall() == []

    db.executemany("INSERT INTO playback (id,profile,mode,started) VALUES (?, 'p2', 'person_1', ?)",
                   ((f"recent-{i:05d}", now) for i in range(20_001)))
    db.execute("INSERT INTO playback (id,profile,mode,started) VALUES ('old','p1','person_2',0)")
    for profile, mode in db.execute(scopes).fetchall():
        db.execute("DELETE FROM playback WHERE " + prune, (profile, mode, now - 180 * 86400000, profile, mode))
    assert db.execute("SELECT COUNT(*) FROM playback WHERE profile='p2'").fetchone() == (20_000,)
    assert db.execute("SELECT COUNT(*) FROM playback WHERE id IN ('old','recent-00000')").fetchone() == (0,)
    assert db.execute("SELECT COUNT(*) FROM playback WHERE id='existing'").fetchone() == (1,)


if __name__ == "__main__":
    sql = subprocess.check_output(
        ["java", "-cp", sys.argv[1], "com.homeswitch.launcher.MixDiscoveryTest", "--sql"], text=True
    ).splitlines()
    base = ["java", "-cp", sys.argv[1], "com.homeswitch.launcher.DiscoveryTest", "--sql"]
    migration = subprocess.check_output(base + ["4"], text=True).splitlines()
    assert migration == subprocess.check_output(base + ["3"], text=True).splitlines()
    assert not subprocess.check_output(base + ["5"], text=True)
    with tempfile.TemporaryDirectory(prefix="haven-history-fixture-") as directory:
        with sqlite3.connect(Path(directory) / "history.db") as fixture:
            check(fixture, sql, migration)
    print("History v3 → v4 → v5 migration, mix limits and all-scope retention passed.")
