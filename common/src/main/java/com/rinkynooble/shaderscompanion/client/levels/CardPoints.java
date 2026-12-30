package com.rinkynooble.shaderscompanion.client.levels;

import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How strong a graphics card is, read from its name: 100 is a desktop GeForce RTX 5050. The numbers are estimates from
 * memory of common comparisons, not measurements, and may be off by a third. A card that is newer than these tables is
 * estimated from its generation and class. A modpack corrects single cards under "cards" in its levels file.
 */
final class CardPoints {
    enum Kind { NAMED_IN_FILE, DESKTOP, LAPTOP, BUILT_IN, SOFTWARE, UNKNOWN }

    record Found(double points, Kind kind) {
        public boolean known() {
            return kind != Kind.UNKNOWN;
        }
    }

    private static final Found UNKNOWN = new Found(0, Kind.UNKNOWN);
    private static final double LAPTOP = 0.75;
    /** How much faster the same class gets with each new generation. */
    private static final double PER_GENERATION = 1.15;

    private static final Pattern SOFTWARE = Pattern.compile("llvmpipe|softpipe|swrast|software rasterizer|gdi generic|basic render|swiftshader|svga3d|virgl|virtualbox");

    // NVIDIA: generation (the digits before the last two) -> class (the last two) -> points
    private static final NavigableMap<Integer, NavigableMap<Integer, Integer>> GEFORCE = new TreeMap<>(Map.of(
            5, table(10, 3, 50, 10, 60, 14, 70, 18, 80, 20),
            6, table(10, 3, 40, 6, 50, 11, 60, 21, 70, 26, 80, 30),
            7, table(10, 4, 30, 7, 40, 9, 50, 17, 60, 27, 70, 33, 80, 40),
            9, table(10, 6, 20, 8, 30, 10, 40, 12, 50, 26, 60, 31, 70, 50, 80, 58),
            10, table(10, 8, 30, 12, 50, 23, 60, 52, 70, 70, 80, 88),
            16, table(30, 28, 50, 40, 60, 60),
            20, table(50, 55, 60, 78, 70, 93, 80, 112),
            30, table(50, 70, 60, 92, 70, 135, 80, 175, 90, 200),
            40, table(50, 85, 60, 106, 70, 175, 80, 270, 90, 345),
            50, table(50, 100, 60, 132, 70, 205, 80, 290, 90, 420)));
    private static final NavigableMap<Integer, Integer> GEFORCE_MX = table(110, 12, 230, 14, 330, 17, 450, 24, 550, 28);

    // AMD: Radeon RX (and Radeon Pro) numbers -> points without "XT"
    private static final NavigableMap<Integer, Integer> RADEON_RX = table(
            400, 20, 470, 42, 480, 47, 500, 14, 560, 22, 570, 44, 580, 51, 590, 56, 600, 14,
            5300, 40, 5500, 49, 5600, 72, 5700, 87,
            6300, 25, 6400, 38, 6500, 43, 6600, 87, 6650, 92, 6700, 110, 6750, 117, 6800, 157, 6900, 172, 6950, 186,
            7400, 45, 7600, 104, 7700, 142, 7800, 168, 7900, 218,
            9050, 110, 9060, 128, 9070, 212);
    private static final NavigableMap<Integer, Integer> RADEON_BUILT_IN = table(610, 5, 660, 11, 680, 20, 740, 12, 760, 18, 780, 23,
            820, 6, 840, 14, 860, 22, 880, 26, 890, 30);
    private static final NavigableMap<Integer, Integer> RADEON_STRONG_BUILT_IN = table(8040, 58, 8050, 72, 8060, 90);
    private static final NavigableMap<Integer, Integer> RADEON_HD = table(1000, 2, 5000, 5, 7700, 12, 7800, 22, 7900, 30, 8000, 8);

