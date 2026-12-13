package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.trade.BeekeeperProfession.TRADES;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperProfession.TRADE_SETS;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperProfession.TRADE_TAGS;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperTradeTableTest.edge;
import static org.junit.Assert.*;

public class BeekeeperExportedTradesTest {
    private static final String ROOT = "data/resourcefulbees/";
    private static final String TAG3 = ROOT + "tags/villager_trade/beekeeper/level_3.json";
    private static final String TAG5 = ROOT + "tags/villager_trade/beekeeper/level_5.json";
    private static final String RECIPE = ROOT + "villager_trade/beekeeper/3/custom_honeycomb.json";
    private static final String CUSTOM = "resourcefulbees:beekeeper/3/custom_honeycomb";
    private static final String BUNDLE = "resourcefulbees:beekeeper/3/honeycomb";

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void generatedOnlyOffersAppendAndUseTheirSingularResultCount() throws Exception {
        Path cfg = tmp.newFolder("config").toPath();
        Path resources = cfg.resolve("resources");
        write(resources, TAG3, tag(false, BUNDLE, CUSTOM));
        write(resources, RECIPE, trade(2));
        write(resources, TAG5, tag(false, "resourcefulbees:beekeeper/5/queen_bee_banner", "resourcefulbees:beekeeper/5/test"));
        write(resources, ROOT + "villager_trade/beekeeper/5/test.json", trade(3));
        write(resources, ROOT + "villager_trade/beekeeper/3/stale.json", "[malformed_unreachable]");
        write(resources, ROOT + "trade_set/beekeeper/level_3.json", "[wrong_domain]");
        write(resources, ROOT + "tags/villager_trade/beekeeper/level_1.json", "[wrong_rank]");

        BeekeeperTradeTable defaults = BeekeeperTradeTable.load();
        BeekeeperTradeTable actual = from(cfg, null);
        assertEquals(ids(defaults, 1), ids(actual, 1));
        assertEquals(ids(defaults, 4), ids(actual, 4));
        assertEquals(BUNDLE, ids(actual, 3).get(0));
        assertEquals(1, Collections.frequency(ids(actual, 3), BUNDLE));
        assertEquals(defaults.level(3).trades.size() + 1, actual.level(3).trades.size());
        assertEquals(defaults.level(5).trades.size() + 1, actual.level(5).trades.size());
        assertEquals(2, result(actual, 3, CUSTOM));
        assertEquals(3, result(actual, 5, "resourcefulbees:beekeeper/5/test"));
    }

