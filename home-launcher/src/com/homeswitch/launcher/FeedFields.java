package com.homeswitch.launcher;

final class FeedFields {
    static String watchOwner(String page, int start, int subscriberCount) {
        int end = subscriberCount > start ? Math.min(subscriberCount + 200, start + 30_000) : start + 6_000;
        return page.substring(start, Math.min(page.length(), end));
    }
}
