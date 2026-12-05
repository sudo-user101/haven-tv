package com.homeswitch.launcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class DiscoveryCheck {
    public static void main(String[] args) throws Exception {
        CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        if (!args[0].matches("UC[A-Za-z0-9_-]{22}")) throw new IllegalArgumentException("Expected a YouTube channel ID");
        String rss = MixesCheck.fetch("/feeds/videos.xml?channel_id=" + args[0]);
        DocumentBuilderFactory xml = DocumentBuilderFactory.newInstance();
        xml.setNamespaceAware(true);
        xml.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Element feed = xml.newDocumentBuilder().parse(
                new ByteArrayInputStream(rss.getBytes(StandardCharsets.UTF_8))).getDocumentElement();
        NodeList uploads = feed.getElementsByTagNameNS("http://www.w3.org/2005/Atom", "entry");
        String channel = text(feed, "http://www.w3.org/2005/Atom", "name");
        Set<String> searched = new HashSet<>();
        String page = MixesCheck.fetch("/results?search_query=" + URLEncoder.encode(args[1], "UTF-8"));
        System.out.println("source\tvideo_id\tchannel\ttitle\tprediction\tactual");
        for (int i = 0; i < Math.min(15, uploads.getLength()); i++) {
            Element upload = (Element) uploads.item(i);
            row("upload", text(upload, "http://www.youtube.com/xml/schemas/2015", "videoId"), channel,
                    text(upload, "http://www.w3.org/2005/Atom", "title"));
        }
        for (AreaFinder.Video video : AreaFinder.parse(page)) {
            if (searched.add(video.id)) row("search", video.id, video.channel, video.title);
            if (searched.size() == 20) break;
        }
        if (uploads.getLength() == 0 || searched.isEmpty()) throw new IOException("Upload feed or search sample was empty");
    }

    private static String text(Element element, String namespace, String key) {
        NodeList nodes = element.getElementsByTagNameNS(namespace, key);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent();
    }

    private static void row(String source, String id, String channel, String title) {
        System.out.println(source + "\t" + clean(id) + "\t" + clean(channel) + "\t" + clean(title) + "\t"
                + Discovery.name(Discovery.musicType(title, channel)) + "\t");
    }

    private static String clean(String value) { return value == null ? "" : value.replaceAll("[\\t\\r\\n]", " "); }
}
