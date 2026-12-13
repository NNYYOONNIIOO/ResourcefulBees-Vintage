package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Resourceful Lib 6.0.1 color codec and shared legacy RGB projection. */
public final class LegacyColor {
    private static final long START_NANOS = System.nanoTime();
    private static final int CYCLE_STEPS = 763;
    private static final Map<String, Integer> NAMED_COLORS = namedColors();
    public static final LegacyColor WHITE = new LegacyColor(0xFFFFFF, null, true);
    public static final LegacyColor RAINBOW = new LegacyColor(0xFF0000, "rainbow", false);
    private final int packed;
    private final String specialName;
    private final boolean defaultValue;

    private LegacyColor(int packed, @Nullable String specialName, boolean defaultValue) {
        this.packed = packed;
        this.specialName = specialName;
        this.defaultValue = defaultValue;
    }

    /** Strict form for legacy callers that do not read the Resourceful Lib color codec. */
    public static LegacyColor parse(String value) {
        if ("rainbow".equalsIgnoreCase(value)) return RAINBOW;
        if (!value.matches("#[a-fA-F0-9]{6}")) throw new IllegalArgumentException("Unknown RGB color " + value);
        return solid(Integer.parseInt(value.substring(1), 16));
    }

    /** Missing optional values use DEFAULT; invalid JSON shapes still fail required fields. */
    public static LegacyColor decode(@Nullable JsonElement raw) {
        if (raw == null || raw.isJsonNull()) return WHITE;
        if (raw.isJsonObject()) {
            JsonObject rgba = raw.getAsJsonObject();
            // Upstream packs unmasked integer channels, including out-of-range components.
            int packed = channel(rgba.get("a")) << 24 | channel(rgba.get("r")) << 16
                    | channel(rgba.get("g")) << 8 | channel(rgba.get("b"));
            return new LegacyColor(packed, null, false);
        }
        if (!raw.isJsonPrimitive()) throw new IllegalArgumentException("Invalid color");
        JsonPrimitive value = raw.getAsJsonPrimitive();
        if (value.isNumber()) return new LegacyColor(value.getAsInt(), null, false);
        if (!value.isString()) throw new IllegalArgumentException("Invalid color");
        String name = value.getAsString().toLowerCase(Locale.ROOT);
        if (name.equals("rainbow")) return RAINBOW;
        if (name.startsWith("#") || name.startsWith("0x")) {
            try {
                return new LegacyColor(Long.decode(name).intValue(), null, false);
            } catch (NumberFormatException invalid) {
                return WHITE;
            }
        }
        Integer packed = NAMED_COLORS.get(name);
        return packed == null ? WHITE : new LegacyColor(packed, name, false);
    }

    private static int channel(@Nullable JsonElement raw) {
        if (raw == null || !raw.isJsonPrimitive()) return 255;
        JsonPrimitive value = raw.getAsJsonPrimitive();
        return value.isNumber() ? value.getAsInt() : 255;
    }

    public static LegacyColor solid(int rgb) { return new LegacyColor(rgb & 0xFFFFFF, null, false); }

    public boolean animated() { return this == RAINBOW; }

    public int rgb() { return rgbAt((System.nanoTime() - START_NANOS) / 40_000_000L); }

    int rgbAt(long steps) {
        if (!animated()) return packed & 0xFFFFFF;
        int step = (int) Math.floorMod(steps, (long) CYCLE_STEPS);
        if (step < 255) return ((255 - step) << 16) | (step << 8);
        if (step < 509) return ((509 - step) << 8) | (step - 254);
        return ((step - 508) << 16) | (763 - step);
    }

