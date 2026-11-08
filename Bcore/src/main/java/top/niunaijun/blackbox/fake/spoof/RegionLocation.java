package top.niunaijun.blackbox.fake.spoof;

/** A stable position inside the region of a profile, used while the user has not picked a spot on the map. */
public final class RegionLocation {
    private RegionLocation() {}

    /** {latitude, longitude} near the capital of the profile region, or null when the profile has no region. */
    public static double[] forProfile(SpoofConfig cfg) {
        CountryCatalog.Country c = cfg.country();
        if (c == null) return null;
        // A small offset (about +-1 km) derived from the identity, so profiles do not share one exact point.
        int h = cfg.androidId.hashCode();
        double dLat = (((h & 0xFFFF) / 65535.0) - 0.5) * 0.02;
        double dLon = ((((h >>> 16) & 0xFFFF) / 65535.0) - 0.5) * 0.02 / Math.cos(Math.toRadians(c.capitalLat));
        return new double[]{c.capitalLat + dLat, c.capitalLon + dLon};
    }
}
