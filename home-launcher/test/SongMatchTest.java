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
        System.out.println("Music artwork title and artist matching passed.");
    }

    private static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
    }
}
