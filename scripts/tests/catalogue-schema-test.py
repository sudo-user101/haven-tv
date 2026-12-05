"""Run the production v6 migration and catalogue pruning against a reopened SQLite file."""

from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile


def check(path, sql):
    *migration, trim, trim_routes, orphans, read = sql
    with sqlite3.connect(path) as db:
        db.executescript("""
            PRAGMA foreign_keys=ON;
            CREATE TABLE playback (id TEXT PRIMARY KEY, strategy TEXT);
            INSERT INTO playback VALUES ('previous', 'related');
            PRAGMA user_version=5;
        """)
        db.executescript("BEGIN;\n" + ";\n".join(migration) + ";\nPRAGMA user_version=6;\nCOMMIT;")
        assert db.execute("PRAGMA user_version").fetchone() == (6,)
        assert db.execute("SELECT * FROM playback").fetchone() == ("previous", "related")
        db.executemany(
            "INSERT INTO catalogue (provider,content_id,title,parent_id,first_seen,last_verified,availability) "
            "VALUES ('youtube', ?, 'Trailer', 'tmdb:movie:1', ?, ?, 1)",
            ((str(i), i, i) for i in range(20_003)),
        )
        add_route = "INSERT INTO catalogue_route VALUES (?, ?, ?, 'youtube', ?, ?, ?)"
        db.executemany(add_route, (("viewer", "mode1", "app", str(i), '{"preview":true}', i) for i in range(20_003)))
        db.execute(add_route, ("viewer", "mode2", "app", "20002", '{"preview":false}', 20_002))
        db.execute("UPDATE catalogue SET last_verified=20003 WHERE content_id='0'")
        db.execute(trim)
        assert db.execute("SELECT COUNT(*) FROM catalogue").fetchone() == (20_000,)
        assert db.execute("SELECT COUNT(*) FROM catalogue_route").fetchone() == (20_001,)
        assert db.execute("SELECT first_seen,last_verified FROM catalogue WHERE content_id='0'").fetchone() == (0, 20_003)
        db.executemany(add_route, (("", "", "public", str(i), "{}", i) for i in range(4, 20_003)))
        db.execute(add_route, ("", "", "verified", "20002", "{}", 20_003))
        db.execute(trim_routes)
        db.execute(orphans)
        assert db.execute("SELECT COUNT(*) FROM catalogue_route").fetchone() == (40_000,)
        assert db.execute("PRAGMA foreign_key_check").fetchall() == []

    with sqlite3.connect(path) as db:
        db.execute("PRAGMA foreign_keys=ON")
        assert db.execute("SELECT COUNT(*) FROM catalogue").fetchone()[0] <= 20_000
        mode1 = db.execute(read, ("viewer", "mode1", "app", "verified", "app")).fetchall()
        mode2 = db.execute(read, ("viewer", "mode2", "app", "verified", "app")).fetchall()
        visitor = db.execute(read, ("visitor", "mode1", "app", "verified", "app")).fetchall()
        assert mode1[0] == ("app", '{"preview":true}', "tmdb:movie:1")
        assert mode2[0] == ("app", '{"preview":false}', "tmdb:movie:1")
        assert mode1[-1:] == mode2[-1:] == visitor == [("verified", "{}", "tmdb:movie:1")]
        db.execute("UPDATE catalogue SET availability=0 WHERE content_id='20002'")
        assert db.execute(read, ("visitor", "mode1", "app", "verified", "app")).fetchall() == []
        db.execute("DELETE FROM catalogue_route WHERE profile='viewer' AND mode='mode1'")
        db.execute(orphans)
        assert db.execute("SELECT mode FROM catalogue_route WHERE profile='viewer'").fetchall() == [("mode2",)]
        assert db.execute("SELECT COUNT(*) FROM catalogue_route WHERE profile=''").fetchone()[0] > 0


if __name__ == "__main__":
    output = subprocess.check_output(
        ["java", "-cp", sys.argv[1], "com.homeswitch.launcher.CatalogueRotationTest", "--sql"], text=True
    ).splitlines()
    with tempfile.TemporaryDirectory(prefix="haven-catalogue-fixture-") as directory:
        check(Path(directory) / "history.db", output)
    print("History v5 → v6 migration, catalogue caps, scope isolation and reopen passed.")
