package top.niunaijun.blackbox.fake.spoof;

/** One real device build. All fields must describe the same real device. */
public final class DeviceTemplate {
    public final String id;
    public final int sdk;            // the Build.VERSION.SDK_INT this build belongs to
    public final String release;     // e.g. "12"
    public final String brand, manufacturer, model, device, product, board, hardware;
    public final String buildId;     // e.g. SQ1D.220205.004
    public final String incremental;
    public final String securityPatch;

    public DeviceTemplate(String id, int sdk, String release, String brand, String manufacturer,
                          String model, String device, String product, String board, String hardware,
                          String buildId, String incremental, String securityPatch) {
        this.id = id;
        this.sdk = sdk;
        this.release = release;
        this.brand = brand;
        this.manufacturer = manufacturer;
        this.model = model;
        this.device = device;
        this.product = product;
        this.board = board;
        this.hardware = hardware;
        this.buildId = buildId;
        this.incremental = incremental;
        this.securityPatch = securityPatch;
    }

    /** Built from the other fields so it can never disagree with them. */
    public String fingerprint() {
        return brand + "/" + product + "/" + device + ":" + release + "/" + buildId + "/"
                + incremental + ":user/release-keys";
    }
}
