package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.teamresourceful.resourcefulbees.trade.BeekeeperProfession.TRADES;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperProfession.TRADE_SETS;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperProfession.TRADE_TAGS;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperTradeTableTest.edge;
import static org.junit.Assert.*;

public class BeekeeperWorldTradeTest {
    private static final String META = "{\"pack\":{\"pack_format\":3,\"description\":\"trade fixture\"}}";
    private static final String WAX = "resourcefulbees:beekeeper/1/wax";
    private static final String JAR = "resourcefulbees:beekeeper/1/bee_jar";
    private static final ResourceLocation LEVEL = new ResourceLocation("resourcefulbees:beekeeper/level_1");
    private static final String LEVEL_SET = "data/resourcefulbees/trade_set/beekeeper/level_1.json";
    private static final String LEVEL_TAG = "data/resourcefulbees/tags/villager_trade/beekeeper/level_1.json";
    private static final String OFFER = "data/custom/villager_trade/prepared.json";
    private static final String OFFER_ID = "custom:prepared";
    private static final String MAIN = "\"wants\":{\"id\":\"minecraft:apple\"},\"gives\":{\"id\":\"minecraft:diamond\",\"count\":2}";

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void zipWinsWholeDefinitionWhileTagLayersCanRemoveAndReinsert() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path low = folder(packs.resolve("a-directory"));
        write(low, OFFER, "{\"wants\":{},\"wrong_lower_format\":true}");
        write(low, LEVEL_TAG, "{\"values\":[\"#custom:extra\"],\"remove\":[\"" + WAX + "\",\"custom:absent\"]}");
        write(low, "data/custom/tags/villager_trade/extra.json", "{\"values\":[\"" + OFFER_ID
                + "\",{\"id\":\"#custom:missing\",\"required\":false}]}");
        Path high = packs.resolve("z-priority.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(high))) {
            zip(zip, "pack.mcmeta", META);
            zip(zip, OFFER, "{" + MAIN + ",\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":3,\"add\":true}}");
            zip(zip, LEVEL_TAG, "{\"values\":[\"" + WAX + "\"]}");
        }
        Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> values = winners(packs);
        LegacyDataPacks.Resource lowTag = legacy(low, TRADE_TAGS).get(LEVEL);
        LegacyDataPacks.Resource highTag = legacy(high, TRADE_TAGS).get(LEVEL);
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new java.util.LinkedHashMap<>();
        layers.put(LEVEL, Arrays.asList(lowTag, highTag));
        layers.put(new ResourceLocation("custom:extra"), Collections.singletonList(legacy(low, TRADE_TAGS).get(new ResourceLocation("custom:extra"))));
        BeekeeperTradeTable table = BeekeeperTradeTable.load(values.get(TRADE_SETS), values.get(TRADES), layers);
        assertEquals(Arrays.asList(JAR, OFFER_ID, WAX), ids(table));
        MerchantRecipe offer = bind(table).offer(table.level(1).trades.get(1), edge(false), true);
        assertTrue(offer instanceof FFDModernMerchantRecipe);
        assertSame(Items.DIAMOND, offer.getItemToSell().getItem());
        assertEquals(5, offer.getItemToSell().getCount());
        assertEquals(4, offer.getMaxTradeUses());
    }

    @Test
    public void replaceWithEmptyTagDoesNotFallBackToBundledOrAnotherRank() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("erase"));
        write(high, LEVEL_TAG, "{\"replace\":true,\"values\":[]}");
        BeekeeperTradeTable changed = table(packs);
        assertTrue(ids(changed).isEmpty());
        assertTrue(bind(changed).select(1, edge(false), true).isEmpty());
        assertEquals(4, changed.level(2).trades.size());
        assertEquals(Arrays.asList(WAX, JAR), ids(BeekeeperTradeTable.load()));
    }

    @Test
    public void setAmountSupportsUniformAndOnlySuccessfulDrawsCanRepeat() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("replace"));
        write(high, LEVEL_SET, "{\"trades\":[\"" + WAX + "\",\"" + JAR
                + "\"],\"amount\":{\"type\":\"minecraft:uniform\",\"min\":2,\"max\":4},\"allow_duplicates\":true}");
        BeekeeperTradeTable table = table(packs);
        assertNull(table.level(1).randomSequence);
        assertEquals(Arrays.asList(JAR, JAR), table.select(1, edge(false), (trade, random) -> trade.id.equals(WAX) ? null : trade.id));
        assertEquals(Arrays.asList(JAR, JAR, JAR, JAR), table.select(1, edge(true), (trade, random) -> trade.id));
        assertTrue(table.select(1, edge(true), (trade, random) -> null).isEmpty());
    }

    @Test
    public void newOfferUsesNewTableButExistingUsedOfferKeepsItsNbt() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("replace"));
        write(high, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        write(high, OFFER, "{" + MAIN + ",\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":7},\"xp\":5}");
        LegacyTradeOffers baseline = bind(BeekeeperTradeTable.load());
        BeekeeperProfession.Career career = (BeekeeperProfession.Career) BeekeeperProfession.create(baseline).getCareer(0);
        boolean ffd = FFDConfig.modernVillagerSystem;
        try {
            FFDConfig.modernVillagerSystem = true;
            MerchantRecipeList existing = new MerchantRecipeList();
            career.addOffers(1, existing, edge(false), null);
            MerchantRecipe newDefault = existing.get(0);
            assertEquals(1, newDefault.getItemToSell().getCount());
            NBTTagCompound priorSale = newDefault.writeToTags();
            priorSale.getCompoundTag("sell").setByte("Count", (byte) 2);
            MerchantRecipe used = new FFDModernMerchantRecipe(priorSale);
            assertEquals(2, used.getItemToSell().getCount());
            existing.set(0, used);
            used.incrementToolUses();
            NBTTagCompound before = used.writeToTags();
            MerchantRecipeList fresh = new MerchantRecipeList();
            career.addOffers(1, fresh, edge(false), new BeekeeperProfession.WorldOffers(bind(table(packs))));
            assertEquals(1, fresh.size());
            FFDModernMerchantRecipe made = (FFDModernMerchantRecipe) fresh.get(0);
            assertSame(Items.DIAMOND, made.getItemToSell().getItem());
            assertEquals(7, made.getItemToSell().getCount());
            assertEquals(5, made.getVillagerExperience());
            assertEquals(0F, made.getPriceMultiplier(), 0); // Published trade default, not TradeData's 0.05.
            assertSame(used, existing.get(0));
            assertEquals(2, existing.get(0).getItemToSell().getCount());
            assertEquals(before, existing.get(0).writeToTags());
        } finally { FFDConfig.modernVillagerSystem = ffd; }
    }

    @Test
    public void reloadedCompactResultMatchesPaymentAndKeepsTheOldOffer() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path pack = folder(packs.resolve("compact-result"));
        write(pack, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        String terms = "\"wants\":{\"id\":\"minecraft:apple\",\"count\":2},\"additional_wants\":{\"id\":\"minecraft:bucket\"},"
                + "\"max_uses\":6,\"xp\":3,";
        write(pack, OFFER, "{" + terms + "\"gives\":{\"id\":\"minecraft:paper\",\"count\":2}}");
        MerchantRecipe existing = bind(table(packs)).select(1, edge(false), true).get(0);
        existing.incrementToolUses();
        NBTTagCompound saved = existing.writeToTags();

        write(pack, OFFER, "{" + terms + "\"gives\":\"minecraft:paper\"}");
        LegacyTradeOffers reloaded = bind(table(packs));
        ItemStack apples = new ItemStack(Items.APPLE, 2);
        ItemStack bucket = new ItemStack(Items.BUCKET);
        for (boolean modernFfd : new boolean[]{false, true}) {
            MerchantRecipeList fresh = new MerchantRecipeList();
            fresh.addAll(reloaded.select(1, edge(false), modernFfd));
            assertEquals(1, fresh.size());
            assertNull(fresh.canRecipeBeUsed(apples, ItemStack.EMPTY, 0));
            MerchantRecipe offer = fresh.canRecipeBeUsed(apples, bucket, 0);
            assertSame(fresh.get(0), offer);
            assertSame(Items.PAPER, offer.getItemToSell().getItem());
            assertEquals(1, offer.getItemToSell().getCount());
            assertEquals(6, offer.getMaxTradeUses());
            if (modernFfd) assertEquals(3, ((FFDModernMerchantRecipe) offer).getVillagerExperience());
        }
        assertEquals(saved, existing.writeToTags());
        FFDModernMerchantRecipe restored = new FFDModernMerchantRecipe(saved);
        assertEquals(saved, restored.writeToTags());
        assertSame(Items.PAPER, restored.getItemToSell().getItem());
        assertEquals(2, restored.getItemToSell().getCount());
        assertEquals(1, restored.getToolUses());
        assertEquals(6, restored.getMaxTradeUses());
        assertEquals(3, restored.getVillagerExperience());
    }

    @Test
    public void compactResultStartsAtOneBeforeTheCountModifier() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path pack = folder(packs.resolve("compact-result"));
        write(pack, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        write(pack, OFFER, "{\"wants\":{\"id\":\"minecraft:apple\"},\"gives\":\"paper\","
                + "\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":2,\"add\":true}}");
        MerchantRecipe offer = bind(table(packs)).select(1, edge(false), false).get(0);
        assertSame(Items.PAPER, offer.getItemToSell().getItem());
        assertEquals(3, offer.getItemToSell().getCount());
    }

    @Test
    public void onlyValidItemIdsCanUseTheCompactResultForm() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path pack = folder(packs.resolve("compact-result"));
        write(pack, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        for (String bad : Arrays.asList("true", "7", "[]", "null", "\"#minecraft:paper\"")) {
            write(pack, OFFER, "{\"wants\":{\"id\":\"minecraft:apple\"},\"gives\":" + bad + "}");
            invalid(packs, "prepared.json", OFFER_ID);
        }
        write(pack, OFFER, "{\"wants\":\"minecraft:apple\",\"gives\":\"minecraft:paper\"}");
        invalid(packs, "prepared.json", OFFER_ID);
    }

    @Test
    public void uniformDiscountRollsOncePerNewFfdOfferAndSurvivesNbt() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path pack = folder(packs.resolve("discount"));
        write(pack, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        write(pack, OFFER, "{" + MAIN + ",\"reputation_discount\":"
                + "{\"type\":\"minecraft:uniform\",\"min\":0.125,\"max\":0.625}}");
        BeekeeperTradeTable table = table(packs);
        BeekeeperTradeTable.Trade trade = table.level(1).trades.get(0);
        LegacyTradeOffers offers = bind(table);
        DiscountRoll low = new DiscountRoll(0.25F);
        assertNotNull(offers.offer(trade, low, false));
        assertEquals(0, low.draws); // No FFD discount in the vanilla recipe.
        FFDModernMerchantRecipe old = (FFDModernMerchantRecipe) offers.offer(trade, low, true);
        assertEquals(1, low.draws);
        assertEquals(0.25F, old.getPriceMultiplier(), 0);
        assertEquals(4, old.getMaxTradeUses());
        assertEquals(1, old.getVillagerExperience());
        old.incrementToolUses();
        NBTTagCompound saved = old.writeToTags();

        DiscountRoll high = new DiscountRoll(0.75F);
        FFDModernMerchantRecipe fresh = (FFDModernMerchantRecipe) offers.offer(trade, high, true);
        assertEquals(1, high.draws);
        assertEquals(0.5F, fresh.getPriceMultiplier(), 0);

        // Modern Mth.nextFloat treats equal or inverted endpoints as min, without a draw.
        for (String max : Arrays.asList("0.875", "0.75")) {
            write(pack, OFFER, "{" + MAIN + ",\"reputation_discount\":"
                    + "{\"type\":\"minecraft:uniform\",\"min\":0.875,\"max\":" + max + "}}");
            BeekeeperTradeTable reloaded = table(packs);
            DiscountRoll unused = new DiscountRoll(0.5F);
            FFDModernMerchantRecipe reloadedOffer = (FFDModernMerchantRecipe) bind(reloaded)
                    .offer(reloaded.level(1).trades.get(0), unused, true);
            assertEquals(0.875F, reloadedOffer.getPriceMultiplier(), 0);
            assertEquals(0, unused.draws);
        }

        assertEquals(saved, old.writeToTags());
        FFDModernMerchantRecipe restored = new FFDModernMerchantRecipe(saved.copy());
        assertEquals(0.25F, restored.getPriceMultiplier(), 0);
        assertEquals(1, restored.getToolUses());
        assertEquals(saved, restored.writeToTags());
    }

    @Test
    public void rejectsDiscountsOutsideTheLiteralUniformSubsetWithTheirSource() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path pack = folder(packs.resolve("discount"));
        write(pack, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        for (String value : Arrays.asList("\"custom:discount\"", "{\"type\":\"minecraft:score\"}",
                "{\"type\":\"minecraft:uniform\",\"min\":{\"type\":\"minecraft:constant\",\"value\":0.1},\"max\":0.5}",
                "{\"type\":\"minecraft:uniform\",\"min\":0.25,\"max\":1e100}",
                "{\"type\":\"minecraft:uniform\",\"min\":-0.25,\"max\":0.5}",
                "{\"type\":\"minecraft:uniform\",\"max\":0.5}")) {
            write(pack, OFFER, "{" + MAIN + ",\"reputation_discount\":" + value + "}");
            invalid(packs, "prepared.json: Invalid reputation_discount", OFFER_ID);
        }
    }

    @Test
    public void cyclicAndMissingRequiredReferencesFailBeforeWorldPublication() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("cycle"));
        write(high, LEVEL_TAG, "{\"values\":[\"#resourcefulbees:beekeeper/level_1\"]}");
        invalid(packs, "Cyclic", "resourcefulbees:beekeeper/level_1");
        write(high, LEVEL_TAG, "{\"values\":[\"custom:missing\"]}");
        invalid(packs, "Missing villager_trade", "custom:missing");
        assertEquals(Arrays.asList(WAX, JAR), ids(BeekeeperTradeTable.load()));
    }

    @Test
    public void obsoletePluralIsIgnoredAndCannotOverrideTheSingularModifier() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("replace"));
        write(high, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        String obsolete = ",\"given_item_modifiers\":[{\"function\":\"minecraft:set_count\",\"count\":9}]";
        write(high, OFFER, "{" + MAIN + obsolete + "}");
        assertEquals(2, bind(table(packs)).select(1, edge(false), false).get(0).getItemToSell().getCount());
        String supported = ",\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":4}";
        write(high, OFFER, "{" + MAIN + obsolete + supported + "}");
        assertEquals(4, bind(table(packs)).select(1, edge(false), false).get(0).getItemToSell().getCount());
    }

    @Test
    public void rejectsLegacyPacketOverflow() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("replace"));
        write(high, OFFER, "{" + MAIN + "}");
        write(high, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":255,\"allow_duplicates\":true}");
        invalid(packs, "exceeds 255", "resourcefulbees:beekeeper/level_");
    }

    @Test
    public void modernInlineListAppliesSetCountInOrderAndRejectsUnsupportedFunctions() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("modifier-sequence"));
        write(high, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        String addThree = "{\"type\":\"minecraft:set_count\",\"count\":3,\"add\":true}";
        String setSeven = "{\"type\":\"minecraft:set_count\",\"count\":7}";
        String start = "{" + MAIN + ",\"given_item_modifier\":[";
        write(high, OFFER, start + addThree + "," + setSeven + "," + addThree + "]}");
        assertEquals(10, bind(table(packs)).select(1, edge(false), false).get(0).getItemToSell().getCount());
        write(high, OFFER, start + "]}");
        assertEquals(2, bind(table(packs)).select(1, edge(false), false).get(0).getItemToSell().getCount());
        write(high, OFFER, start + "{\"type\":\"minecraft:enchant_randomly\",\"count\":1}]}");
        invalid(packs, "Expected a set_count modifier", OFFER_ID);
        invalid(packs, "modifier-sequence", OFFER_ID);
    }

    @Test
    public void generatedJarColorShapesReadWithoutSubstitutingTheBee() throws Exception {
        Path packs = temp.newFolder().toPath();
        Path high = folder(packs.resolve("replace"));
        write(high, LEVEL_SET, "{\"trades\":\"" + OFFER_ID + "\",\"amount\":1}");
        for (String color : Arrays.asList("\"rainbow\"", "\"#a0bc\"", "41148")) {
            write(high, OFFER, "{\"wants\":{\"id\":\"minecraft:apple\"},\"gives\":{\"id\":\"resourcefulbees:bee_jar\","
                    + "\"components\":{\"resourcefulbees:jar_bee\":{\"entity_type\":\"custom:amber\",\"insertion_game_time\":0,"
                    + "\"display_name\":{\"translate\":\"entity_type.resourcefulbees.amber\"},\"color\":" + color + "}}}}");
            MerchantRecipe result = bind(table(packs)).select(1, edge(false), false).get(0);
            assertTrue(result.getItemToSell().getItem() instanceof ItemBeeJar);
            assertTrue(result.getItemToSell().getTagCompound().toString().contains("custom:amber"));
        }
    }

    private static void invalid(Path packs, String reason, String id) throws IOException {
        try { table(packs); fail("Accepted invalid trade pack: " + reason); }
        catch (IllegalArgumentException failure) {
            assertTrue(failure.toString(), failure.getMessage().contains(reason));
            assertTrue(failure.toString(), failure.getMessage().contains(id));
        }
    }

    private static Map<ResourceLocation, LegacyDataPacks.Resource> legacy(Path source, String kind) throws IOException {
        return LegacyDataPacks.load(Collections.singletonList(source), source.resolve("no-world-packs"), kind).get(kind);
    }

    private static Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> winners(Path packs) throws IOException {
        return LegacyDataPacks.load(Collections.emptyList(), packs, TRADE_SETS, TRADES, TRADE_TAGS);
    }

    private static BeekeeperTradeTable table(Path packs) throws IOException {
        Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> read = winners(packs);
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new java.util.LinkedHashMap<>();
        read.get(TRADE_TAGS).forEach((id, entry) -> layers.put(id, Collections.singletonList(entry)));
        return BeekeeperTradeTable.load(read.get(TRADE_SETS), read.get(TRADES), layers);
    }

    private static List<String> ids(BeekeeperTradeTable table) {
        return table.level(1).trades.stream().map(trade -> trade.id).collect(Collectors.toList());
    }

    private static LegacyTradeOffers bind(BeekeeperTradeTable table) {
        Item jar = new ItemBeeJar();
        return LegacyTradeOffers.bind(table, id -> {
            if (new ResourceLocation("resourcefulbees:bee_jar").equals(id)) return jar;
            return "minecraft".equals(id.getResourceDomain()) ? Item.REGISTRY.getObject(id) : Items.APPLE;
        }, id -> true, (id, why) -> fail(id + ": " + why));
    }

    private static Path folder(Path pack) throws IOException { write(pack, "pack.mcmeta", META); return pack; }

    private static void write(Path dir, String path, String text) throws IOException {
        Path file = dir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void zip(ZipOutputStream zip, String path, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static final class DiscountRoll extends Random {
        private final float value;
        private int draws;

        private DiscountRoll(float value) { this.value = value; }
        @Override public float nextFloat() { draws++; return value; }
        @Override public int nextInt(int bound) { throw new AssertionError("Unexpected integer draw"); }
    }
}
