package top.niunaijun.blackbox.fake.spoof;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;

import android.os.Build;

import java.io.File;

import io.nekohasekai.libbox.CommandServer;
import io.nekohasekai.libbox.CommandServerHandler;
import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.OverrideOptions;
import io.nekohasekai.libbox.SetupOptions;
import io.nekohasekai.libbox.SystemProxyStatus;
import top.niunaijun.blackbox.BlackBoxCore;

/**
 * One in-process sing-box instance for one profile, driven through libbox's CommandServer
 * (the same mechanism SagerNet/sing-box-for-android uses; each CommandServer owns its own
 * daemon.StartedService, so several profiles can run tunnels side by side in this process).
 * <p>
 * The tunnel exposes a SOCKS5 inbound on 127.0.0.1:{@link #getSocksPort()}. Routing virtual-app
 * traffic into it is a separate, later step (native connect()/getaddrinfo() hook) — until that
 * exists the tunnel is standalone and manually testable (e.g. adb forward + curl --socks5).
 * <p>
 * Start/stop are synchronous and must be called from a background thread: they block on
 * libbox/Go calls.
 */
final class SingBoxTunnel implements CommandServerHandler {
    private static final String TAG = "SingBoxTunnel";

    /** First local port we try to claim; per-profile stride keeps ranges disjoint. */
    private static final int BASE_PORT = 38000;
    private static final int PORTS_PER_PROFILE = 10;

    private static boolean sLibboxSetupDone;

    private final int userId;
    private CommandServer commandServer;
    private int socksPort = -1;

    SingBoxTunnel(int userId) {
        this.userId = userId;
    }

    /**
     * One-time global libbox init. libbox keeps its paths in process-global variables; without
     * this it tries to create command.sock in the process working directory, which is read-only
     * on Android ("bind: read-only file system"). Mirrors SFA's Application.setup: base dir in
     * filesDir, working/temp directories under it (libbox mkdirs working/temp itself).
     */
    private static synchronized void ensureLibboxSetup() throws Exception {
        if (sLibboxSetupDone) return;
        android.content.Context ctx = BlackBoxCore.getContext();
        File baseDir = new File(ctx.getFilesDir(), "singbox");
        if (!baseDir.isDirectory() && !baseDir.mkdirs()) {
            throw new Exception("cannot create libbox base dir " + baseDir.getAbsolutePath());
        }
        SetupOptions options = new SetupOptions();
        options.setBasePath(baseDir.getAbsolutePath());
        options.setWorkingPath(new File(baseDir, "working").getAbsolutePath());
        options.setTempPath(new File(baseDir, "temp").getAbsolutePath());
        // golang/go#68760 (broken stack unwinding) only exists on Android 7.x, same as SFA's check.
        options.setFixAndroidStack(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1);
        options.setLogMaxLines(1000);
        options.setDebug(false);
        options.setCrashReportSource("Phantom");
        options.setOomKillerEnabled(false);
        options.setPowerReportEnabled(false);
        options.setPlatformMetadata("{}");
        Libbox.setup(options);
        sLibboxSetupDone = true;
        Log.i(TAG, "libbox initialized, base dir " + baseDir.getAbsolutePath());
    }

    /** The 127.0.0.1 port the SOCKS5 inbound is listening on, or -1 when stopped. */
    synchronized int getSocksPort() {
        return socksPort;
    }

    synchronized void start(TunnelConfig cfg, String torUser, String torPass, int torSocksPort) throws Exception {
        if (commandServer != null) {
            // TunnelManager tracks lifecycle state; arriving here while running means a race
            // between a process start and a pending shutdown. Treat as success, don't double-start.
            Log.i(TAG, "Tunnel for userId=" + userId + " already running, ignoring start");
            return;
        }
        ensureLibboxSetup();
        int port = Libbox.availablePort(BASE_PORT + userId * PORTS_PER_PROFILE);
        String config = buildConfig(port, cfg, torUser, torPass, torSocksPort);

        CommandServer server = new CommandServer(this, new LibboxStubPlatformInterface());
        server.start();
        try {
            server.startOrReloadService(config, new OverrideOptions());
        } catch (Exception e) {
            // Never leak a half-started command server.
            server.close();
            throw e;
        }
        commandServer = server;
        socksPort = port;
        Log.i(TAG, "Tunnel for userId=" + userId + " started: mode=" + cfg.mode
                + ", SOCKS5 on 127.0.0.1:" + port);
    }

