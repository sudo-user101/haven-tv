package com.homeswitch.launcher;

final class SongMatchTest {
    public static void main(String[] args) {
        check("Water".equals(SongMatch.title("Tyla – Water [Official Video] (ft. Someone)", "Tyla")), "YouTube decorations");
        check("Cuff It".equals(SongMatch.title("Cuff It feat. Guest", "Beyoncé")), "unbracketed feature");
        check(SongMatch.matches("Beyoncé", "Cuff It [Official Music Video]", "Beyonce", "CUFF IT"), "accent and case");
        check(SongMatch.matches("Earth, Wind & Fire", "September [HD]", "Earth, Wind & Fire", "September"), "band and bracket");
        check(!SongMatch.matches("Tyla", "Water", "Someone", "Water"), "same song title by a different artist");
        check(!SongMatch.matches("Tyla", "Water", "Tyla", "Water (Remix)"), "different recording");
        check(!SongMatch.matches("", "", "", ""), "empty artist and title");
        String[] labels = {"(Official Video)", "[Fan Video]", "Audio", "(Audio with a picture)",
                "– Live at Madison Square Garden", "(Live)", "(Unreleased)"};
        for (String label : labels) {
            SongMatch.Upload upload = new SongMatch.Upload("Juice WRLD - Topic", "Cuffed", "Juice WRLD – Cuffed " + label);
            check("Juice WRLD".equals(upload.artist) && "Cuffed".equals(upload.title), "Canonical upload " + label);
            check(upload.live == label.contains("Live"), "Live pill marker " + label);
        }
        SongMatch.Upload fan = new SongMatch.Upload("Fan Channel", "Juice WRLD — Cuffed (Fan Video)", null);
        check("Juice WRLD".equals(fan.artist) && "Cuffed".equals(fan.title), "Resolve song credit from fan upload");
        check("Live Forever".equals(new SongMatch.Upload("Oasis", "Live Forever", null).title), "Keep a real title");
        check(!SongVideo.savedIdentity("JayDaYoungan - Case Closed (Official Video)", "JayDaYoungan",
                "Young Dolph", "Case Closed", false), "Reject a conflicting saved upload");
        check(SongVideo.savedIdentity("Case Closed (Official Video)", "Young Dolph",
                "Young Dolph", "Case Closed", false), "Accept a title-only upload from the artist");
        check(!SongVideo.savedIdentity("DaBaby - Rockstar (feat. Roddy Ricch) [Official Video]",
                "DaBaby", "Post Malone", "Rockstar", true),
                "A trusted uploader cannot override a conflicting lead credit");
        check(!SongVideo.savedIdentity("Post Malone - Rockstar Again (Official Video)", "Post Malone",
                "Post Malone", "Rockstar", true), "A title substring cannot identify a track");
        check(SongVideo.savedIdentity("Post Malone - rockstar ft. 21 Savage (Official Video)", "Post Malone",
                "Post Malone", "Rockstar", false), "Accept exact title and primary credit with a feature");
        check(SongVideo.savedIdentity("Piano City, Kelvin Momo & Thatohatsi - Amalanga (ft. Major League DJz)",
                "Piano City", "Kelvin Momo", "Amalanga", false), "Keep explicitly credited collaborations");
        check(SongVideo.savedIdentity("Migos - Bad and Boujee (feat. Lil Uzi Vert) [Official Video]", "Migos ATL",
                "Migos", "Bad and Boujee", true), "Use the verified Migos ATL alias");
        String[] collaboration = SongVideo.collaborationDisplay("Future & Lil Uzi Vert - That's It", "Lil Uzi Vert",
                "Future & Lil Uzi Vert - That's It [Official Music Video]");
        check(collaboration != null && "That's It".equals(collaboration[0])
                && "Future & Lil Uzi Vert".equals(collaboration[1]), "Show both artists once beside the song title");
        check(SongVideo.collaborationDisplay("That's It", "Someone Else",
                "Future & Lil Uzi Vert - That's It [Official Music Video]") == null,
                "Keep unrelated credits out of the artist label");
        String parties = "Kamo Mphela, Aymos, QUE DJ & Jay Music - Partii [Feat. SpacePose]";
        String[] partyCredit = SongVideo.collaborationDisplay(parties, "Kamo Mphelaxx",
                parties + " (Official Music Video)");
        check(partyCredit != null && "Partii [Feat. SpacePose]".equals(partyCredit[0])
                && "Kamo Mphela, Aymos, QUE DJ & Jay Music".equals(partyCredit[1]),
                "The Partii upload displays one title and one collaborator credit");
        String promo = "CPC STARS - Umdantso ( Official music video ) | Tshiamo | Babyface womdantso | Kortes | Sphocky | CPC";
        String[] promoCredit = SongVideo.collaborationDisplay(promo, "ChristianProgressiveCollege", promo);
        check(promoCredit != null && "Umdantso".equals(promoCredit[0]) && "CPC STARS".equals(promoCredit[1]),
                "Use the credited performer and track title from the pipe-delimited upload");
        check(SongVideo.collaborationDisplay("Different song", "ChristianProgressiveCollege", promo) == null,
                "A mismatched upload cannot supply the display credits");
        System.out.println("Music artwork title and artist matching passed.");
    }

    private static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
    }
}
