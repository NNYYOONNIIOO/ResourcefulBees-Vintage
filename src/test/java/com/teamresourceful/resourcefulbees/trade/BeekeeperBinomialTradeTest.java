package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonArray;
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

public class BeekeeperBinomialTradeTest {
    private static final String ID = "r84:wheat_for_carrots";
    private static final String OFFER = "data/r84/villager_trade/wheat_for_carrots.json";

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void rollsOneBinomialBatchPerNewFfdOfferAndSavesTheResult() throws IOException {
        assertFreshAndSavedOffers(bind(fixture()));
    }

    @Test
    public void acceptsAnExplicitConstantTrialCount() throws IOException {
        JsonObject trade = fixture();
        binomial(trade).add("n", constant(4));
        assertFreshAndSavedOffers(bind(trade));
    }

    @Test
    public void acceptsAnExplicitConstantProbability() throws IOException {
        JsonObject trade = fixture();
        binomial(trade).add("p", constant(0.5));
        assertFreshAndSavedOffers(bind(trade));
    }

    @Test
    public void explicitConstantsTogetherStillSaveTheRolledOffer() throws IOException {
        JsonObject trade = fixture();
        JsonObject count = binomial(trade);
        count.add("n", constant(4));
        count.add("p", constant(0.5));
        assertFreshAndSavedOffers(bind(trade));
    }

    private static JsonObject binomial(JsonObject trade) {
        return trade.getAsJsonObject("given_item_modifier").getAsJsonObject("count");
    }

    private static JsonObject constant(Number value) {
        JsonObject provider = new JsonObject();
        provider.addProperty("type", "minecraft:constant");
        provider.addProperty("value", value);
        return provider;
    }

    private static void assertFreshAndSavedOffers(LegacyTradeOffers offers) {
        FFDModernMerchantRecipe first = select(offers, 0F, 0.49F, 0.5F, 0.99F);
        assertEquals(3, first.getItemToSell().getCount()); // The base carrot plus exactly two draws below p.
        first.incrementToolUses();
        NBTTagCompound saved = first.writeToTags();

        assertEquals(5, select(offers, 0F, 0F, 0F, 0F).getItemToSell().getCount());
        assertEquals(1, select(offers, 0.5F, 0.6F, 0.7F, 0.8F).getItemToSell().getCount());
        assertEquals(saved, first.writeToTags());
        FFDModernMerchantRecipe restored = new FFDModernMerchantRecipe(saved);
        assertEquals(3, restored.getItemToSell().getCount());
        assertEquals(1, restored.getToolUses());
        assertEquals(saved, restored.writeToTags());
    }

    @Test
    public void samplesEvenCertainTrialsAndAppliesTheNextModifierInOrder() throws IOException {
        JsonObject trade = fixture();
        JsonObject binomial = trade.getAsJsonObject("given_item_modifier");
        binomial.remove("add");
        binomial.getAsJsonObject("count").addProperty("n", 2);
        binomial.getAsJsonObject("count").addProperty("p", 1);
        JsonArray sequence = new JsonArray();
        sequence.add(binomial);
        sequence.add(new JsonParser().parse("{\"type\":\"minecraft:set_count\",\"count\":2,\"add\":true}"));
        trade.add("given_item_modifier", sequence);
        assertEquals(4, select(bind(trade), 0F, 0.99F).getItemToSell().getCount());
    }

    @Test
    public void emptyBinomialResultDoesNotCreateAnFfdRecipe() throws IOException {
        JsonObject trade = fixture();
        JsonObject modifier = trade.getAsJsonObject("given_item_modifier");
        modifier.remove("add");
        JsonObject count = modifier.getAsJsonObject("count");
        count.addProperty("p", 0);
        ScriptedRoll impossible = new ScriptedRoll(0F, 0.1F, 0.2F, 0.9F);
        assertTrue(bind(trade).select(1, impossible, true).isEmpty());
        impossible.assertExhausted();

        count.addProperty("n", 0);
        ScriptedRoll noTrials = new ScriptedRoll();
        assertTrue(bind(trade).select(1, noTrials, true).isEmpty());
        noTrials.assertExhausted();
    }

