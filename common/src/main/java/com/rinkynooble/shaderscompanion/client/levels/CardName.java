package com.rinkynooble.shaderscompanion.client.levels;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Makes a readable name out of what the graphics driver reports, without driver versions and other extras. */
final class CardName {
    /** Layers that run OpenGL on top of something else and name the real card in brackets. */
    private static final Pattern WRAPPER = Pattern.compile("^(?:D3D12|zink[^(]*)\\s*\\((.*)\\)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRADEMARK = Pattern.compile("\\((?:R|TM|C)\\)|[\u00ae\u2122\u00a9]", Pattern.CASE_INSENSITIVE);
    /** "/PCIe/SSE2" and the like at the end. */
    private static final Pattern BUS = Pattern.compile("/(?:PCI|PCIe|AGP|SSE2|integrated)\\b.*$", Pattern.CASE_INSENSITIVE);
    /** Brackets hold driver versions and chip names, only "(Pascal)" tells two cards apart. */
    private static final Pattern BRACKETS = Pattern.compile("\\((?!Pascal\\))[^()]*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MESA = Pattern.compile("^Mesa(?: DRI)?\\s+", Pattern.CASE_INSENSITIVE);
    /** Words that say nothing about which card it is. */
    private static final Pattern FILLER = Pattern.compile("\\b(?:graphics|gpu|series|with|design)\\b");

    private CardName() {
    }

    /** The name to show, for example "NVIDIA GeForce RTX 5050" for "NVIDIA GeForce RTX 5050/PCIe/SSE2". */
    static String clean(String renderer) {
        if (renderer == null) {
            return "";
        }
        String name = TRADEMARK.matcher(renderer).replaceAll(" ").strip();
        Matcher wrapper = WRAPPER.matcher(name);
        if (wrapper.matches()) {
            name = wrapper.group(1);
        }
        name = BUS.matcher(name).replaceAll("");
        String before;
        do {
            before = name;
            name = BRACKETS.matcher(name).replaceAll(" ");
        } while (!name.equals(before));
        name = MESA.matcher(name.strip()).replaceAll("");
        return name.replaceAll("\\s+", " ").strip();
    }

    /** The processor's name without the core count and the graphics part: "AMD Ryzen 7 5700G". */
    static String cleanProcessor(String processor) {
        if (processor == null) {
            return "";
        }
        return TRADEMARK.matcher(processor).replaceAll(" ")
                .replaceAll("^\\s*\\d+x\\s+", "")
                .replaceAll("(?i)\\s+(?:with|w/)\\s+Radeon.*$", "")
                .replaceAll("(?i)\\s+\\d+-Core Processor.*$", "")
                .replaceAll("\\s+", " ").strip();
    }

    /** Lower case and without filler words, for comparing names. */
    static String simplify(String name) {
        return FILLER.matcher(clean(name).toLowerCase(Locale.ROOT)).replaceAll(" ").replaceAll("\\s+", " ").strip();
    }

    /**
     * Whether a name from the levels file means this card. It has to match up to the end of the card's name, so
     * "RTX 3060" means the RTX 3060 and neither the RTX 3060 Ti nor the laptop card.
     */
    static boolean means(String fromFile, String card) {
        String wanted = simplify(fromFile);
        String actual = simplify(card);
        return !wanted.isEmpty() && (actual.equals(wanted) || actual.endsWith(" " + wanted));
    }
}
