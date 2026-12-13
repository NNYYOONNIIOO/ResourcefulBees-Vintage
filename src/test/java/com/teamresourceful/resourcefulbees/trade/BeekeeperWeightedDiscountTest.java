package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class BeekeeperWeightedDiscountTest {
    private static final String ID = "r89:emeralds_for_cookies";
    private static final String OFFER = "data/r89/villager_trade/emeralds_for_cookies.json";

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void choosesWeightedBranchesAndSavesTheRolledFfdPrice() throws IOException {
        LegacyTradeOffers offers = bind(fixture());
        FFDModernMerchantRecipe first = select(offers, 0.25F, new OfferRoll(6, 1));
        for (int i = 0; i < 4; i++) first.incrementToolUses();
        first.updateDemand();
        assertEquals(2, first.getDemand());
        assertEquals(4, first.getItemToBuy().getCount()); // 3 base + floor(3 * 2 * 0.25).
        NBTTagCompound saved = first.writeToTags();

        // Slot 2 is the first uniform bucket: the intervening zero-weight provider is never rolled.
        select(offers, 0.75F, new OfferRoll(6, 2, 0.25F));
        select(offers, 1.25F, new OfferRoll(6, 4, 0.75F));
        select(offers, 4F, new OfferRoll(6, 5));
        assertEquals(saved, first.writeToTags());

        FFDModernMerchantRecipe restored = new FFDModernMerchantRecipe(saved.copy());
        assertEquals(0.25F, restored.getPriceMultiplier(), 0F);
        assertEquals(4, restored.getItemToBuy().getCount());
        assertEquals(4, restored.getToolUses());
        assertEquals(saved, restored.writeToTags());

        OfferRoll legacyRoll = new OfferRoll(0, 0);
        List<MerchantRecipe> legacy = offers.select(1, legacyRoll, false);
        legacyRoll.assertExhausted(); // The legacy offer has no discount to roll.
        assertEquals(1, legacy.size());
        assertEquals(MerchantRecipe.class, legacy.get(0).getClass());
    }

    @Test
    public void singlePositiveBucketStillRollsTheWeightedList() throws IOException {
        LegacyTradeOffers offers = bind(withDiscount(weighted("[{\"weight\":0,\"data\":4},"
                + "{\"weight\":1,\"data\":{\"type\":\"minecraft:uniform\",\"min\":0.875,\"max\":0.875}}]")));
        select(offers, 0.875F, new OfferRoll(1, 0)); // The degenerate uniform itself draws nothing.
    }

    @Test
    public void acceptsTheLargestTotalWeightWithoutExpandingBuckets() throws IOException {
        LegacyTradeOffers offers = bind(withDiscount(weighted("[{\"weight\":2147483646,\"data\":0.25},"
                + "{\"weight\":1,\"data\":4}]")));
        select(offers, 4F, new OfferRoll(Integer.MAX_VALUE, Integer.MAX_VALUE - 1));
    }

    @Test
    public void rejectsMalformedOrUnsupportedDistributionEntriesWithTradeSource() throws IOException {
        for (String distribution : new String[]{
                "null", "{}", "[]", "[false]", "[{\"weight\":0,\"data\":1}]", "[{\"data\":1}]",
                "[{\"weight\":1}]", "[{\"weight\":-1,\"data\":1},{\"weight\":2,\"data\":1}]",
                "[{\"weight\":0.5,\"data\":1}]", "[{\"weight\":2147483648,\"data\":1}]",
                "[{\"weight\":2147483647,\"data\":1},{\"weight\":1,\"data\":1}]",
                "[{\"weight\":1,\"data\":1,\"extra\":0}]", "[{\"weight\":1,\"data\":-0.25}]",
                "[{\"weight\":1,\"data\":1e100}]", "[{\"weight\":1,\"data\":\"r89:provider\"}]",
                "[{\"weight\":1,\"data\":" + weighted("[{\"weight\":1,\"data\":1}]") + "}]",
                "[{\"weight\":1,\"data\":1},{\"weight\":0,\"data\":{\"type\":\"minecraft:score\"}}]"}) {
            assertRejected(weighted(distribution));
        }
        assertRejected("{\"type\":\"minecraft:weighted_list\"}");
    }

    private void assertRejected(String discount) throws IOException {
        JsonObject trade = withDiscount(discount);
        IllegalArgumentException invalid = assertThrows(discount, IllegalArgumentException.class, () -> bind(trade));
        String message = invalid.getMessage();
        assertTrue(message, message.contains("Invalid beekeeper trade set resourcefulbees:beekeeper/level_1"));
        assertTrue(message, message.contains("Invalid beekeeper trade " + ID));
        assertTrue(message, message.contains("emeralds_for_cookies.json: Invalid reputation_discount"));
    }

    private static String weighted(String distribution) {
        return "{\"type\":\"minecraft:weighted_list\",\"distribution\":" + distribution + "}";
    }

    private static JsonObject withDiscount(String discount) throws IOException {
        JsonObject trade = fixture();
        trade.add("reputation_discount", new JsonParser().parse(discount));
        return trade;
    }

    private static JsonObject fixture() throws IOException {
        try (InputStreamReader input = new InputStreamReader(BeekeeperWeightedDiscountTest.class.getResourceAsStream(
                "/beekeeper/r89-emeralds-for-cookies.json"), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(input).getAsJsonObject();
        }
    }

    private LegacyTradeOffers bind(JsonObject trade) throws IOException {
        Path packs = temp.newFolder().toPath();
        Path pack = packs.resolve("r89-bakery");
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":3,\"description\":\"R89 weighted trade test\"}}");
        write(pack.resolve("data/resourcefulbees/trade_set/beekeeper/level_1.json"),
                "{\"trades\":\"" + ID + "\",\"amount\":1}");
        write(pack.resolve(OFFER), trade.toString());
        Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> data = LegacyDataPacks.load(
                Collections.emptyList(), packs, BeekeeperProfession.TRADE_SETS, BeekeeperProfession.TRADES);
        BeekeeperTradeTable table = BeekeeperTradeTable.load(data.get(BeekeeperProfession.TRADE_SETS),
                data.get(BeekeeperProfession.TRADES), Collections.emptyMap());
        return LegacyTradeOffers.bind(table, ForgeRegistries.ITEMS::getValue, id -> false,
                (id, reason) -> { if (ID.equals(id)) fail(reason); });
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(StandardCharsets.UTF_8));
    }

    private static FFDModernMerchantRecipe select(LegacyTradeOffers offers, float expected, OfferRoll roll) {
        List<MerchantRecipe> recipes = offers.select(1, roll, true);
        roll.assertExhausted();
        assertEquals(1, recipes.size());
        assertTrue(recipes.get(0) instanceof FFDModernMerchantRecipe);
        FFDModernMerchantRecipe recipe = (FFDModernMerchantRecipe) recipes.get(0);
        assertSame(Items.EMERALD, recipe.getBaseCost().getItem());
        assertEquals(3, recipe.getBaseCost().getCount());
        assertSame(Items.WHEAT, recipe.getSecondItemToBuy().getItem());
        assertEquals(1, recipe.getSecondItemToBuy().getCount());
        assertSame(Items.COOKIE, recipe.getItemToSell().getItem());
        assertEquals(8, recipe.getItemToSell().getCount());
        assertEquals(6, recipe.getMaxTradeUses());
        assertEquals(4, recipe.getVillagerExperience());
        assertEquals(expected, recipe.getPriceMultiplier(), 0F);
        return recipe;
    }

    private static final class OfferRoll extends Random {
        private final int totalWeight, ticket;
        private final float[] providerDraws;
        private int ints, floats;

        OfferRoll(int totalWeight, int ticket, float... providerDraws) {
            this.totalWeight = totalWeight;
            this.ticket = ticket;
            this.providerDraws = providerDraws;
        }

        @Override public int nextInt(int bound) {
            if (ints++ == 0) {
                assertEquals("one entry in the rank pool", 1, bound);
                return 0;
            }
            assertEquals("no extra weighted draws", 2, ints);
            assertTrue("legacy recipes do not sample a discount", totalWeight > 0);
            assertEquals("weighted draw bound", totalWeight, bound);
            return ticket;
        }

        @Override public float nextFloat() {
            assertEquals("weighted choice happens before its provider roll", 2, ints);
            assertTrue("unexpected provider float draw", floats < providerDraws.length);
            return providerDraws[floats++];
        }

        void assertExhausted() {
            assertEquals(totalWeight == 0 ? 1 : 2, ints);
            assertEquals(providerDraws.length, floats);
        }
    }
}
