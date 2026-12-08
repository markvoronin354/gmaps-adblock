package app.mapsmorphe.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * An HTTP proxy for all of Maps' own traffic: point it at Orbot's HTTP port (127.0.0.1:8118) to route Maps over Tor.
 * Play services runs in its own process and is not covered. Ported from bearinmindcat's morphe-patches (GPLv3),
 * where this is Proxy.
 * <p>
 * Two stacks carry Maps' traffic, and each needs its own mechanism. Plain Java HTTP calls follow the JVM proxy
 * properties set here. Cronet (tiles, search, place data, photos) does not keep to those: it follows the system proxy
 * and uses QUIC, so {@link CronetProxy} hands every engine the proxy explicitly, with no direct fallback. Both are
 * applied when the app starts, before anything opens a connection, and a change made while Maps runs cannot reach
 * engines that already exist, so the settings screen offers a restart after each change.
 */
@SuppressWarnings("unused")
public final class ProxySettings {
    /** Whether the proxy is used. A switch, off by default. */
    static final String KEY_ON = "morphe_proxy_on";
    /** The proxy's host and port. Text and a number, not switches. */
    static final String KEY_HOST = "morphe_proxy_host";
    static final String KEY_PORT = "morphe_proxy_port";

    /** Rewritten by the patch to return true. */
    static boolean patched() { return MorpheSettings.patched("ProxySettings"); }

    private static volatile String effective = "";
    private static volatile Context context;
    private static String probed = "";
    private static final Set<String> WARNED = Collections.synchronizedSet(new HashSet<>());

    private ProxySettings() {
    }

    static boolean isOn() {
        return MorpheSettings.get(KEY_ON);
    }

    static String host() {
        Object fromModule = MorpheSettings.module.get(KEY_HOST);
        if (fromModule instanceof String) return ((String) fromModule).trim();
        try {
            SharedPreferences preferences = MorpheSettings.preferences(null);
            return preferences == null ? "" : preferences.getString(KEY_HOST, "").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    static int port() {
        return MorpheSettings.getInt(KEY_PORT);
    }

    static void setHost(Context context, String host) {
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences != null) preferences.edit().putString(KEY_HOST, host == null ? "" : host.trim()).commit();
    }

    static void setPort(Context context, int port) {
        MorpheSettings.setInt(context, KEY_PORT, port);
    }

    /** "host:port", or an empty string when the proxy is off or not filled in. */
    static String settingValue() {
        String host = host();
        int port = port();
        return isOn() && !host.isEmpty() && port > 0 && port < 65536 ? host + ":" + port : "";
    }

    /** What the setting's row says. */
    static String summary() {
        if (!patched()) return "Not in this build";
        String host = host();
        int port = port();
        String address = host.isEmpty() ? "no address yet" : host + (port > 0 ? ":" + port : "");
        return (isOn() ? "On: " : "Off: ") + address;
    }

    /** The proxy in force in this process, "host:port" or an empty string. Read by {@link CronetProxy}. */
    public static String effective() {
        return effective;
    }

    /**
     * Called as the app starts. host:port becomes the four JVM proxy properties, which Maps' plain Java HTTP calls
     * follow, and the value {@link CronetProxy} gives every Cronet engine; empty clears them.
     */
    public static void apply(Context appContext) {
        if (!patched()) return;
        String value = "";
        try {
            value = settingValue();
        } catch (Throwable ignored) {
        }
        try {
            Context app = appContext.getApplicationContext();
            // No application context yet at process start.
            context = app != null ? app : appContext;
            int colon = value.lastIndexOf(':');
            if (colon <= 0 || colon == value.length() - 1) {
                System.clearProperty("http.proxyHost");
                System.clearProperty("http.proxyPort");
                System.clearProperty("https.proxyHost");
                System.clearProperty("https.proxyPort");
                effective = "";
                probed = "";
                return;
            }
            String host = value.substring(0, colon).trim();
            String port = value.substring(colon + 1).trim();
            int number = Integer.parseInt(port);
            System.setProperty("http.proxyHost", host);
            System.setProperty("http.proxyPort", port);
            System.setProperty("https.proxyHost", host);
            System.setProperty("https.proxyPort", port);
            effective = host + ":" + number;
            // A typo or a stopped Orbot would otherwise show only as a map that no longer loads (Cronet may not go
            // direct), or, for the plain Java calls, which fall back to a direct connection, as nothing at all.
            // Probe it once per value and say so out loud.
            if (!value.equals(probed)) {
                probed = value;
                String checked = value;
                new Thread(() -> probe(host, number, checked)).start();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void probe(String host, int port, String value) {
        boolean ok = false;
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 2500);
            ok = true;
        } catch (Throwable ignored) {
        } finally {
            try {
                if (socket != null) socket.close();
            } catch (Throwable ignored) {
            }
        }
        if (!ok) warn("Proxy " + value + " is unreachable");
    }

    /** A long toast, once per message per process. */
    static void warn(String message) {
        if (!WARNED.add(message)) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
        });
    }
}
