package com.homeswitch.airplay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.util.Log;

import java.util.Map;

/**
 * Always-on foreground service: runs the AirPlay server and announces the TV on the
 * local network (mDNS) as an AirPlay (_airplay._tcp) and AirTunes (_raop._tcp) receiver.
 */
public class ReceiverService extends Service implements AirPlayServer.Listener {

    private static final String CHANNEL = "receiver";
    private static volatile ReceiverService instance;

    private volatile AirPlayServer server;
    private NsdManager nsd;
    private final NsdManager.RegistrationListener airplayReg = new Reg("airplay");
    private final NsdManager.RegistrationListener raopReg = new Reg("raop");
    private WifiManager.MulticastLock multicastLock;
    private WifiManager.WifiLock lowLatency;

    static void start(Context c) {
        c.startForegroundService(new Intent(c, ReceiverService.class));
    }

    static boolean activeSession() {
        ReceiverService service = instance;
        AirPlayServer current = service == null ? null : service.server;
        return current != null && current.activeSession();
    }

    static void disconnectAll() {
        ReceiverService s = instance;
        if (s != null && s.server != null) s.server.disconnectAll();
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Screen mirroring", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Ready for screen mirroring")
                .setSmallIcon(android.R.drawable.ic_menu_upload)
                .build();
        startForeground(1, n);

        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        multicastLock = wifi.createMulticastLock("airplay");
        multicastLock.setReferenceCounted(false);
        multicastLock.acquire();
        lowLatency = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "airplay-mirroring");
        lowLatency.setReferenceCounted(false);

        Identity id = new Identity(this);
        server = new AirPlayServer(id, this);
        try {
            server.start();
        } catch (Exception e) {
            Log.e(AirPlayServer.TAG, "server failed to start", e);
            stopSelf();
            return;
        }
        nsd = (NsdManager) getSystemService(Context.NSD_SERVICE);
        nsd.registerService(service(id.name, "_airplay._tcp", id.airplayTxt()), NsdManager.PROTOCOL_DNS_SD, airplayReg);
        nsd.registerService(service(id.raopName(), "_raop._tcp", id.raopTxt()), NsdManager.PROTOCOL_DNS_SD, raopReg);
    }

    private static NsdServiceInfo service(String name, String type, Map<String, String> txt) {
        NsdServiceInfo s = new NsdServiceInfo();
        s.setServiceName(name);
        s.setServiceType(type);
        s.setPort(AirPlayServer.PORT);
        for (Map.Entry<String, String> e : txt.entrySet()) s.setAttribute(e.getKey(), e.getValue());
        return s;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (com.homeswitch.reliability.HavenApplication.runningLow(level)) VideoRenderer.get().trimMemory();
    }

    @Override public void onDestroy() {
        instance = null;
        if (nsd != null) {
            try { nsd.unregisterService(airplayReg); } catch (Exception e) { Log.d("AirPlayRx", "Could not unregister AirPlay service", e); }
            try { nsd.unregisterService(raopReg); } catch (Exception e) { Log.d("AirPlayRx", "Could not unregister RAOP service", e); }
        }
        if (server != null) server.stop();
        IslandReceiver.mirror(this, null);
        IslandReceiver.code(this, false);
        if (multicastLock != null) multicastLock.release();
        if (lowLatency != null && lowLatency.isHeld()) lowLatency.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    // ---- AirPlayServer.Listener ----

    @Override public void onMirrorStarted(String sender) {
        DirectMediaActivity.stop();
        IslandReceiver.mirror(this, sender);
        if (lowLatency != null) lowLatency.acquire(); // stop Wi-Fi power saving while mirroring
        Intent i = new Intent(this, MirrorActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
    }

    @Override public void onDirectMedia(DirectMedia media) {
        Intent intent = new Intent(this, DirectMediaActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("url", media.uri.toString());
        intent.putExtra("start", media.start);
        startActivity(intent);
    }

    @Override public void onShowCode(String code) {
        IslandReceiver.code(this, code != null);
        if (code == null) CodeActivity.hide(); else CodeActivity.show(this, code);
    }

    @Override public void onMirrorStopped() {
        IslandReceiver.mirror(this, null);
        if (lowLatency != null && lowLatency.isHeld()) lowLatency.release();
        MirrorActivity.finishIfShowing();
    }

    private static final class Reg implements NsdManager.RegistrationListener {
        private final String what;
        Reg(String what) { this.what = what; }
        @Override public void onServiceRegistered(NsdServiceInfo s) { Log.i(AirPlayServer.TAG, "announced " + what + " as \"" + s.getServiceName() + "\""); }
        @Override public void onRegistrationFailed(NsdServiceInfo s, int err) { Log.e(AirPlayServer.TAG, what + " announce failed: " + err); }
        @Override public void onServiceUnregistered(NsdServiceInfo s) { }
        @Override public void onUnregistrationFailed(NsdServiceInfo s, int err) { }
    }
}
