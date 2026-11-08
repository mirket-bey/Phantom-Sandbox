package top.niunaijun.blackbox.fake.spoof;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;

/** Region data per country: carriers, time zone, language and a rough map area. */
public final class CountryCatalog {
    private static final SecureRandom RANDOM = new SecureRandom();

    public static final class Carrier {
        public final String numeric; // MCC + MNC, e.g. "23415"
        public final String name;    // TODO verify: display names are cosmetic and not fully verified

        Carrier(String numeric, String name) {
            this.numeric = numeric;
            this.name = name;
        }
    }

    public static final class Country {
        public final String id;          // lower case ISO 3166-1 alpha-2
        public final String name;
        public final String timeZone;    // IANA id
        public final String languageTag; // BCP 47
        public final double capitalLat;
        public final double capitalLon;
        public final double south, west, north, east; // rough bounding box
        public final List<Carrier> carriers;

        Country(String id, String name, String timeZone, String languageTag,
                double capitalLat, double capitalLon,
                double south, double west, double north, double east, List<Carrier> carriers) {
            this.id = id;
            this.name = name;
            this.timeZone = timeZone;
            this.languageTag = languageTag;
            this.capitalLat = capitalLat;
            this.capitalLon = capitalLon;
            this.south = south;
            this.west = west;
            this.north = north;
            this.east = east;
            this.carriers = carriers;
        }

        public Carrier carrier(String numeric) {
            for (Carrier c : carriers) {
                if (c.numeric.equals(numeric)) return c;
            }
            return null;
        }

        public Carrier randomCarrier() {
            return carriers.get(RANDOM.nextInt(carriers.size()));
        }

        boolean contains(double lat, double lon) {
            return lat >= south && lat <= north && lon >= west && lon <= east;
        }
    }

    // MCC/MNC pairs come from public operator lists. The bounding boxes are rough placeholders: they
    // overlap neighbouring countries near borders (for example Canada next to the contiguous US), so
    // the plan is to replace them with real borders (Natural Earth, public domain) and a point-in-polygon test.
    // The United States spans several time zones, America/New_York is used as a single default for now.
    private static final List<Country> ALL = Arrays.asList(
            new Country("gb", "United Kingdom", "Europe/London", "en-GB",
                    51.5074, -0.1278, 49.8, -8.7, 60.9, 1.8, Arrays.asList(
                    new Carrier("23415", "Vodafone"), new Carrier("23410", "O2 - UK"),
                    new Carrier("23420", "3"), new Carrier("23430", "EE"))),
            new Country("us", "United States", "America/New_York", "en-US",
                    38.9072, -77.0369, 24.4, -125.0, 49.4, -66.9, Arrays.asList(
                    new Carrier("310260", "T-Mobile"), new Carrier("310410", "AT&T"),
                    new Carrier("311480", "Verizon"))),
            new Country("tr", "Turkey", "Europe/Istanbul", "tr-TR",
                    39.9334, 32.8597, 35.8, 25.6, 42.2, 44.9, Arrays.asList(
                    new Carrier("28601", "Turkcell"), new Carrier("28602", "Vodafone TR"),
                    new Carrier("28603", "TT Mobil"))),
            new Country("de", "Germany", "Europe/Berlin", "de-DE",
                    52.5200, 13.4050, 47.2, 5.8, 55.1, 15.1, Arrays.asList(
                    new Carrier("26201", "Telekom.de"), new Carrier("26202", "vodafone.de"),
                    new Carrier("26207", "o2 - de"))));

    private CountryCatalog() {}

    public static List<Country> all() {
        return ALL;
    }

    public static Country get(String id) {
        if (id == null) return null;
        for (Country c : ALL) {
            if (c.id.equals(id)) return c;
        }
        return null;
    }

    /** The country whose area contains the point, or null when the point is outside every known country. */
    public static Country forPoint(double lat, double lon) {
        Country best = null;
        double bestDist = Double.MAX_VALUE;
        for (Country c : ALL) {
            if (!c.contains(lat, lon)) continue;
            double dLat = lat - c.capitalLat;
            double dLon = (lon - c.capitalLon) * Math.cos(Math.toRadians(lat));
            double dist = dLat * dLat + dLon * dLon;
            if (dist < bestDist) {
                bestDist = dist;
                best = c;
            }
        }
        return best;
    }
}
