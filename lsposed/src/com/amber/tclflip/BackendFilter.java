package com.amber.tclflip;

import static com.amber.tclflip.Entry.TAG;

import android.net.DnsResolver;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Lets the launcher reach two endpoints on Offline's backend - Quack and the
 * release notes - while everything else there (registration, plan checks, contact
 * sync, roulette, diagnostics) stays blocked.
 *
 * The launcher Magisk module null-routes the backend host in /system/etc/hosts.
 * Every request to that host is checked here first: anything off ALLOWED is
 * pointed at a closed local port, so it fails the same way it does offline. Only
 * then is the host resolved for the requests that remain, through DnsResolver,
 * which asks the network's DNS server and, unlike getaddrinfo, skips the hosts file.
 * The resolver is installed last and only when every gate hook attached, so if
 * any of this fails to load, the hosts file keeps the whole backend blocked.
 *
 * Quack posts go out without the phone number the launcher attaches, and Quack
 * locations (posts and reads) are rounded to one decimal place (about 11 km).
 */
final class BackendFilter {

    private static final String BACKEND = "offline-dc-backend-ba4815b2bcc8.herokuapp.com";
    private static final String QUACK_POSTS = "/api/v1/quack/posts";
    private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
        QUACK_POSTS,
        "/api/v1/releases/changelog"));

    private static final String DEAD_END = "http://127.0.0.1:1/";
    // DnsResolver doesn't report record TTLs.
    private static final long DNS_CACHE_MS = 5 * 60_000;
    private static final long DNS_TIMEOUT_S = 10;

    private static final Set<String> loggedBlocked = ConcurrentHashMap.newKeySet();
    private static final Set<String> loggedAllowed = ConcurrentHashMap.newKeySet();
    private static final Object dnsLock = new Object();
    private static InetAddress[] dnsAddresses;
    private static long dnsExpiresAt;

    private BackendFilter() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        boolean gated = true;
        gated &= attach("URL.openConnection", () -> hookUrlOpen());
        gated &= attach("OkHttp", () -> hookOkHttp(lpparam.classLoader));
        gated &= attach("Quack post scrub", () -> hookQuackPost());
        if (!gated) {
            XposedBridge.log(TAG + "not all gates attached - the backend stays fully blocked");
            return;
        }
        if (attach("DNS", () -> hookDns())) {
            XposedBridge.log(TAG + "allowing " + ALLOWED + ", blocking the rest of " + BACKEND);
        }
    }

    private interface Hook {
        void install() throws Throwable;
    }

    private static boolean attach(String name, Hook hook) {
        try {
            hook.install();
            return true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + name + " hook failed: " + t);
            return false;
        }
    }

    // --- Gate: HttpURLConnection (Quack, release notes) ---

    private static void hookUrlOpen() throws Exception {
        XC_MethodHook gate = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                URL url = (URL) param.thisObject;
                if (!isBackend(url.getHost())) {
                    return;
                }
                Proxy proxy = param.args.length > 0 ? (Proxy) param.args[0] : null;
                String path = url.getPath();
                if (!ALLOWED.contains(path)) {
                    logBlocked(path);
                    param.setResult(open(new URL(DEAD_END), proxy));
                    return;
                }
                if (QUACK_POSTS.equals(path) && url.getQuery() != null) {
                    String query = roundQuery(url.getQuery());
                    if (!query.equals(url.getQuery())) {
                        // Reopened through this hook, which logs and finishes it.
                        URL rounded = new URL(url.getProtocol(), url.getHost(), url.getPort(), path + "?" + query);
                        param.setResult(open(rounded, proxy));
                        return;
                    }
                }
                logAllowed(path);
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Object conn = param.getResult();
                if (conn instanceof HttpURLConnection && isBackend(((URL) param.thisObject).getHost())) {
                    ((HttpURLConnection) conn).setInstanceFollowRedirects(false);
                }
            }
        };
        XposedBridge.hookMethod(URL.class.getMethod("openConnection"), gate);
        XposedBridge.hookMethod(URL.class.getMethod("openConnection", Proxy.class), gate);
    }

    private static URLConnection open(URL url, Proxy proxy) throws Exception {
        return proxy != null ? url.openConnection(proxy) : url.openConnection();
    }

    // --- Gate: OkHttp (registration, phonelines, contact sync, roulette, keyboard socket) ---

    private static void hookOkHttp(ClassLoader cl) throws Exception {
        Class<?> client = Class.forName("okhttp3.OkHttpClient", false, cl);
        Class<?> request = Class.forName("okhttp3.Request", false, cl);
        Class<?> listener = Class.forName("okhttp3.WebSocketListener", false, cl);
        Method url = request.getMethod("url");
        Method newBuilder = request.getMethod("newBuilder");
        Class<?> httpUrl = url.getReturnType();
        Method host = httpUrl.getMethod("host");
        Method encodedPath = httpUrl.getMethod("encodedPath");
        Class<?> builder = newBuilder.getReturnType();
        Method setUrl = builder.getMethod("url", String.class);
        Method build = builder.getMethod("build");

        XC_MethodHook gate = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                Object u = url.invoke(param.args[0]);
                if (!isBackend((String) host.invoke(u))) {
                    return;
                }
                String path = (String) encodedPath.invoke(u);
                if (ALLOWED.contains(path)) {
                    logAllowed(path);
                    return;
                }
                logBlocked(path);
                Object b = setUrl.invoke(newBuilder.invoke(param.args[0]), DEAD_END);
                param.args[0] = build.invoke(b);
            }
        };
        XposedBridge.hookMethod(client.getMethod("newCall", request), gate);
        XposedBridge.hookMethod(client.getMethod("newWebSocket", request, listener), gate);
    }

    // --- Quack post: drop the phone number, round the location ---

    private static void hookQuackPost() throws Exception {
        XposedBridge.hookMethod(JSONObject.class.getMethod("toString"), new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                JSONObject json = (JSONObject) param.thisObject;
                if (!json.has("device_id") || !json.has("body") || !json.has("utc_offset_minutes")) {
                    return;
                }
                if (json.remove("phone_number") != null) {
                    XposedBridge.log(TAG + "dropped phone_number from a Quack post");
                }
                for (String key : new String[] {"lat", "lng"}) {
                    if (json.has(key)) {
                        json.put(key, round(json.getDouble(key)));
                    }
                }
            }
        });
    }

    private static String roundQuery(String query) {
        StringBuilder out = new StringBuilder();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? null : pair.substring(eq + 1);
            if (value != null && (key.equals("lat") || key.equals("lng"))) {
                try {
                    value = Double.toString(round(Double.parseDouble(value)));
                } catch (NumberFormatException ignored) {
                    // Left as is; the server rejects what it can't parse.
                }
            }
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(key);
            if (value != null) {
                out.append('=').append(value);
            }
        }
        return out.toString();
    }

    private static double round(double degrees) {
        return Math.round(degrees * 10) / 10.0;
    }

    // --- DNS: resolve the backend past the hosts null-route ---

    private static void hookDns() throws Exception {
        XposedBridge.hookMethod(InetAddress.class.getMethod("getAllByName", String.class), new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!isBackend((String) param.args[0])) {
                    return;
                }
                InetAddress[] addresses = resolveBackend();
                if (addresses != null) {
                    param.setResult(addresses);
                }
            }
        });
    }

    /** Returns null on failure, which leaves the hosts file's 127.0.0.1 in place. */
    private static InetAddress[] resolveBackend() {
        synchronized (dnsLock) {
            long now = System.currentTimeMillis();
            if (dnsAddresses != null && now < dnsExpiresAt) {
                return dnsAddresses.clone();
            }
            CountDownLatch done = new CountDownLatch(1);
            List<InetAddress> found = new ArrayList<>();
            String[] error = {null};
            DnsResolver.getInstance().query(null, BACKEND, DnsResolver.TYPE_A, DnsResolver.FLAG_EMPTY,
                    Runnable::run, null, new DnsResolver.Callback<List<InetAddress>>() {
                @Override
                public void onAnswer(List<InetAddress> answer, int rcode) {
                    found.addAll(answer);
                    if (answer.isEmpty()) {
                        error[0] = "no address (rcode " + rcode + ")";
                    }
                    done.countDown();
                }

                @Override
                public void onError(DnsResolver.DnsException e) {
                    error[0] = String.valueOf(e);
                    done.countDown();
                }
            });
            try {
                if (!done.await(DNS_TIMEOUT_S, TimeUnit.SECONDS)) {
                    error[0] = "timed out after " + DNS_TIMEOUT_S + " s";
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                error[0] = "interrupted";
            }
            if (found.isEmpty()) {
                XposedBridge.log(TAG + "DNS lookup failed: " + error[0]);
                return null;
            }
            dnsAddresses = found.toArray(new InetAddress[0]);
            dnsExpiresAt = now + DNS_CACHE_MS;
            return dnsAddresses.clone();
        }
    }

    // --- Helpers ---

    private static boolean isBackend(String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return h.equals(BACKEND);
    }

    private static void logAllowed(String path) {
        if (loggedAllowed.add(path)) {
            XposedBridge.log(TAG + "allowed " + path);
        }
    }

    private static void logBlocked(String path) {
        // Some blocked paths carry identifiers, like the SIM's ICCID.
        path = path.replaceAll("\\d{6,}", "<id>");
        if (loggedBlocked.add(path)) {
            XposedBridge.log(TAG + "blocked " + path);
        }
    }
}