    @Test
    public void readsLiteralUniformDiscountInTheGeneratedConfigShape() throws Exception {
        Path cfg = tmp.newFolder("config").toPath();
        Path resources = cfg.resolve("resources");
        write(resources, TAG3, tag(false, CUSTOM));
        write(resources, RECIPE, "{\"wants\":{\"id\":\"resourcefulbees:gold_rose_bush\","
                + "\"count\":{\"type\":\"minecraft:uniform\",\"min\":8,\"max\":16}},"
                + "\"gives\":{\"id\":\"minecraft:paper\"},\"max_uses\":8,\"xp\":3,"
                + "\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":2},"
                + "\"reputation_discount\":{\"type\":\"minecraft:uniform\",\"min\":0.125,\"max\":0.625}}");
        BeekeeperTradeTable.Trade offer = from(cfg, null).level(3).trades.stream()
                .filter(trade -> CUSTOM.equals(trade.id)).findFirst().get();
        assertEquals(2, offer.resultCount(edge(false)));
        assertEquals(0.375F, offer.rollDiscount(new Random() {
            @Override public float nextFloat() { return 0.5F; }
        }), 0);
    }

    @Test
    public void bundledDefinitionAndHigherWorldWinnerBeatConfigEvenIfItsBytesAreInvalid() throws Exception {
        Path cfg = tmp.newFolder("config").toPath();
        Path resources = cfg.resolve("resources");
        write(resources, TAG3, tag(false, BUNDLE, CUSTOM));
        write(resources, ROOT + "villager_trade/beekeeper/3/honeycomb.json", "[]");
        write(resources, RECIPE, "[]");
        Path world = createWorld();
        write(world.resolve("pack"), RECIPE, trade(4));
        BeekeeperTradeTable actual = from(cfg, world);
        assertEquals(1, result(actual, 3, BUNDLE));
        assertEquals(4, result(actual, 3, CUSTOM));
        write(world.resolve("pack"), TAG3, tag(true, BUNDLE));
        assertEquals(Collections.singletonList(BUNDLE), ids(from(cfg, world), 3));
    }

    @Test
    public void referencedConfigErrorNamesTheFileButReplacementTagCanExcludeIt() throws Exception {
        Path cfg = tmp.newFolder("config").toPath();
        Path resources = cfg.resolve("resources");
        write(resources, TAG3, tag(false, CUSTOM));
        write(resources, RECIPE, "[]");
        try {
            from(cfg, null);
            fail("Accepted a broken reachable exported trade");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.toString(), expected.getMessage().contains(CUSTOM));
            assertTrue(expected.toString(), expected.getMessage().contains("custom_honeycomb.json"));
        }
        Path world = createWorld();
        write(world.resolve("pack"), TAG3, tag(true));
        assertTrue(ids(from(cfg, world), 3).isEmpty());
        write(world.resolve("pack"), TAG3, tag(true, BUNDLE));
        assertEquals(Collections.singletonList(BUNDLE), ids(from(cfg, world), 3));
    }

    @Test
    public void configTagCannotReplaceOrImportCrossRankOrForeignIds() throws Exception {
        Path cfg = tmp.newFolder("config").toPath();
        for (String invalid : new String[]{tag(true), tag(false, "resourcefulbees:beekeeper/5/test"),
                tag(false, "other:beekeeper/3/fake"), tag(false, "#resourcefulbees:beekeeper/3/test")}) {
            write(cfg.resolve("resources"), TAG3, invalid);
            try {
                from(cfg, null);
                fail("Accepted out-of-scope exported tag " + invalid);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.toString(), expected.getMessage().contains("Invalid exported beekeeper tag resourcefulbees:beekeeper/level_3"));
                assertTrue(expected.toString(), expected.getMessage().contains("level_3.json"));
            }
        }
    }

    private Path createWorld() throws IOException {
        Path world = tmp.newFolder("world").toPath();
        write(world.resolve("pack"), "pack.mcmeta", "{\"pack\":{\"pack_format\":3,\"description\":\"fixture\"}}");
        return world;
    }

    private static BeekeeperTradeTable from(Path config, Path world) throws IOException {
        BeekeeperExportedTrades c = BeekeeperExportedTrades.read(config);
        if (world == null) return BeekeeperTradeTable.load(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), c);
        Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> wins = LegacyDataPacks.load(Collections.emptyList(), world, TRADE_SETS, TRADES, TRADE_TAGS);
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new LinkedHashMap<>();
        wins.get(TRADE_TAGS).forEach((k, v) -> layers.put(k, Collections.singletonList(v)));
        return BeekeeperTradeTable.load(wins.get(TRADE_SETS), wins.get(TRADES), layers, c);
    }

    private static List<String> ids(BeekeeperTradeTable table, int rank) {
        return table.level(rank).trades.stream().map(t -> t.id).collect(Collectors.toList());
    }

    private static int result(BeekeeperTradeTable table, int rank, String id) {
        return table.level(rank).trades.stream().filter(t -> id.equals(t.id)).findFirst().get().resultCount(edge(false));
    }

    private static String trade(int count) {
        return "{\"wants\":{\"id\":\"resourcefulbees:gold_rose_bush\"},\"gives\":{\"id\":\"minecraft:paper\"},"
                + "\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":" + count + "}}";
    }

    private static String tag(boolean replace, String... ids) {
        String values = java.util.Arrays.stream(ids).map(value -> "\"" + value + "\"").collect(Collectors.joining(","));
        return "{\"replace\":" + replace + ",\"values\":[" + values + "]}";
    }

    private static void write(Path root, String path, String data) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, data.getBytes(StandardCharsets.UTF_8));
    }
}