    @Test
    public void rejectsUnboundedOrContextualInputsWithTheOfferSource() throws IOException {
        for (String args : new String[]{"\"n\":65,\"p\":0.5", "\"n\":-1,\"p\":0.5", "\"n\":2.5,\"p\":0.5",
                "\"n\":4,\"p\":1.1", "\"n\":4,\"p\":-0.1", "\"n\":4,\"p\":1e400", "\"n\":4,\"p\":\"0.5\"",
                "\"n\":4", "\"n\":\"r84:trials\",\"p\":0.5",
                "\"n\":{\"type\":\"minecraft:constant\",\"value\":65},\"p\":0.5",
                "\"n\":{\"type\":\"minecraft:constant\",\"value\":2.5},\"p\":0.5",
                "\"n\":{\"type\":\"minecraft:constant\",\"value\":{\"type\":\"minecraft:constant\",\"value\":4}},\"p\":0.5",
                "\"n\":4,\"p\":{\"type\":\"minecraft:uniform\",\"min\":0.25,\"max\":0.75}",
                "\"n\":4,\"p\":{\"type\":\"minecraft:constant\",\"value\":1.1}",
                "\"n\":4,\"p\":{\"type\":\"minecraft:constant\"}",
                "\"n\":4,\"p\":{\"type\":\"minecraft:constant\",\"value\":0.5,\"extra\":0}"}) {
            JsonObject trade = fixture();
            trade.getAsJsonObject("given_item_modifier").add("count",
                    new JsonParser().parse("{\"type\":\"minecraft:binomial\"," + args + "}"));
            assertRejected(trade);
        }
        JsonObject trade = fixture();
        JsonObject modifier = trade.getAsJsonObject("given_item_modifier");
        trade.getAsJsonObject("wants").add("count", modifier.get("count"));
        trade.remove("given_item_modifier");
        assertRejected(trade);
    }

    private void assertRejected(JsonObject trade) throws IOException {
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> bind(trade));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains("Invalid beekeeper trade " + ID));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains("wheat_for_carrots.json"));
    }

    private LegacyTradeOffers bind(JsonObject trade) throws IOException {
        Path packs = temp.newFolder().toPath();
        Path pack = packs.resolve("r84-farm");
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":3,\"description\":\"R84 crop test\"}}");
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

    private static JsonObject fixture() throws IOException {
        try (InputStreamReader input = new InputStreamReader(BeekeeperBinomialTradeTest.class.getResourceAsStream(
                "/beekeeper/r84-wheat-for-carrots.json"), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(input).getAsJsonObject();
        }
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(StandardCharsets.UTF_8));
    }

    private static FFDModernMerchantRecipe select(LegacyTradeOffers offers, float... draws) {
        ScriptedRoll roll = new ScriptedRoll(draws);
        List<MerchantRecipe> recipes = offers.select(1, roll, true);
        roll.assertExhausted();
        assertEquals(1, recipes.size());
        assertTrue(recipes.get(0) instanceof FFDModernMerchantRecipe);
        FFDModernMerchantRecipe recipe = (FFDModernMerchantRecipe) recipes.get(0);
        assertSame(Items.WHEAT, recipe.getItemToBuy().getItem());
        assertEquals(2, recipe.getItemToBuy().getCount());
        assertSame(Items.POTATO, recipe.getSecondItemToBuy().getItem());
        assertEquals(1, recipe.getSecondItemToBuy().getCount());
        assertSame(Items.CARROT, recipe.getItemToSell().getItem());
        assertEquals(8, recipe.getMaxTradeUses());
        assertEquals(3, recipe.getVillagerExperience());
        assertEquals(0.05F, recipe.getPriceMultiplier(), 0);
        return recipe;
    }

    private static final class ScriptedRoll extends Random {
        private final float[] draws;
        private int index;
        private int selections;

        ScriptedRoll(float... draws) { this.draws = draws; }

        @Override public float nextFloat() {
            assertTrue("unexpected float draw", index < draws.length);
            return draws[index++];
        }

        @Override public int nextInt(int bound) {
            assertEquals(1, bound);
            assertEquals("only one pool draw", 0, selections++);
            return 0;
        }

        void assertExhausted() {
            assertEquals(1, selections);
            assertEquals(draws.length, index);
        }
    }
}
