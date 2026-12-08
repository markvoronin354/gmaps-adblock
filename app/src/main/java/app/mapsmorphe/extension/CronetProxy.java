package app.mapsmorphe.extension;

import org.chromium.net.CronetEngine;
import org.chromium.net.Proxy;
import org.chromium.net.ProxyOptions;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Puts the proxy setting on every Cronet engine Maps builds. Ported from bearinmindcat's morphe-patches (GPLv3).
 * <p>
 * Maps fetches its tiles, search and place data through Cronet, normally the copy Play services provides. Cronet does
 * not keep to the JVM proxy properties: it reads them when an engine starts, then follows the system's own proxy
 * setting (none), and it reaches Google over QUIC, which an HTTP proxy cannot carry at all. So each engine is given
 * the proxy explicitly, through Cronet's own ProxyOptions, with no direct fallback (if the proxy goes away, Maps
 * stops loading instead of quietly going direct) and with QUIC off.
 * <p>
 * Called first thing in {@code CronetEngine.Builder.buildExperimental()}, which every engine build goes through. Kept
 * apart from the rest so that nothing loaded at process start refers to Cronet's classes.
 */
@SuppressWarnings("unused")
public final class CronetProxy {
    private static final Executor CALLBACKS = Executors.newSingleThreadExecutor();

    static final String UNSUPPORTED = "Maps can't use a proxy on this phone: traffic goes direct";

    private CronetProxy() {
    }

    /** Injection point: the start of {@code CronetEngine.Builder.buildExperimental()}. */
    public static void onBuild(Object builder) {
        onBuild(builder, ProxySettings.effective());
    }

    /** For the Xposed module, which loads this class next to Maps' Cronet and hands it the proxy. */
    public static void onBuild(Object builder, String value) {
        int colon = value.lastIndexOf(':');
        if (colon <= 0) return;
        String host = value.substring(0, colon).trim();
        int port;
        try {
            port = Integer.parseInt(value.substring(colon + 1).trim());
        } catch (NumberFormatException e) {
            return;
        }
        CronetEngine.Builder cronet = (CronetEngine.Builder) builder;
        try {
            cronet.enableQuic(false);
        } catch (Throwable ignored) {
        }
        try {
            Proxy proxy = Proxy.createHttpProxy(Proxy.SCHEME_HTTP, host, port, CALLBACKS, new Connect());
            cronet.setProxyOptions(ProxyOptions.fromProxyList(Collections.singletonList(proxy),
                    ProxyOptions.ALL_PROXIES_FAILED_BEHAVIOR_DISALLOW_DIRECT));
        } catch (Throwable t) {
            // An older Cronet has no way to take a proxy, so this engine's traffic goes direct.
            ProxySettings.warn(UNSUPPORTED);
        }
    }

    /** Sends each CONNECT as is and uses the tunnel whatever the proxy answers; Cronet itself rejects a failed one. */
    static final class Connect extends Proxy.HttpConnectCallback {
        @Override
        public void onBeforeRequest(Request request) {
            request.proceed(Collections.emptyList());
        }

        @Override
        public int onResponseReceived(List responseHeaders, int statusCode) {
            return RESPONSE_ACTION_PROCEED;
        }
    }
}
