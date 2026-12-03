package app.shop.delivery;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The states and union territories of India, for the address of an order, and a guess of the state from a PIN code so
 * that the shopper rarely has to choose it. The guess is left out where one PIN code area lies in two of them.
 */
public final class States {

    /** All 36, as the address form lists them. */
    public static final List<String> ALL = List.of("Andaman and Nicobar Islands", "Andhra Pradesh",
            "Arunachal Pradesh", "Assam", "Bihar", "Chandigarh", "Chhattisgarh",
            "Dadra and Nagar Haveli and Daman and Diu", "Delhi", "Goa", "Gujarat", "Haryana", "Himachal Pradesh",
            "Jammu and Kashmir", "Jharkhand", "Karnataka", "Kerala", "Ladakh", "Lakshadweep", "Madhya Pradesh",
            "Maharashtra", "Manipur", "Meghalaya", "Mizoram", "Nagaland", "Odisha", "Puducherry", "Punjab",
            "Rajasthan", "Sikkim", "Tamil Nadu", "Telangana", "Tripura", "Uttar Pradesh", "Uttarakhand",
            "West Bengal");

    /**
     * The GST code of each, as the first two digits of a GSTIN and on a tax invoice. Andhra Pradesh has had 37 since
     * Telangana became a state; Dadra and Nagar Haveli and Daman and Diu has 26 since the two became one.
     */
    private static final Map<String, String> GST_CODES = Map.ofEntries(Map.entry("Jammu and Kashmir", "01"),
            Map.entry("Himachal Pradesh", "02"), Map.entry("Punjab", "03"), Map.entry("Chandigarh", "04"),
            Map.entry("Uttarakhand", "05"), Map.entry("Haryana", "06"), Map.entry("Delhi", "07"),
            Map.entry("Rajasthan", "08"), Map.entry("Uttar Pradesh", "09"), Map.entry("Bihar", "10"),
            Map.entry("Sikkim", "11"), Map.entry("Arunachal Pradesh", "12"), Map.entry("Nagaland", "13"),
            Map.entry("Manipur", "14"), Map.entry("Mizoram", "15"), Map.entry("Tripura", "16"),
            Map.entry("Meghalaya", "17"), Map.entry("Assam", "18"), Map.entry("West Bengal", "19"),
            Map.entry("Jharkhand", "20"), Map.entry("Odisha", "21"), Map.entry("Chhattisgarh", "22"),
            Map.entry("Madhya Pradesh", "23"), Map.entry("Gujarat", "24"),
            Map.entry("Dadra and Nagar Haveli and Daman and Diu", "26"), Map.entry("Maharashtra", "27"),
            Map.entry("Karnataka", "29"), Map.entry("Goa", "30"), Map.entry("Lakshadweep", "31"),
            Map.entry("Kerala", "32"), Map.entry("Tamil Nadu", "33"), Map.entry("Puducherry", "34"),
            Map.entry("Andaman and Nicobar Islands", "35"), Map.entry("Telangana", "36"),
            Map.entry("Andhra Pradesh", "37"), Map.entry("Ladakh", "38"));

    /** The start of a PIN code and its state; "" where it cannot be told. The longest start that fits wins. */
    private static final Map<String, String> BY_START = new HashMap<>();

    static {
        range(110, 110, "Delhi");
        range(121, 136, "Haryana");
        range(140, 159, "Punjab");
        range(160, 160, "");
        start("1600", "Chandigarh");
        range(171, 177, "Himachal Pradesh");
        range(180, 193, "Jammu and Kashmir");
        range(194, 194, "Ladakh");
        range(201, 285, "Uttar Pradesh");
        range(246, 246, "Uttarakhand");
        range(248, 249, "Uttarakhand");
        range(263, 263, "Uttarakhand");
        range(244, 244, "");
        range(247, 247, "");
        range(262, 262, "");
        range(301, 345, "Rajasthan");
        range(360, 396, "Gujarat");
        start("36252", "Dadra and Nagar Haveli and Daman and Diu");
        start("36257", "Dadra and Nagar Haveli and Daman and Diu");
        range(396, 396, "");
        range(400, 445, "Maharashtra");
        range(403, 403, "Goa");
        range(450, 488, "Madhya Pradesh");
        range(490, 497, "Chhattisgarh");
        range(500, 509, "Telangana");
        range(515, 535, "Andhra Pradesh");
        range(560, 591, "Karnataka");
        range(600, 643, "Tamil Nadu");
        range(605, 605, "");
        range(670, 695, "Kerala");
        start("68255", "Lakshadweep");
        start("673310", "Puducherry");
        range(700, 743, "West Bengal");
        range(737, 737, "Sikkim");
        range(744, 744, "Andaman and Nicobar Islands");
        range(751, 770, "Odisha");
        range(781, 788, "Assam");
        range(790, 792, "Arunachal Pradesh");
        range(793, 794, "Meghalaya");
        range(795, 795, "Manipur");
        range(796, 796, "Mizoram");
        range(797, 798, "Nagaland");
        range(799, 799, "Tripura");
        range(800, 855, "Bihar");
        range(814, 816, "Jharkhand");
        range(822, 822, "Jharkhand");
        range(825, 829, "Jharkhand");
        range(831, 835, "Jharkhand");
    }

    private States() {}

    /** The state of a PIN code, where it can be told. */
    public static Optional<String> guess(String pin) {
        for (int length = Math.min(6, pin.length()); length >= 3; length--) {
            var state = BY_START.get(pin.substring(0, length));
            if (state != null) {
                return Optional.of(state).filter(s -> !s.isEmpty());
            }
        }
        return Optional.empty();
    }

    /** The state as it is written in the list, whatever the capitals and spaces typed; empty when it is not one. */
    public static Optional<String> named(String typed) {
        var wanted = typed.strip().replaceAll("\\s+", " ");
        return ALL.stream().filter(s -> s.equalsIgnoreCase(wanted)).findFirst();
    }

    /** The GST code of a state of the list: "29" for Karnataka. */
    public static Optional<String> gstCode(String state) {
        return Optional.ofNullable(GST_CODES.get(state));
    }

    /** The state of a GST code: "Karnataka" for "29". */
    public static Optional<String> ofGstCode(String code) {
        return GST_CODES.entrySet().stream().filter(e -> e.getValue().equals(code)).map(Map.Entry::getKey).findFirst();
    }

    private static void range(int from, int to, String state) {
        for (int start = from; start <= to; start++) {
            BY_START.put(Integer.toString(start), state);
        }
    }

    private static void start(String start, String state) {
        BY_START.put(start, state);
    }
}