    synchronized void stop() {
        CommandServer server = commandServer;
        if (server == null) return;
        // Null the fields first: closeService() calls back into serviceStop() on a Go thread,
        // which routes a stop request here — seeing a null server makes that a no-op.
        commandServer = null;
        socksPort = -1;
        try {
            server.closeService();
        } catch (Exception e) {
            Log.w(TAG, "closeService failed for userId=" + userId + ": " + e);
        }
        try {
            server.close();
        } catch (Exception e) {
            Log.w(TAG, "CommandServer.close failed for userId=" + userId + ": " + e);
        }
        Log.i(TAG, "Tunnel for userId=" + userId + " stopped");
    }

    /** Builds a sing-box JSON config: one SOCKS5 inbound, one outbound from the profile mode. */
    static String buildConfig(int socksPort, TunnelConfig cfg, String torUser, String torPass,
                              int torSocksPort) throws JSONException {
        JSONObject log = new JSONObject();
        log.put("level", "warning");

        // v1.14 socks inbound: always speaks SOCKS5, UDP rides over TCP (UoT) automatically;
        // the old "version"/"udp" fields no longer exist in the schema.
        JSONObject socksIn = new JSONObject();
        socksIn.put("type", "socks");
        socksIn.put("tag", "socks-in");
        socksIn.put("listen", "127.0.0.1");
        socksIn.put("listen_port", socksPort);

        // Second listener on the pure IPv6 loopback. Dual-stack apps (Firefox) open real
        // IPV6_V6ONLY=1 sockets; the kernel rejects IPv4-mapped destinations (::ffff:127.0.0.1)
        // on those with EAFNOSUPPORT, so NetBridge connects v6 sockets to [::1]:<port> instead.
        // Different bind address = different kernel socket, so no bind conflict with the v4
        // listener on the same port.
        JSONObject socksIn6 = new JSONObject();
        socksIn6.put("type", "socks");
        socksIn6.put("tag", "socks-in6");
        socksIn6.put("listen", "::1");
        socksIn6.put("listen_port", socksPort);

        JSONArray inbounds = new JSONArray();
        inbounds.put(socksIn);
        inbounds.put(socksIn6);

        JSONArray outbounds = new JSONArray();
        outbounds.put(buildOutbound(cfg, torUser, torPass, torSocksPort));

        JSONObject root = new JSONObject();
        root.put("log", log);
        root.put("inbounds", inbounds);
        root.put("outbounds", outbounds);
        return root.toString();
    }

    private static JSONObject buildOutbound(TunnelConfig cfg, String torUser, String torPass,
                                            int torSocksPort) throws JSONException {
        switch (cfg.mode) {
            case CUSTOM_PROXY:
                return parseProxyUrl(cfg.customProxyUrl);
            case TOR: {
                if (torUser == null || torPass == null) {
                    // Should not happen: TunnelManager always supplies credentials for TOR
                    // mode. Direct fallback would silently un-anonymize a privacy profile,
                    // so fail the start instead.
                    throw new JSONException("TOR mode requested without daemon credentials");
                }
                // This profile's dedicated TorDaemon slot's loopback SOCKS (each TOR
                // profile gets its own daemon so it can pin its own exit country).
                // Distinct username/password per profile -> tor's IsolateSOCKSAuth keeps
                // circuits isolated even within a slot. While tor is still bootstrapping,
                // connections to this port wait inside tor or fail per-attempt; sing-box
                // keeps working once bootstrap completes, no restart needed.
                JSONObject tor = new JSONObject();
                tor.put("type", "socks");
                tor.put("tag", "out");
                tor.put("server", "127.0.0.1");
                tor.put("server_port", torSocksPort);
                tor.put("version", "5");
                tor.put("username", torUser);
                tor.put("password", torPass);
                return tor;
            }
            case NONE:
            default:
                return directOutbound();
        }
    }

