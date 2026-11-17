package top.niunaijun.blackbox.fake.spoof;

import org.json.JSONException;
import org.json.JSONObject;

/** Per-profile network settings: which tunnel an app's traffic goes through. */
public final class TunnelConfig {
    public static final int VERSION = 1;

    public enum Mode { NONE, TOR, CUSTOM_PROXY }

    /** Fallback proxy list used when CUSTOM_PROXY is selected or Tor is unreachable.
     *  TODO: pick and verify a maintained, trustworthy repo before shipping this. */
    public static final String DEFAULT_PROXY_LIST_URL = "";

    /** Kept low on purpose: a single device opening many parallel Tor circuits is itself a signal. */
    public static final int DEFAULT_TOR_MAX_CIRCUITS = 2;

    /** How long to keep the tunnel alive after the profile's last app process exits. */
    public static final long IDLE_SHUTDOWN_MILLIS = 30_000L;

    public final Mode mode;
    public final int torMaxCircuits;
    public final String proxyListUrl;
    /** Proxy used in CUSTOM_PROXY mode: socks://, socks5://, http:// or https:// URL. */
    public final String customProxyUrl;

    private TunnelConfig(Mode mode, int torMaxCircuits, String proxyListUrl, String customProxyUrl) {
        this.mode = mode;
        this.torMaxCircuits = torMaxCircuits;
        this.proxyListUrl = proxyListUrl;
        this.customProxyUrl = customProxyUrl;
    }

    public static TunnelConfig defaultConfig() {
        return new TunnelConfig(Mode.NONE, DEFAULT_TOR_MAX_CIRCUITS, DEFAULT_PROXY_LIST_URL, "");
    }

    public TunnelConfig withMode(Mode newMode) {
        return new TunnelConfig(newMode, torMaxCircuits, proxyListUrl, customProxyUrl);
    }

    public TunnelConfig withProxyListUrl(String url) {
        return new TunnelConfig(mode, torMaxCircuits, url == null ? "" : url, customProxyUrl);
    }

    public TunnelConfig withCustomProxyUrl(String url) {
        return new TunnelConfig(mode, torMaxCircuits, proxyListUrl, url == null ? "" : url);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("version", VERSION);
        o.put("mode", mode.name());
        o.put("torMaxCircuits", torMaxCircuits);
        o.put("proxyListUrl", proxyListUrl);
        o.put("customProxyUrl", customProxyUrl);
        return o;
    }

    public static TunnelConfig fromJson(JSONObject o) {
        Mode mode;
        try {
            mode = Mode.valueOf(o.optString("mode", Mode.NONE.name()));
        } catch (IllegalArgumentException e) {
            mode = Mode.NONE;
        }
        int circuits = o.optInt("torMaxCircuits", DEFAULT_TOR_MAX_CIRCUITS);
        if (circuits <= 0) circuits = DEFAULT_TOR_MAX_CIRCUITS;
        String proxyListUrl = o.optString("proxyListUrl", DEFAULT_PROXY_LIST_URL);
        String customProxyUrl = o.optString("customProxyUrl", "");
        return new TunnelConfig(mode, circuits, proxyListUrl, customProxyUrl);
    }
}
