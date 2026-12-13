package com.teamresourceful.resourcefulbees.trade;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class BeekeeperTradeTableTest {
    private final BeekeeperTradeTable table = BeekeeperTradeTable.load();

    @Test
    public void loadsAllSourceCandidatesInTheirDeclaredSets() {
        int[] counts = {2, 4, 21, 70, 22};
        for (int rank = 1; rank <= counts.length; rank++) {
            BeekeeperTradeTable.Level level = table.level(rank);
            assertEquals("resourcefulbees:beekeeper/level_" + rank, level.randomSequence);
            assertRange(level.amount, 2, 2);
            assertFalse(level.allowDuplicates);
            assertEquals(counts[rank - 1], level.trades.size());
            assertEquals(level.trades.size(), new HashSet<>(ids(rank)).size());
            assertTrue(level.trades.stream().allMatch(t -> t.wants.item.equals("resourcefulbees:gold_rose_bush")));
        }
        assertEquals(Arrays.asList("wax", "bee_jar"), ids(1));
        assertEquals(Arrays.asList("scraper", "smoker", "honey_dipper", "bee_box"), ids(2));
        assertEquals(Arrays.asList("beehive", "bee_nest", "nest/acacia/1"), ids(4).subList(0, 3));
        assertEquals(68, ids(4).stream().filter(id -> id.startsWith("nest/")).count());
        assertTrue(ids(4).contains("nest/crimson_nylium/4"));
        assertTrue(ids(5).contains("queen_bee_banner"));
        assertFalse(ids(5).contains("courier_bee"));
    }

    @Test
    public void retainsSourceCountsComponentsAndCodecDefaults() {
        BeekeeperTradeTable.Trade wax = trade(1, "wax");
        assertRange(wax.wants.count, 1, 2);
        assertRange(wax.gives.count, 1, 1);
        assertRange(wax.uses, 12, 12);
        assertNull(wax.additional);
        BeekeeperTradeTable.Trade tools = trade(2, "bee_box");
        assertRange(tools.wants.count, 6, 12);
        assertRange(tools.additional.count, 1, 2);
        assertEquals("resourcefulbees:waxed_planks", tools.additional.item);
        assertRange(trade(3, "rainbow_honey_bucket").additional.count, 1, 4);
        BeekeeperTradeTable.Trade nest = trade(4, "nest/crimson_nylium/4");
        assertRange(nest.wants.count, 16, 32);
        assertRange(nest.additional.count, 8, 24);
        assertRange(nest.uses, 4, 4); // omitted by BeekeeperTradeProvider's codec
        assertEquals(0.1F, nest.rollDiscount(edge(false)), 0);
        BeekeeperTradeTable.Trade mushroom = trade(5, "red_mushroom_bee");
        assertEquals(4F, mushroom.rollDiscount(edge(false)), 0); // Shipped trade, not the TradeData authoring codec.
        assertRange(mushroom.wants.count, 32, 64);
        assertRange(mushroom.uses, 2, 2);
        assertRange(mushroom.xp, 3, 3);
        assertEquals("resourcefulbees:red_mushroom_bee", mushroom.gives.components
                .getAsJsonObject("resourcefulbees:jar_bee").get("entity_type").getAsString());
        assertEquals(6, trade(5, "queen_bee_banner").gives.components.getAsJsonArray("minecraft:banner_patterns").size());
    }

    @Test
    public void bundledSalesAndDiscountsDoNotDrawRandomValues() {
        // The 119 pinned offers use their default result count and only literal discounts.
        Random noRoll = new Random() {
            @Override public int nextInt(int bound) { throw new AssertionError("Unexpected legacy result roll"); }
            @Override public float nextFloat() { throw new AssertionError("Unexpected discount roll"); }
        };
        int inspected = 0;
        for (int rank = 1; rank <= BeekeeperTradeTable.LEVELS; rank++) {
            for (BeekeeperTradeTable.Trade trade : table.level(rank).trades) {
                assertEquals(trade.id, 1, trade.resultCount(noRoll));
                assertTrue(trade.id, trade.rollDiscount(noRoll) >= 0);
                inspected++;
            }
        }
        assertEquals(119, inspected);
    }

    @Test
    public void selectsWithoutReplacementAndTriesTheNextCandidateOnFailure() {
        List<String> attempts = new ArrayList<>();
        List<String> offers = table.select(2, edge(false), (trade, rng) -> {
            attempts.add(trade.id);
            return trade.id.endsWith("/scraper") ? null : trade.id;
        });
        assertEquals(Arrays.asList(id(2, "scraper"), id(2, "smoker"), id(2, "honey_dipper")), attempts);
        assertEquals(attempts.subList(1, 3), offers);
        assertEquals(Arrays.asList(id(1, "bee_jar"), id(1, "wax")), table.select(1, edge(true), (t, r) -> t.id));
        assertEquals(2, table.select(1, edge(false), (t, r) -> t.id).size()); // no mutation by prior draws
    }

    @Test
    public void doesNotFillFromAnotherLevelOrDuplicateWhenThePoolIsExhausted() {
        assertEquals(Arrays.asList(id(1, "wax")), table.select(1, edge(false), (t, r) -> t.id.endsWith("/wax") ? t.id : null));
        assertTrue(table.select(5, edge(false), (t, r) -> null).isEmpty());
        assertTrue(table.select(6, edge(false), (t, r) -> { throw new AssertionError("No fallback set"); }).isEmpty());
    }

    static Random edge(boolean upper) {
        return new Random(0) {
            @Override public int nextInt(int bound) { return upper ? bound - 1 : 0; }
        };
    }

    private static void assertRange(BeekeeperTradeTable.Count range, int min, int max) {
        assertEquals(min, range.roll(edge(false)));
        assertEquals(max, range.roll(edge(true)));
    }

    private List<String> ids(int rank) {
        return table.level(rank).trades.stream().map(t -> t.id.substring(id(rank, "").length())).collect(Collectors.toList());
    }

    private BeekeeperTradeTable.Trade trade(int rank, String path) {
        return table.level(rank).trades.stream().filter(t -> t.id.equals(id(rank, path))).findFirst().get();
    }

    static String id(int rank, String path) { return "resourcefulbees:beekeeper/" + rank + "/" + path; }
}
