package top.niunaijun.blackbox.fake.spoof;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Real device builds only. Do not add invented values: an unknown fingerprint is itself a signal. */
public final class DeviceCatalog {
    private static final SecureRandom RANDOM = new SecureRandom();

    // All values verified 2026-12-09 against Google's own factory images (dl.google.com
    // oriole-*-factory-*.zip): build IDs/dates/SDK levels via the official build-numbers page,
    // incrementals + board + device + model read from the images' system/vendor build.prop.
    // ro.product.board=oriole, ro.board.platform=gs101. ro.hardware is bootloader-supplied
    // (androidboot.hardware); the bootloader's board table contains oriole — consistent, but
    // not directly readable from a static image.
    private static final List<DeviceTemplate> ALL = Arrays.asList(
            pixel6("pixel6-sd1a-210817-037", 31, "SD1A.210817.037", "7862242", "2021-11-05"),
            pixel6("pixel6-sq1d-220105-007", 31, "SQ1D.220105.007", "8030436", "2022-01-05"),
            pixel6("pixel6-sq1d-220205-004", 31, "SQ1D.220205.004", "8151327", "2022-02-05"),
            pixel6("pixel6-sq3a-220705-003", 32, "SQ3A.220705.003", "8671607", "2022-07-05"));

    private DeviceCatalog() {}

    private static DeviceTemplate pixel6(String id, int sdk, String buildId, String incremental, String patch) {
        return new DeviceTemplate(id, sdk, "12", "google", "Google", "Pixel 6", "oriole", "oriole",
                "oriole", "oriole", buildId, incremental, patch);
    }

    public static DeviceTemplate get(String id) {
        if (id == null) return null;
        for (DeviceTemplate t : ALL) {
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    /** Picks a template whose SDK equals the real device SDK; "" means no safe match, keep the real device. */
    public static String pickIdForSdk(int sdk) {
        List<DeviceTemplate> matches = new ArrayList<>();
        for (DeviceTemplate t : ALL) {
            if (t.sdk == sdk) matches.add(t);
        }
        if (matches.isEmpty()) return "";
        return matches.get(RANDOM.nextInt(matches.size())).id;
    }
}