    // A 26.3 layer compares the whole Color, not the visible RGB or current animation frame.
    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof LegacyColor)) return false;
        LegacyColor other = (LegacyColor) obj;
        return packed == other.packed && defaultValue == other.defaultValue && Objects.equals(specialName, other.specialName);
    }

    @Override
    public int hashCode() { return Objects.hash(packed, specialName, defaultValue); }

    private static Map<String, Integer> namedColors() {
        // Packed values of Resourceful Lib 6.0.1 ConstantColors (zero alpha). Rainbow stays animated above.
        String entries =
                "aliceblue=f0f8ff antiquewhite=faebd7 aqua=00ffff aquamarine=7fffd4 azure=f0ffff beige=f5f5dc bisque=ffe4c4 " +
                "black=000000 blanchedalmond=ffebcd blue=0000ff blueviolet=8a2be2 brown=a52a2a burlywood=deb887 " +
                "cadetblue=5f9ea0 chartreuse=7fff00 chocolate=d2691e coral=ff7f50 cornflowerblue=6495ed cornsilk=fff8dc " +
                "crimson=dc143c cyan=00ffff darkblue=00008b darkcyan=008b8b darkgoldenrod=b8860b darkgray=a9a9a9 " +
                "darkgreen=006400 darkgrey=a9a9a9 darkkhaki=bdb76b darkmagenta=8b008b darkolivegreen=556b2f darkorange=ff8c00 " +
                "darkorchid=9932cc darkred=8b0000 darksalmon=e9967a darkseagreen=8fbc8f darkslateblue=483d8b " +
                "darkslategray=2f4f4f darkslategrey=2f4f4f darkturquoise=00ced1 darkviolet=9400d3 deeppink=ff1493 " +
                "deepskyblue=00bfff dimgray=696969 dimgrey=696969 dodgerblue=1e90ff firebrick=b22222 floralwhite=fffaf0 " +
                "forestgreen=228b22 fuchsia=ff00ff gainsboro=dcdcdc ghostwhite=f8f8ff gold=ffd700 goldenrod=daa520 gray=808080 " +
                "green=008000 greenyellow=adff2f grey=808080 honeydew=f0fff0 hotpink=ff69b4 indianred=cd5c5c indigo=4b0082 " +
                "ivory=fffff0 khaki=f0e68c lavender=e6e6fa lavenderblush=fff0f5 lawngreen=7cfc00 lemonchiffon=fffacd " +
                "lightblue=add8e6 lightcoral=f08080 lightcyan=e0ffff lightgoldenrodyellow=fafad2 lightgray=d3d3d3 " +
                "lightgreen=90ee90 lightgrey=d3d3d3 lightpink=ffb6c1 lightsalmon=ffa07a lightseagreen=20b2aa " +
                "lightskyblue=87cefa lightslategray=778899 lightslategrey=778899 lightsteelblue=b0c4de lightyellow=ffffe0 " +
                "lime=00ff00 limegreen=32cd32 linen=faf0e6 magenta=ff00ff maroon=800000 mediumaquamarine=66cdaa " +
                "mediumblue=0000cd mediumorchid=ba55d3 mediumpurple=9370db mediumseagreen=3cb371 mediumslateblue=7b68ee " +
                "mediumspringgreen=00fa9a mediumturquoise=48d1cc mediumvioletred=c71585 midnightblue=191970 mintcream=f5fffa " +
                "mistyrose=ffe4e1 moccasin=ffe4b5 navajowhite=ffdead navy=000080 oldlace=fdf5e6 olive=808000 olivedrab=6b8e23 " +
                "orange=ffa500 orangered=ff4500 orchid=da70d6 palegoldenrod=eee8aa palegreen=98fb98 paleturquoise=afeeee " +
                "palevioletred=db7093 papayawhip=ffefd5 peachpuff=ffdab9 peru=cd853f pink=ffc0cb plum=dda0dd powderblue=b0e0e6 " +
                "purple=800080 rebeccapurple=663399 red=ff0000 rosybrown=bc8f8f royalblue=4169e1 saddlebrown=8b4513 " +
                "salmon=fa8072 sandybrown=f4a460 seagreen=2e8b57 seashell=fff5ee sienna=a0522d silver=c0c0c0 skyblue=87ceeb " +
                "slateblue=6a5acd slategray=708090 slategrey=708090 snow=fffafa springgreen=00ff7f steelblue=4682b4 tan=d2b48c " +
                "teal=008080 thistle=d8bfd8 tomato=ff6347 turquoise=40e0d0 violet=ee82ee wheat=f5deb3 white=ffffff " +
                "whitesmoke=f5f5f5 yellow=ffff00 yellowgreen=9acd32";
        Map<String, Integer> colors = new HashMap<>();
        for (String entry : entries.split(" ")) {
            int separator = entry.indexOf('=');
            colors.put(entry.substring(0, separator), Integer.parseInt(entry.substring(separator + 1), 16));
        }
        return Collections.unmodifiableMap(colors);
    }

}