    // Intel Arc cards, by letter and number
    private static final NavigableMap<Integer, Integer> ARC_A = table(310, 27, 350, 28, 370, 34, 380, 42, 530, 50, 550, 62, 580, 82, 750, 92, 770, 100);
    private static final NavigableMap<Integer, Integer> ARC_B = table(360, 38, 390, 48, 570, 112, 580, 130, 770, 170);

    private static final Pattern GEFORCE_NUMBER = Pattern.compile("(?:geforce|\\brtx|\\bgtx?|\\bgts)\\s*(?:(?:rtx|gtx?|gts)\\s*)?(\\d{3,4})\\s*(mx?\\b)?\\s*(ti\\b)?\\s*(super\\b)?");
    private static final Pattern GEFORCE_MX_NUMBER = Pattern.compile("\\bmx\\s*(\\d{3})\\b");
    private static final Pattern TITAN = Pattern.compile("\\btitan\\s*(rtx|v\\b|xp|x \\(pascal\\)|x)?");
    private static final Pattern WORKSTATION = Pattern.compile("(rtx pro|quadro rtx|rtx a|rtx|quadro p|quadro m|quadro k|quadro t|\\bt)\\s*(\\d{3,4})(m)?\\b(.*\\bada\\b)?");
    private static final Pattern RADEON_NUMBER = Pattern.compile("\\b(?:rx|pro w?)\\s*(\\d{3,4})\\s*(xtx|xt|gre)?(m|s)?\\b\\s*(xt)?");
    private static final Pattern RADEON_VEGA = Pattern.compile("\\bvega\\s*(\\d+|m\\b)?");
    private static final Pattern RADEON_SMALL = Pattern.compile("radeon\\s+(\\d{3})m\\b");
    private static final Pattern RADEON_STRONG = Pattern.compile("radeon\\s+(\\d{4})s\\b");
    private static final Pattern RADEON_OLD = Pattern.compile("\\br([579])\\b\\s*(m?)(\\d{3})?");
    private static final Pattern RADEON_HD_NUMBER = Pattern.compile("\\bhd\\s*(\\d{4})(m)?\\b");
    private static final Pattern RADEON_WX = Pattern.compile("\\bwx\\s*(\\d{4})\\b");
    private static final Pattern ARC_NUMBER = Pattern.compile("\\barc\\b.*?\\b([a-z])(\\d{3})(m)?\\b");
    private static final Pattern ARC_BUILT_IN = Pattern.compile("\\barc\\b.*?\\b1([34])0[vt]\\b");
    private static final Pattern INTEL_NUMBER = Pattern.compile("(uhd|hd) graphics\\s*p?(\\d{3,4})?");
    private static final Pattern APPLE = Pattern.compile("\\bapple m(\\d+)\\s*(pro|max|ultra)?");

    private CardPoints() {
    }

    /** @param exceptions points by card name, from the levels file */
    static Found of(String renderer, Map<String, Double> exceptions) {
        String shown = CardName.clean(renderer);
        String longest = null;
        for (String name : exceptions.keySet()) {
            if (CardName.means(name, shown) && (longest == null || name.length() > longest.length())) {
                longest = name;
            }
        }
        if (longest != null) {
            return new Found(exceptions.get(longest), Kind.NAMED_IN_FILE);
        }
        String name = shown.toLowerCase(Locale.ROOT);
        if (SOFTWARE.matcher(name).find()) {
            return new Found(0, Kind.SOFTWARE);
        }
        if (name.contains("nvidia") || name.contains("geforce") || name.contains("quadro")) {
            return nvidia(name);
        }
        if (name.contains("radeon") || name.contains("amd") || name.contains("firepro")) {
            return amd(name);
        }
        if (name.contains("intel")) {
            return intel(name);
        }
        Matcher apple = APPLE.matcher(name);
        if (apple.find()) {
            double times = apple.group(2) == null ? 1 : switch (apple.group(2)) {
                case "pro" -> 1.8;
                case "max" -> 3.2;
                default -> 5.5;
            };
            return builtIn((22 + 6 * Integer.parseInt(apple.group(1))) * times);
        }
        if (name.contains("adreno")) {
            return builtIn(12);
        }
        return UNKNOWN;
    }

