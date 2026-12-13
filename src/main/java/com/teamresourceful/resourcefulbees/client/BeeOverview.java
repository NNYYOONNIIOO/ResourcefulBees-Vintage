package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.BeeCombat;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;

import javax.annotation.Nullable;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.teamresourceful.resourcefulbees.client.BeepediaCatalog.translate;

/** The body of a visible bee Overview, in the same order as the 26.3 layout. */
final class BeeOverview {
    private static final int GAP = 5, DISCOVERY_PAD = 4;
    private static final int WHITE = 0xffffff, YELLOW = 0xffff00, GREEN = 0x008000;
    private static final String DISCOVERY_TEXT = "gui.resourcefulbees.beepedia.discovery.";

    private final FontRenderer font;
    private final int discoveryTop, generalTop, height;
    private final List<List<String>> lore = new ArrayList<>();
    private final String exactTime, relativeTime;
    private final String[] labels = {
            translate("bee_subtab.overview.max_time_in_hive", "Max Time In Hive"),
            translate("bee_subtab.overview.passive", "Passive"),
            translate("bee_subtab.overview.removes_stinger", "Removes Stinger"),
            translate("bee_subtab.overview.poison", "Poison"),
            translate("bee_subtab.overview.invulnerable", "Invulnerable")
    };
    private final String[] values;

    BeeOverview(FontRenderer font, int width, BeeDefinition bee, long discoveredAt) {
        this.font = font;
        int row = 0;
        for (String paragraph : BeepediaCatalog.beeLore(bee.id())) {
            List<String> lines = font.listFormattedStringToWidth(paragraph, Math.max(8, width));
            lore.add(lines);
            row += lines.size() * font.FONT_HEIGHT + GAP;
        }
        DiscoveryTime discovery = DiscoveryTime.at(discoveredAt, Instant.now().getEpochSecond(), ZoneId.systemDefault());
        if (discovery.unit == null) {
            exactTime = translate("discovery.unavailable", discovery.exact);
            relativeTime = exactTime;
        } else {
            exactTime = discovery.exact;
            relativeTime = I18n.format(DISCOVERY_TEXT + discovery.unit, discovery.count);
        }
        discoveryTop = row + DISCOVERY_PAD;
        generalTop = discoveryTop + font.FONT_HEIGHT + DISCOVERY_PAD + GAP;
        height = generalTop + (labels.length + 1) * (font.FONT_HEIGHT + GAP) - GAP;
        BeeCombat combat = bee.combat();
        values = new String[]{Integer.toString(bee.hiveTime()), yesNo(combat.passive), yesNo(combat.removeStingerOnAttack),
                yesNo(combat.inflictsPoison), yesNo(combat.invulnerable)};
    }

    int height() { return height; }

    @Nullable String draw(int x, int y, int width, int clipTop, int clipBottom, int mx, int my) {
        int row = y;
        for (List<String> paragraph : lore) {
            if (row >= clipBottom) break;
            for (String line : paragraph) {
                if (row >= clipBottom) break;
                if (row + font.FONT_HEIGHT > clipTop) {
                    font.drawString(line, x + (width - font.getStringWidth(line)) / 2, row, WHITE);
                }
                row += font.FONT_HEIGHT;
            }
            row += GAP;
        }
        int dateY = y + discoveryTop;
        int dateX = property(translate("bee_subtab.overview.discovered", "Discovered"), relativeTime, x, dateY, width, clipTop, clipBottom);
        int lineY = y + generalTop;
        if (lineY < clipBottom && lineY + font.FONT_HEIGHT + 1 > clipTop) {
            font.drawStringWithShadow(translate("bee_subtab.overview.general", "General"), x, lineY, YELLOW);
        }
        for (int i = 0; i < labels.length; i++) {
            lineY += font.FONT_HEIGHT + GAP;
            property(labels[i], values[i], x, lineY, width, clipTop, clipBottom);
        }
        return my >= clipTop && my < clipBottom && my >= dateY && my < dateY + font.FONT_HEIGHT
                && mx >= Math.max(x, dateX) && mx < x + width ? exactTime : null;
    }

    /** Just the value's own text rectangle is hoverable, not its label or the space between. */
    private int property(String label, String value, int x, int y, int width, int clipTop, int clipBottom) {
        int valueX = x + width - font.getStringWidth(value);
        if (y < clipBottom && y + font.FONT_HEIGHT > clipTop) {
            font.drawString(label, x, y, WHITE);
            font.drawString(value, valueX, y, GREEN);
        }
        return valueX;
    }

    private static String yesNo(boolean value) { return I18n.format(value ? "gui.yes" : "gui.no"); }

    static final class DiscoveryTime {
        private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        private static final DiscoveryTime UNAVAILABLE = new DiscoveryTime("N/A", null, 0L);

        final String exact;
        @Nullable final String unit;
        final long count;

        private DiscoveryTime(String exact, @Nullable String unit, long count) {
            this.exact = exact;
            this.unit = unit;
            this.count = count;
        }

        static DiscoveryTime at(long discoveredAt, long now, ZoneId zone) {
            if (discoveredAt <= 0L) return UNAVAILABLE;
            try {
                String exact = FORMAT.withZone(zone).format(Instant.ofEpochSecond(discoveredAt));
                if (discoveredAt > now) return new DiscoveryTime(exact, "now", 0L);
                long ago = now - discoveredAt;
                if (ago < 60L) return new DiscoveryTime(exact, "seconds_ago", ago);
                if (ago < 3600L) return new DiscoveryTime(exact, "minutes_ago", ago / 60L);
                if (ago < 86400L) return new DiscoveryTime(exact, "hours_ago", ago / 3600L);
                return new DiscoveryTime(exact, "days_ago", ago / 86400L);
            } catch (DateTimeException invalidTimestamp) {
                return UNAVAILABLE;
            }
        }
    }
}
