package com.teamresourceful.resourcefulbees.centrifuge;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Name lookup for the 26.3 donor's Java 25.0.3 Unicode data, including its generated block names. */
final class CentrifugeUnicodeNames {
    private static final String RESOURCE = "snbt-names.txt.gz";
    private static CentrifugeUnicodeNames names;

    private final Map<String, Integer> explicit = new HashMap<>();
    private final List<Range> generated = new ArrayList<>();

    private CentrifugeUnicodeNames() {}

    static synchronized int codePoint(String name) {
        if (names == null) names = load();
        return names.find(name.trim().toUpperCase(Locale.ROOT));
    }

    private int find(String name) {
        Integer codePoint = explicit.get(name);
        if (codePoint != null) return codePoint;

        // The JDK fallback requires an exact block name and its canonical uppercase hex suffix.
        int space = name.lastIndexOf(' ');
        if (space < 0) return -1;
        String hex = name.substring(space + 1);
        if (hex.length() > 6) return -1;
        int candidate;
        try {
            candidate = Integer.parseInt(hex, 16);
        } catch (NumberFormatException invalid) {
            return -1;
        }
        if (!Integer.toHexString(candidate).toUpperCase(Locale.ROOT).equals(hex)) return -1;
        String prefix = name.substring(0, space);
        for (Range range : generated) {
            if (candidate >= range.first && candidate <= range.last && prefix.equals(range.prefix)) return candidate;
        }
        return -1;
    }

    private static CentrifugeUnicodeNames load() {
        CentrifugeUnicodeNames table = new CentrifugeUnicodeNames();
        try (InputStream resource = CentrifugeUnicodeNames.class.getResourceAsStream(RESOURCE)) {
            if (resource == null) throw new IOException("Missing " + RESOURCE);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(resource), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    int tab = line.indexOf('\t');
                    if (tab < 1 || tab == line.length() - 1) throw new IOException("Invalid row in " + RESOURCE);
                    String name = line.substring(tab + 1);
                    int dash = line.indexOf('-');
                    if (dash >= 0 && dash < tab) {
                        int first = Integer.parseInt(line.substring(0, dash), 16);
                        int last = Integer.parseInt(line.substring(dash + 1, tab), 16);
                        table.generated.add(new Range(first, last, name));
                    } else {
                        table.explicit.put(name, Integer.parseInt(line.substring(0, tab), 16));
                    }
                }
            }
        } catch (IOException | NumberFormatException invalid) {
            throw new IllegalArgumentException("Cannot load pinned SNBT Unicode names: " + invalid.getMessage(), invalid);
        }
        return table;
    }

    private static final class Range {
        final int first;
        final int last;
        final String prefix;

        Range(int first, int last, String prefix) {
            this.first = first;
            this.last = last;
            this.prefix = prefix;
        }
    }
}
