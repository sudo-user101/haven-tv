package com.homeswitch.launcher;

final class CatalogueSchema {
    static final int VERSION = 6, LIMIT = 20_000;
    static final String[] CREATE = {
            "CREATE TABLE catalogue (provider TEXT NOT NULL, content_id TEXT NOT NULL, url TEXT, title TEXT,"
                    + " creator TEXT, kind TEXT, genre TEXT, parent_id TEXT, published INTEGER, first_seen INTEGER NOT NULL,"
                    + " last_verified INTEGER NOT NULL, availability INTEGER NOT NULL, confidence REAL, source TEXT,"
                    + " PRIMARY KEY(provider, content_id))",
            "CREATE INDEX catalogue_parent ON catalogue(parent_id)",
            "CREATE INDEX catalogue_verified ON catalogue(last_verified)",
            "CREATE TABLE catalogue_route (profile TEXT NOT NULL, mode TEXT NOT NULL, route TEXT NOT NULL,"
                    + " provider TEXT NOT NULL, content_id TEXT NOT NULL, payload TEXT NOT NULL, verified INTEGER NOT NULL,"
                    + " PRIMARY KEY(profile, mode, route, provider, content_id),"
                    + " FOREIGN KEY(provider, content_id) REFERENCES catalogue ON DELETE CASCADE)",
            "CREATE INDEX catalogue_route_item ON catalogue_route(provider, content_id)",
            "CREATE INDEX catalogue_route_verified ON catalogue_route(verified)"
    };
    static final String TRIM = "DELETE FROM catalogue WHERE rowid IN (SELECT rowid FROM catalogue"
            + " ORDER BY last_verified DESC, rowid DESC LIMIT -1 OFFSET " + LIMIT + ")";
    static final String TRIM_ROUTES = "DELETE FROM catalogue_route WHERE rowid IN (SELECT rowid FROM catalogue_route"
            + " ORDER BY verified DESC, rowid DESC LIMIT -1 OFFSET " + (2 * LIMIT) + ")";
    static final String ORPHANS = "DELETE FROM catalogue WHERE NOT EXISTS (SELECT 1 FROM catalogue_route r"
            + " WHERE r.provider=catalogue.provider AND r.content_id=catalogue.content_id)";

    static String read(String eligible, String direct) {
        return "SELECT r.route, r.payload, c.parent_id FROM catalogue_route r JOIN catalogue c USING(provider, content_id)"
                + " WHERE ((r.profile='' AND r.mode='') OR (r.profile=? AND (r.mode=? OR r.mode='')))"
                + " AND r.route IN (" + eligible + ") AND c.availability=1"
                + " ORDER BY (r.route IN (" + direct + ")) DESC, (r.mode<>'') DESC, (r.profile<>'') DESC,"
                + " r.verified DESC, r.rowid DESC";
    }

    static String[] upgrade(int oldVersion, int newVersion) {
        return oldVersion < VERSION && newVersion >= VERSION ? CREATE : new String[0];
    }
}