    private static Found nvidia(String name) {
        boolean laptop = name.contains("laptop") || name.contains("max-q") || name.contains("mobile");
        Matcher titan = TITAN.matcher(name);
        if (titan.find()) {
            String which = titan.group(1) == null ? "" : titan.group(1);
            return card(switch (which) {
                case "rtx" -> 145;
                case "v" -> 130;
                case "xp" -> 115;
                case "x (pascal)" -> 108;
                case "x" -> 72;
                default -> 42;
            }, laptop);
        }
        if (!name.contains("geforce")) {
            Matcher workstation = WORKSTATION.matcher(name);
            if (workstation.find()) {
                return card(workstation(workstation.group(1).strip(), Integer.parseInt(workstation.group(2)), workstation.group(4) != null),
                        laptop || workstation.group(3) != null);
            }
        }
        Matcher mx = GEFORCE_MX_NUMBER.matcher(name);
        if (mx.find()) {
            // Laptop cards only: the numbers in the table are theirs
            return new Found(lookUp(GEFORCE_MX, Integer.parseInt(mx.group(1))), Kind.LAPTOP);
        }
        Matcher number = GEFORCE_NUMBER.matcher(name);
        if (!number.find()) {
            return UNKNOWN;
        }
        int digits = Integer.parseInt(number.group(1));
        if (digits >= 2000 && !name.contains("rtx")) {
            // The GeForce 7600, 8800 or 9800 of long ago
            return card(3, laptop);
        }
        double points = geforce(digits / 100, digits % 100);
        if (number.group(3) != null) {
            points *= 1.17;
        }
        if (number.group(4) != null) {
            points *= 1.12;
        }
        return card(points, laptop || number.group(2) != null);
    }

    private static double geforce(int generation, int cardClass) {
        Map.Entry<Integer, NavigableMap<Integer, Integer>> known = GEFORCE.floorEntry(generation);
        if (known == null) {
            return 3;
        }
        double points = lookUp(known.getValue(), cardClass);
        if (known.getKey().equals(GEFORCE.lastKey())) {
            // Newer than the table: the 5000 series is 50, the one after it 60
            points *= Math.pow(PER_GENERATION, (generation - known.getKey()) / 10);
        }
        return points;
    }

    /** Workstation cards: their numbers grow about evenly with their speed. */
    private static double workstation(String line, int number, boolean ada) {
        double thousands = number / 1000.0;
        return switch (line) {
            case "rtx pro" -> 58 * thousands;
            case "rtx a" -> 33 * thousands;
            case "rtx" -> (ada ? 50 : 24) * thousands;
            case "quadro rtx" -> Math.min(140, 24 * thousands);
            case "quadro p" -> 17 * thousands;
            case "quadro m" -> 11 * thousands;
            case "quadro k" -> 6 * thousands;
            default -> 12 + 25 * thousands;
        };
    }

