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

    /**
     * Where Tor circuits are allowed to exit. Comma-separated lower-case ISO
     * alpha-2 codes ("de,nl,us"), the sentinel "@region" (resolve to the
     * profile's region country at tunnel start — the pre-2026-11-27 behavior),
     * or "" = global pool (any exit, fastest). The list is RESOLVED at pick
     * time in the UI (Onionoo answers "which countries actually have exits"),
     * so the engine never needs a network to honor it.
     */
    public final String torExitCountries;
    /** Sentinel for torExitCountries: exit in the profile's region country. */
    public static final String EXIT_REGION_SENTINEL = "@region";
    /**
     * Ship default = the field-verified safe pool (2026-11-19: large, fast,
     * excludes TR). Old tunnel.json files predate the field and land here, so
     * upgrading never silently changes a working profile's exits.
     */
    public static final String DEFAULT_TOR_EXIT = "nl,de,us";

    private TunnelConfig(Mode mode, int torMaxCircuits, String proxyListUrl, String customProxyUrl,
                         String torExitCountries) {
        this.mode = mode;
        this.torMaxCircuits = torMaxCircuits;
        this.proxyListUrl = proxyListUrl;
        this.customProxyUrl = customProxyUrl;
        this.torExitCountries = torExitCountries == null ? DEFAULT_TOR_EXIT : torExitCountries;
    }

    public static TunnelConfig defaultConfig() {
        return new TunnelConfig(Mode.NONE, DEFAULT_TOR_MAX_CIRCUITS, DEFAULT_PROXY_LIST_URL, "",
                DEFAULT_TOR_EXIT);
    }

    public TunnelConfig withMode(Mode newMode) {
        return new TunnelConfig(newMode, torMaxCircuits, proxyListUrl, customProxyUrl, torExitCountries);
    }

    public TunnelConfig withProxyListUrl(String url) {
        return new TunnelConfig(mode, torMaxCircuits, url == null ? "" : url, customProxyUrl, torExitCountries);
    }

    public TunnelConfig withCustomProxyUrl(String url) {
        return new TunnelConfig(mode, torMaxCircuits, proxyListUrl, url == null ? "" : url, torExitCountries);
    }

    public TunnelConfig withTorExitCountries(String codes) {
        return new TunnelConfig(mode, torMaxCircuits, proxyListUrl, customProxyUrl,
                codes == null ? "" : codes.trim().toLowerCase(java.util.Locale.US));
    }

    /**
     * The torrc ExitNodes value for the raw "de,nl" style field: "{de},{nl}"
     * (tor wants braced lower-case codes). "" stays "" (= global pool);
     * the "@region" sentinel passes through — the caller resolves it.
     */
    public String torExitNodes() {
        if (torExitCountries.isEmpty() || EXIT_REGION_SENTINEL.equals(torExitCountries)) {
            return torExitCountries;
        }
        StringBuilder sb = new StringBuilder();
        for (String cc : torExitCountries.split(",")) {
            String t = cc.trim();
            if (t.length() != 2) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append('{').append(t).append('}');
        }
        return sb.toString();
    }

    /**
     * Validate a CUSTOM_PROXY URL with the SAME parser the tunnel uses when it starts
     * (SingBoxTunnel.parseProxyUrl) — the UI must never accept a URL the tunnel would
     * reject at startup (that failure mode is a FAILED bridge, not a form error).
     * Returns null when ok, otherwise a human-readable reason for the settings form.
     */
    public static String proxyUrlError(String url) {
        try {
            SingBoxTunnel.parseProxyUrl(url);
            return null;
        } catch (Exception e) {
            String msg = e.getMessage();
            return msg == null || msg.isEmpty() ? "Invalid proxy URL" : msg;
        }
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("version", VERSION);
        o.put("mode", mode.name());
        o.put("torMaxCircuits", torMaxCircuits);
        o.put("proxyListUrl", proxyListUrl);
        o.put("customProxyUrl", customProxyUrl);
        o.put("torExitCountries", torExitCountries);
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
        String torExit = o.optString("torExitCountries", DEFAULT_TOR_EXIT);
        return new TunnelConfig(mode, circuits, proxyListUrl, customProxyUrl, torExit);
    }
}
