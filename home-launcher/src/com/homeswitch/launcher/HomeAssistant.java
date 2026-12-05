package com.homeswitch.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class HomeAssistant {
    static final class MissingEntity extends IOException { }
    static final class RequestError extends IOException {
        RequestError(String message) { super(message); }
    }

    private final String server, token;
    private HttpURLConnection current;
    private boolean cancelled;

    HomeAssistant(String server, String token) {
        this.server = server;
        this.token = token;
    }

    static URI serverUri(String server) throws IOException {
        try {
            URI uri = new URI(server);
            if (("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && (uri.getPort() == -1 || (uri.getPort() > 0 && uri.getPort() <= 65535))
                    && uri.getQuery() == null && uri.getFragment() == null
                    && (uri.getPath().isEmpty() || "/".equals(uri.getPath()))) return uri;
        } catch (java.net.URISyntaxException ignored) { }
        throw new RequestError("Use an HTTP or HTTPS server address with an optional port");
    }

    private static boolean local(InetAddress address) {
        if (address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()) return true;
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) return bytes[0] == 100 && (bytes[1] & 0xc0) == 0x40;
        return (bytes[0] & 0xfe) == 0xfc;
    }

    private interface Response {
        void read(InputStream input, String contentType) throws IOException;
    }

    private void request(String path, String accept, byte[] body, Response response) throws IOException {
        if (token.isEmpty()) throw new RequestError("Set an Access Token first");
        if (!token.matches("[A-Za-z0-9._~-]+")) throw new RequestError("Invalid Access Token format");
        URI uri = serverUri(server);
        InetAddress[] addresses;
        try { addresses = InetAddress.getAllByName(uri.getHost()); }
        catch (IOException e) { throw new RequestError("Could not find the Home Assistant server"); }
        for (InetAddress address : addresses) {
            if (!local(address)) throw new RequestError("Use a LAN or Tailscale server");
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(uri.getScheme(), uri.getHost(),
                uri.getPort(), path).openConnection(Proxy.NO_PROXY);
        synchronized (this) {
            if (cancelled) throw new RequestError("Request cancelled");
            current = connection;
        }
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(Net.CONNECT_MS);
            connection.setReadTimeout(Net.READ_MS);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", accept);
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(body.length);
                try (java.io.OutputStream output = connection.getOutputStream()) { output.write(body); }
            }
            int status = connection.getResponseCode();
            if (status == 401 || status == 403) throw new RequestError("Home Assistant rejected the Access Token");
            if (status == 404 && path.startsWith("/api/states/")) throw new MissingEntity();
            if (status != 200) throw new RequestError("Home Assistant returned HTTP " + status);
            try (InputStream input = connection.getInputStream()) {
                response.read(input, connection.getContentType());
            }
        } finally {
            connection.disconnect();
            synchronized (this) { current = null; }
        }
    }

    private String get(String path) throws IOException {
        return text(path, "application/json", null);
    }

    private String text(String path, String accept, byte[] body) throws IOException {
        final String[] result = new String[1];
        request(path, accept, body, new Response() {
            @Override public void read(InputStream input, String contentType) throws IOException {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int size;
                while ((size = input.read(buffer)) != -1) {
                    if (size > Net.JSON_LIMIT - out.size()) throw new RequestError("Home Assistant response is too large");
                    out.write(buffer, 0, size);
                }
                result[0] = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        });
        return result[0];
    }

    void camera(String id, final boolean stream, final Mjpeg.Frame sink) throws IOException {
        if (!validId(id) || !id.startsWith("camera.")) throw new RequestError("Invalid camera entity");
        request("/api/camera_proxy" + (stream ? "_stream/" : "/") + id,
                stream ? "multipart/x-mixed-replace" : "image/jpeg", null, new Response() {
            @Override public void read(InputStream input, String contentType) throws IOException {
                if (stream) new Mjpeg(input, Mjpeg.boundary(contentType)).read(sink);
                else Mjpeg.snapshot(input, sink);
            }
        });
    }

    String area(String id) throws IOException {
        if (!validId(id)) throw new RequestError("Invalid Home Assistant entity");
        String template = "{\"template\":\"{{ area_name('" + id + "') or '' }}\"}";
        return text("/api/template", "text/plain", template.getBytes(StandardCharsets.UTF_8)).trim();
    }

    void cancel() {
        final HttpURLConnection connection;
        synchronized (this) {
            cancelled = true;
            connection = current;
        }
        if (connection != null) Workers.NETWORK.execute(new Runnable() {
            @Override public void run() { connection.disconnect(); }
        });
    }

    String version() throws IOException, JSONException {
        JSONObject api = new JSONObject(get("/api/"));
        if (!"API running.".equals(api.optString("message")) && !api.has("version"))
            throw new RequestError("Unexpected Home Assistant API response");
        String version = api.optString("version");
        if (version.isEmpty()) version = new JSONObject(get("/api/config")).optString("version");
        return version.matches("[0-9][0-9a-zA-Z.+_-]{0,39}") ? version : "";
    }

    List<SmartHome.Device> devices() throws IOException, JSONException {
        JSONArray states = new JSONArray(get("/api/states"));
        List<SmartHome.Device> devices = new ArrayList<>();
        for (int i = 0; i < states.length(); i++) {
            JSONObject entry = JsonItems.object(states, i, "Home Assistant device");
            if (entry == null) continue;
            SmartHome.Device device = device(entry);
            if (device != null) devices.add(device);
        }
        return devices;
    }

    SmartHome.Device state(String id) throws IOException, JSONException {
        if (!validId(id)) throw new RequestError("Invalid Home Assistant entity");
        SmartHome.Device device = device(new JSONObject(get("/api/states/" + id)));
        return device != null && id.equals(device.id) ? device : null;
    }

    private static boolean validId(String id) { return id.matches("[a-z0-9_]+\\.[a-z0-9_]+"); }

    private static SmartHome.Device device(JSONObject json) {
        String id = json.optString("entity_id");
        if (!validId(id)) return null;
        JSONObject attrs = json.optJSONObject("attributes");
        if (attrs == null) return null;
        String kind = attrs.optString("device_class");
        String name = attrs.optString("friendly_name", id.substring(id.indexOf('.') + 1).replace('_', ' '));
        SmartHome.Type type = type(id, kind, name);
        if (type == null) return null;
        long changed = 0;
        try { changed = Instant.parse(json.optString("last_changed")).toEpochMilli(); }
        catch (DateTimeParseException ignored) { }
        return new SmartHome.Device(id, name, type, json.optString("state", "unknown"), changed,
                attribute(attrs, "area_name", attribute(attrs, "area", "")), attribute(attrs, "changed_by", ""));
    }

    private static String attribute(JSONObject attrs, String key, String fallback) {
        return attrs.isNull(key) ? fallback : attrs.optString(key, fallback);
    }

    private static SmartHome.Type type(String id, String kind, String name) {
        String label = (id + " " + kind + " " + name).toLowerCase(Locale.ROOT);
        if (id.startsWith("camera.")) return SmartHome.Type.CAMERA;
        if (id.startsWith("binary_sensor.")) {
            if (label.contains("doorbell") || label.contains("door_bell") || label.contains("ringing")
                    || id.endsWith("_ring") || id.endsWith(".ring")) return SmartHome.Type.BELL;
            if ("door".equals(kind) || "garage_door".equals(kind) || "window".equals(kind)
                    || "opening".equals(kind)) return SmartHome.Type.DOOR;
            if ("motion".equals(kind) || "occupancy".equals(kind) || "person".equals(kind)
                    || label.matches(".*(?:[._ ]person(?:[._ ]|$)|person_detection).*")) return SmartHome.Type.MOTION;
        }
        if (id.startsWith("event.") && (label.contains("doorbell") || label.contains("door_bell"))) return SmartHome.Type.BELL;
        if (id.startsWith("lock.")) return SmartHome.Type.LOCK;
        if (id.startsWith("alarm_control_panel.")) return SmartHome.Type.ALARM;
        if (id.startsWith("sensor.")) {
            if ("temperature".equals(kind)) return SmartHome.Type.TEMPERATURE;
            if ("energy".equals(kind) || "power".equals(kind)) return SmartHome.Type.ENERGY;
            boolean appliance = label.contains("wash") || label.contains("dryer") || label.contains("laundry")
                    || label.contains("appliance") || label.contains("oven") || label.contains("dishwasher");
            if (appliance && (label.contains("status") || label.contains("state") || label.contains("operation")
                    || label.contains("job") || "enum".equals(kind))) return SmartHome.Type.APPLIANCE;
        }
        return null;
    }
}
