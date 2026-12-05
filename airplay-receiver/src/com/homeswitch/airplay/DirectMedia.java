package com.homeswitch.airplay;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class DirectMedia {
    final URI uri;
    final double start;

    private DirectMedia(URI uri, double start) {
        this.uri = uri;
        this.start = start;
    }

    static DirectMedia parse(byte[] body) {
        if (body.length == 0 || body.length > 64 * 1024) return null;
        try {
            String location = null;
            String start = "0";
            if (body.length >= 8 && "bplist00".equals(new String(body, 0, 8, StandardCharsets.US_ASCII))) {
                Object parsed = BPlist.parse(body);
                if (!(parsed instanceof Map)) return null;
                Map<?, ?> values = (Map<?, ?>) parsed;
                Object url = values.get("Content-Location");
                if (url instanceof String) location = (String) url;
                Object position = values.get("Start-Position");
                if (position instanceof Number) start = position.toString();
            } else {
                for (String line : new String(body, StandardCharsets.UTF_8).split("\\r?\\n")) {
                    int colon = line.indexOf(':');
                    if (colon < 1) continue;
                    String key = line.substring(0, colon).trim();
                    String value = line.substring(colon + 1).trim();
                    if ("Content-Location".equalsIgnoreCase(key)) location = value;
                    if ("Start-Position".equalsIgnoreCase(key)) start = value;
                }
            }
            if (location == null || location.length() > 4096) return null;
            URI uri = new URI(location);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getFragment() != null
                    || uri.getPort() != -1 && uri.getPort() != 443) return null;
            // Keep the initial playback path on known public media origins. Android's HLS
            // stack follows playlist URLs itself, so accepting arbitrary playlists here is unsafe.
            String host = uri.getHost();
            if (!host.equalsIgnoreCase("devstreaming-cdn.apple.com")
                    && !host.equalsIgnoreCase("devstreaming.apple.com")) return null;
            double fraction = Double.parseDouble(start);
            return Double.isFinite(fraction) && fraction >= 0 && fraction <= 1
                    ? new DirectMedia(uri, fraction) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
