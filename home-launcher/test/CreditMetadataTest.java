package com.homeswitch.launcher;

public final class CreditMetadataTest {
    public static void main(String[] args) {
        tmdb();
        tvmaze();
    }

    private static void tmdb() {
        StringBuilder document = new StringBuilder("{\"overview\":\"The crew returns.\","
                + "\"created_by\":[{\"name\":\"Jo\",\"profile_path\":null},{\"name\":\"Fred\"}],"
                + "\"credits\":{\"cast\":[null,{\"character\":\"Unnamed\"}");
        for (int i = 1; i <= 22; i++)
            document.append(",{\"name\":\"Actor ").append(i).append("\",\"profile_path\":\"/head.jpg\","
                    + "\"character\":\"Pilot (voice)\"}");
        document.append("],\"crew\":[{\"name\":\"Dir\",\"job\":\"Director\"},"
                + "{\"name\":\"P1\",\"job\":\"Producer\"},{\"name\":\"P2\",\"job\":\"Executive Producer\"},"
                + "{\"name\":\"Editor\",\"job\":\"Editor\"}]}}");
        CreditMetadata result = CreditMetadata.tmdb(document.toString());
        check(result.cast.size() == 20, "TMDB limits valid cast to 20");
        CreditMetadata.Entry first = result.cast.get(0);
        check("Actor 1".equals(first.name) && "Actor 20".equals(result.cast.get(19).name), "TMDB preserves billing order");
        check("Pilot".equals(first.character) && "https://image.tmdb.org/t/p/w185/head.jpg".equals(first.photo),
                "TMDB keeps characters and headshots");
        check("The crew returns.".equals(result.overview), "TMDB overview");
        check(result.crew.size() == 5, "TMDB keeps all directors, producers and creators");
        check("Directed by".equals(result.crew.get(0).role) && "Produced by".equals(result.crew.get(2).role)
                && "Created by".equals(result.crew.get(4).role), "TMDB crew role labels");
        check(result.crew.get(3).photo == null, "TMDB handles null images");
    }

    private static void tvmaze() {
        StringBuilder document = new StringBuilder("{\"summary\":\"<p>A <b>new</b> series.</p>\",\"_embedded\":{"
                + "\"cast\":[{\"person\":null}");
        for (int i = 1; i <= 21; i++)
            document.append(",{\"person\":{\"name\":\"Actor ").append(i)
                    .append("\",\"image\":{\"medium\":\"https://example.test/actor.jpg\"}},"
                            + "\"character\":{\"name\":\"Captain\"}}");
        document.append("],\"crew\":[{\"type\":\"Creator\",\"person\":{\"name\":\"Creator\"}},"
                + "{\"type\":\"Executive Producer\",\"person\":{\"name\":\"EP 1\"}},"
                + "{\"type\":\"Executive Producer\",\"person\":{\"name\":\"EP 2\"}}]}}");
        CreditMetadata result = CreditMetadata.tvmaze(document.toString());
        check(result.cast.size() == 20 && "Actor 20".equals(result.cast.get(19).name),
                "TVmaze preserves billing and limits only valid cast");
        CreditMetadata.Entry first = result.cast.get(0);
        check("Captain".equals(first.character) && "https://example.test/actor.jpg".equals(first.photo),
                "TVmaze uses the actor's headshot and the character's name");
        check(result.crew.size() == 3 && "Created by".equals(result.crew.get(0).role)
                && "Produced by".equals(result.crew.get(2).role), "TVmaze includes multiple producers");
        check("<p>A <b>new</b> series.</p>".equals(result.overview), "TVmaze supplies the HTML summary for rendering");
        CreditMetadata missing = CreditMetadata.tvmaze("{\"summary\":null,\"_embedded\":null}");
        check(missing.cast.isEmpty() && missing.crew.isEmpty() && missing.overview.isEmpty(), "missing TVmaze metadata");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