    private static Found amd(String name) {
        Matcher vega = RADEON_VEGA.matcher(name);
        if (vega.find()) {
            String which = vega.group(1);
            if (which == null) {
                return name.contains("vega mobile") ? builtIn(9) : card(74, false);
            }
            if (which.equals("m")) {
                return card(38, false);
            }
            int units = Integer.parseInt(which);
            return units <= 20 ? builtIn(units + 1) : card(units < 60 ? 70 : 78, false);
        }
        if (name.contains("radeon vii")) {
            return card(100, false);
        }
        Matcher number = RADEON_NUMBER.matcher(name);
        if (number.find()) {
            int digits = Integer.parseInt(number.group(1));
            double points = lookUp(RADEON_RX, digits);
            if ("xtx".equals(number.group(2))) {
                points *= 1.3;
            } else if ("xt".equals(number.group(2)) || number.group(4) != null) {
                points *= 1.13;
            } else if ("gre".equals(number.group(2))) {
                points *= 0.94;
            }
            return card(points, number.group(3) != null);
        }
        Matcher small = RADEON_SMALL.matcher(name);
        if (small.find()) {
            return builtIn(lookUp(RADEON_BUILT_IN, Integer.parseInt(small.group(1))));
        }
        Matcher strong = RADEON_STRONG.matcher(name);
        if (strong.find()) {
            return builtIn(lookUp(RADEON_STRONG_BUILT_IN, Integer.parseInt(strong.group(1))));
        }
        Matcher wx = RADEON_WX.matcher(name);
        if (wx.find()) {
            return card(6.5 * Integer.parseInt(wx.group(1)) / 1000.0, false);
        }
        Matcher hd = RADEON_HD_NUMBER.matcher(name);
        if (hd.find()) {
            return card(lookUp(RADEON_HD, Integer.parseInt(hd.group(1))), hd.group(2) != null);
        }
        Matcher old = RADEON_OLD.matcher(name);
        if (old.find()) {
            boolean ownCard = old.group(3) != null || name.contains("fury") || name.contains("nano");
            if (!ownCard) {
                return builtIn(6);
            }
            return card(switch (old.group(1)) {
                case "9" -> name.contains("fury") || name.contains("nano") ? 55 : 38;
                case "7" -> 15;
                default -> 6;
            }, !old.group(2).isEmpty());
        }
        if (name.contains("vangogh") || name.contains("custom gpu")) {
            // Steam Deck
            return builtIn(14);
        }
        // "AMD Radeon Graphics" is what most processors with graphics report
        return name.contains("radeon graphics") || name.endsWith("radeon") ? builtIn(8) : UNKNOWN;
    }

    private static Found intel(String name) {
        Matcher arcBuiltIn = ARC_BUILT_IN.matcher(name);
        if (arcBuiltIn.find()) {
            return builtIn(arcBuiltIn.group(1).equals("4") ? 28 : 22);
        }
        Matcher arc = ARC_NUMBER.matcher(name);
        if (arc.find()) {
            char letter = arc.group(1).charAt(0);
            double points = lookUp(letter == 'a' ? ARC_A : ARC_B, Integer.parseInt(arc.group(2)));
            return card(points * Math.pow(PER_GENERATION, Math.max(0, letter - 'b')), arc.group(3) != null);
        }
        if (name.contains("arc")) {
            return builtIn(22);
        }
        if (name.contains("iris")) {
            return builtIn(name.contains("xe") ? 13 : 7);
        }
        Matcher number = INTEL_NUMBER.matcher(name);
        if (number.find()) {
            int digits = number.group(2) == null ? 0 : Integer.parseInt(number.group(2));
            if (number.group(1).equals("uhd")) {
                return builtIn(digits == 0 ? 7 : digits >= 750 ? 8 : digits >= 700 ? 6 : 5);
            }
            return builtIn(digits >= 500 && digits < 1000 ? 4 : digits >= 4000 ? 3 : 2);
        }
        return name.contains("graphics") ? builtIn(9) : UNKNOWN;
    }

    private static Found card(double points, boolean laptop) {
        return laptop ? new Found(points * LAPTOP, Kind.LAPTOP) : new Found(points, Kind.DESKTOP);
    }

    private static Found builtIn(double points) {
        return new Found(points, Kind.BUILT_IN);
    }

    /** The entry for this number, or for the next lower one; below the lowest, half of it. */
    private static double lookUp(NavigableMap<Integer, Integer> table, int number) {
        Map.Entry<Integer, Integer> entry = table.floorEntry(number);
        return entry != null ? entry.getValue() : table.firstEntry().getValue() / 2.0;
    }

    private static NavigableMap<Integer, Integer> table(int... pairs) {
        NavigableMap<Integer, Integer> table = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            table.put(pairs[i], pairs[i + 1]);
        }
        return table;
    }
}
