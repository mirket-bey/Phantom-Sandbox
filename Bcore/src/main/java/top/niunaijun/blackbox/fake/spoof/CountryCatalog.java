package top.niunaijun.blackbox.fake.spoof;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;

/** Region data per country: carriers, time zone and language. */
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
        public final List<Carrier> carriers;

        Country(String id, String name, String timeZone, String languageTag, List<Carrier> carriers) {
            this.id = id;
            this.name = name;
            this.timeZone = timeZone;
            this.languageTag = languageTag;
            this.carriers = carriers;
        }

        public String mcc() {
            return carriers.get(0).numeric.substring(0, 3);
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
    }

    // MCC/MNC pairs come from public operator lists. The United States spans several time zones,
    // America/New_York is used as a single default for now.
    private static final List<Country> ALL = Arrays.asList(
            new Country("gb", "United Kingdom", "Europe/London", "en-GB", Arrays.asList(
                    new Carrier("23415", "Vodafone"), new Carrier("23410", "O2 - UK"),
                    new Carrier("23420", "3"), new Carrier("23430", "EE"))),
            new Country("us", "United States", "America/New_York", "en-US", Arrays.asList(
                    new Carrier("310260", "T-Mobile"), new Carrier("310410", "AT&T"),
                    new Carrier("311480", "Verizon"))),
            new Country("tr", "Turkey", "Europe/Istanbul", "tr-TR", Arrays.asList(
                    new Carrier("28601", "Turkcell"), new Carrier("28602", "Vodafone TR"),
                    new Carrier("28603", "TT Mobil"))),
            new Country("de", "Germany", "Europe/Berlin", "de-DE", Arrays.asList(
                    new Carrier("26201", "Telekom.de"), new Carrier("26202", "vodafone.de"),
                    new Carrier("26207", "o2 - de"))));

    private CountryCatalog() {}

    public static Country get(String id) {
        if (id == null) return null;
        for (Country c : ALL) {
            if (c.id.equals(id)) return c;
        }
        return null;
    }

    public static Country random() {
        return ALL.get(RANDOM.nextInt(ALL.size()));
    }
}