    private static JSONObject directOutbound() throws JSONException {
        JSONObject direct = new JSONObject();
        direct.put("type", "direct");
        direct.put("tag", "out");
        return direct;
    }

    /**
     * Parses a simple proxy URL into a sing-box outbound. Supported so far:
     * socks://[user:pass@]host:port, socks5://..., http://..., https://... .
     * Other link types (ss://, vmess://, vless://, trojan://...) will come with the
     * fallback proxy-list feature and are rejected loudly meanwhile.
     */
    // public: TunnelConfig.proxyUrlError() exposes this exact validation to the settings UI.
    public static JSONObject parseProxyUrl(String url) throws JSONException {
        JSONObject out = new JSONObject();
        out.put("tag", "out");
        if (url == null || url.trim().isEmpty()) {
            throw new JSONException("CUSTOM_PROXY selected but no proxy URL is configured");
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new JSONException("Invalid proxy URL: " + e.getMessage());
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        boolean tls;
        switch (scheme) {
            case "socks":
            case "socks5":
                out.put("type", "socks");
                out.put("version", "5");
                tls = false;
                break;
            case "http":
                out.put("type", "http");
                tls = false;
                break;
            case "https":
                out.put("type", "http");
                tls = true;
                break;
            default:
                throw new JSONException("Proxy URL scheme not supported yet: " + scheme);
        }
        String host = uri.getHost();
        int port = uri.getPort();
        if (host == null || port <= 0 || port > 65535) {
            throw new JSONException("Proxy URL needs an explicit host and port: " + url);
        }
        out.put("server", host);
        out.put("server_port", port);
        String userInfo = uri.getUserInfo();
        if (userInfo != null && !userInfo.isEmpty()) {
            int at = userInfo.indexOf(':');
            if (at >= 0) {
                out.put("username", uriDecode(userInfo.substring(0, at)));
                out.put("password", uriDecode(userInfo.substring(at + 1)));
            } else {
                out.put("username", uriDecode(userInfo));
            }
        }
        if (tls) {
            JSONObject tlsOptions = new JSONObject();
            tlsOptions.put("enabled", true);
            out.put("tls", tlsOptions);
        }
        return out;
    }

    private static String uriDecode(String s) {
        try {
            return java.net.URLDecoder.decode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return s;
        }
    }

    // ---- CommandServerHandler (called from Go threads) ----

    @Override
    public void serviceReload() {
        // Reloads are driven by us via startOrReloadService; nothing to refresh on our side.
        Log.i(TAG, "sing-box reported a reload for userId=" + userId);
    }

    @Override
    public void serviceStop() {
        // The core asks the host to tear the tunnel down (e.g. unrecoverable internal error).
        // Never call back into libbox from a libbox thread; hand it to the manager's executor.
        Log.w(TAG, "sing-box requested tunnel stop for userId=" + userId);
        TunnelManager.onTunnelRequestedStop(userId);
    }

    @Override
    public SystemProxyStatus getSystemProxyStatus() {
        // We never touch the Android system proxy.
        return new SystemProxyStatus();
    }

    @Override
    public void setSystemProxyEnabled(boolean enabled) {
        Log.w(TAG, "Ignoring setSystemProxyEnabled(" + enabled + ") for userId=" + userId);
    }

    @Override
    public void triggerNativeCrash() throws Exception {
        throw new Exception("native crash trigger is not supported");
    }

    @Override
    public void writeDebugMessage(String message) {
        Log.d(TAG, "[userId=" + userId + "] " + message);
    }

    @Override
    public int connectSSHAgent() throws Exception {
        throw new Exception("SSH agent is not supported");
    }
}
