package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBanner;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.translation.LanguageMap;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import static com.teamresourceful.resourcefulbees.trade.BeekeeperTradeTableTest.edge;
import static com.teamresourceful.resourcefulbees.trade.BeekeeperTradeTableTest.id;
import static org.junit.Assert.*;

public class LegacyTradeOffersTest {
    private static final String QUEEN_BANNER_NAME_KEY = "item.resourcefulbees.queen_bee_banner";
    private final BeekeeperTradeTable table = BeekeeperTradeTable.load();

    @BeforeClass
    public static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    public void onlyUsesExplicitOldVanillaAndPinnedFfdIdentities() throws Exception {
        assertEquals(new ResourceLocation("minecraft:grass"), LegacyTradeOffers.itemId("minecraft:grass_block"));
        assertEquals(new ResourceLocation("minecraft:slime"), LegacyTradeOffers.itemId("minecraft:slime_block"));
        assertEquals(new ResourceLocation("minecraft:banner"), LegacyTradeOffers.itemId("minecraft:black_banner"));
        assertEquals(new ResourceLocation("resourcefulbees:honey_bucket"), LegacyTradeOffers.itemId("resourcefulbees:honey_bucket"));
        for (String name : Arrays.asList("honeycomb", "honey_bottle", "honey_block", "beehive", "bee_nest", "crimson_hyphae", "warped_hyphae")) {
            assertEquals(new ResourceLocation("farmers_future_delight", name), LegacyTradeOffers.itemId("minecraft:" + name));
            // These are the item resources from the real, pinned artifact on the test classpath.
            try (InputStream item = FFDModernMerchantRecipe.class.getResourceAsStream("/assets/farmers_future_delight/models/item/" + name + ".json")) {
                assertNotNull(name, item);
            }
        }
    }

    @Test
    public void bindsEveryBundledEntryWithExactRegistryNamesSuppliedByTheFixture() {
        List<String> unavailable = new ArrayList<>();
        LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, unavailable);
        assertTrue(unavailable.toString(), unavailable.isEmpty());
        for (int rank = 1; rank <= BeekeeperTradeTable.LEVELS; rank++) {
            for (BeekeeperTradeTable.Trade trade : table.level(rank).trades) {
                MerchantRecipe recipe = offers.offer(trade, edge(true), false);
                assertNotNull(trade.id, recipe);
                assertEquals(trade.wants.count.max, recipe.getItemToBuy().getCount());
                assertEquals(trade.uses.max, recipe.getMaxTradeUses());
                assertEquals(trade.additional != null, recipe.hasSecondItemToBuy());
                if (trade.additional != null) assertEquals(trade.additional.count.max, recipe.getSecondItemToBuy().getCount());
                assertEquals(trade.id, 1, recipe.getItemToSell().getCount());
            }
        }
    }

    @Test
    public void doesNotReplaceMissingCurrencyTradeItemsOrBeeTypes() {
        Function<ResourceLocation, Item> fixture = items(new ItemBeeJar());
        List<String> unavailable = new ArrayList<>();
        LegacyTradeOffers noCurrency = bind(name -> name.equals(LegacyTradeOffers.CURRENCY) ? Items.AIR : fixture.apply(name),
                bee -> true, unavailable);
        assertEquals(119, unavailable.size());
        assertTrue(noCurrency.select(1, edge(false), false).isEmpty());
        unavailable.clear();
        LegacyTradeOffers partial = bind(name -> name.equals(new ResourceLocation("farmers_future_delight:beehive")) ? null : fixture.apply(name),
                bee -> !bee.equals(new ResourceLocation("resourcefulbees:coal_bee")), unavailable);
        assertEquals(Arrays.asList(id(4, "beehive"), id(5, "coal_bee")), unavailable);
        assertNull(partial.offer(trade(4, "beehive"), edge(false), false));
        assertNull(partial.offer(trade(5, "coal_bee"), edge(false), false));
        assertEquals(2, partial.select(4, edge(false), false).size());
    }

    @Test
    public void givesTypedBeeJarAndDoesNotMutateTheTemplate() {
        LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, new ArrayList<>());
        MerchantRecipe first = offers.offer(trade(5, "rgbee_bee"), edge(true), false);
        assertEquals(64, first.getItemToBuy().getCount());
        assertSame(Item.getByNameOrId("minecraft:clay"), first.getSecondItemToBuy().getItem());
        assertEquals(12, first.getSecondItemToBuy().getCount());
        ItemStack jar = first.getItemToSell();
        assertTrue(ItemBeeJar.isFilled(jar));
        assertFalse(ItemBeeJar.hasCapturedBee(jar));
        assertEquals("resourcefulbees:rgbee_bee", jar.getSubCompound("JarBee").getString("EntityType"));
        assertEquals((-10747741) & 0xFFFFFF, jar.getSubCompound("JarBee").getInteger("Color"));
        assertTrue(jar.getSubCompound("JarBee").getString("DisplayName").contains("entity.resourcefulbees.rgbee_bee.name"));
        jar.getSubCompound("JarBee").setString("EntityType", "bad");
        jar.setCount(0);
        assertEquals("resourcefulbees:rgbee_bee", offers.offer(trade(5, "rgbee_bee"), edge(false), false)
                .getItemToSell().getSubCompound("JarBee").getString("EntityType"));
        MerchantRecipe empty = offers.offer(trade(1, "bee_jar"), edge(true), false);
        assertEquals(1, empty.getItemToSell().getCount());
        assertFalse(ItemBeeJar.isFilled(empty.getItemToSell()));
    }

    @Test
    public void encodesBlackBannerCostAndSixLegacyPatternLayers() {
        LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, new ArrayList<>());
        MerchantRecipe queen = offers.offer(trade(5, "queen_bee_banner"), edge(false), false);
        assertEquals(1, queen.getMaxTradeUses());
        assertSame(Items.BANNER, queen.getSecondItemToBuy().getItem());
        assertEquals(EnumDyeColor.BLACK, ItemBanner.getBaseColor(queen.getSecondItemToBuy()));
        ItemStack result = queen.getItemToSell();
        assertSame(Items.BANNER, result.getItem());
        assertEquals(EnumDyeColor.BLACK, ItemBanner.getBaseColor(result));
        assertBannerTranslationKey(result);
        NBTTagList patterns = result.getSubCompound("BlockEntityTag").getTagList("Patterns", 10);
        String[] ids = {"mr", "drs", "dls", "bs", "tt", "cbo"};
        assertEquals(ids.length, patterns.tagCount());
        for (int i = 0; i < ids.length; i++) {
            NBTTagCompound pattern = patterns.getCompoundTagAt(i);
            assertEquals(ids[i], pattern.getString("Pattern"));
            assertEquals(i == 0 ? EnumDyeColor.LIGHT_BLUE.getDyeDamage() : EnumDyeColor.YELLOW.getDyeDamage(), pattern.getInteger("Color"));
        }
        MerchantRecipeList list = new MerchantRecipeList();
        list.add(queen);
        assertSame(queen, list.canRecipeBeUsed(queen.getItemToBuy(), ItemBanner.makeBanner(EnumDyeColor.BLACK, null), 0));
        assertNull(list.canRecipeBeUsed(queen.getItemToBuy(), ItemBanner.makeBanner(EnumDyeColor.WHITE, null), 0));
    }

    @Test
    public void resolvesStyledQueenBannerInThreeLocalesAndKeepsLiteralNames() throws IOException {
        LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, new ArrayList<>());
        MerchantRecipe offer = offers.offer(trade(5, "queen_bee_banner"), edge(false), false);
        ItemStack banner = offer.getItemToSell();
        assertBannerTranslationKey(banner);

        // These are the same name setters used by ContainerRepair. The rename is saved next to LocName.
        String anvilName = "My Apiary Banner";
        ItemStack renamed = new ItemStack(banner.copy().setStackDisplayName(anvilName).writeToNBT(new NBTTagCompound()));
        assertTrue(renamed.hasDisplayName());
        assertEquals(QUEEN_BANNER_NAME_KEY, renamed.getSubCompound("display").getString("LocName"));
        ItemStack cleared = renamed.copy();
        cleared.clearCustomName();
        assertBannerTranslationKey(cleared);

        // An old offer has only the baked literal name, including its old formatting codes.
        String resetGold = TextFormatting.RESET.toString() + TextFormatting.GOLD;
        String oldName = resetGold + "Queen Bee Banner";
        NBTTagCompound oldOffer = offer.writeToTags().copy();
        NBTTagCompound oldDisplay = oldOffer.getCompoundTag("sell").getCompoundTag("tag").getCompoundTag("display");
        oldDisplay.removeTag("LocName");
        oldDisplay.setString("Name", oldName);
        ItemStack oldBanner = new MerchantRecipe(oldOffer).getItemToSell();
        assertTrue(oldBanner.hasDisplayName());
        assertFalse(oldBanner.getSubCompound("display").hasKey("LocName"));

        Map<String, String> names = new LinkedHashMap<>();
        names.put("en_us", "Queen Bee Banner");
        names.put("zh_cn", "\u8702\u540e\u65d7\u5e1c");
        names.put("ru_ru", "\u0411\u0430\u043d\u043d\u0435\u0440 \u043a\u043e\u0440\u043e\u043b\u0435\u0432\u044b"
                + " \u043f\u0447\u0435\u043b");
        // Use the client reload API, but restore the active translations for the rest of JUnit.
        LanguageMap active = ReflectionHelper.getPrivateValue(LanguageMap.class, null, "instance", null);
        Map<String, String> translations = ReflectionHelper.getPrivateValue(LanguageMap.class, active, "languageList", null);
        Map<String, String> previous = new HashMap<>(translations);
        try {
            for (Map.Entry<String, String> name : names.entrySet()) {
                String locale = name.getKey();
                LanguageMap.replaceWith(loadBannerLanguage(locale));
                String expected = resetGold + name.getValue();
                assertEquals(locale, expected, banner.getDisplayName());
                assertEquals(locale, anvilName, renamed.getDisplayName());
                assertEquals(locale, expected, cleared.getDisplayName());
                assertEquals(locale, oldName, oldBanner.getDisplayName());
            }
        } finally {
            LanguageMap.replaceWith(previous);
        }
    }

    @Test
    public void preservesQueenBannerNameInVanillaRecipeNbtAndTradePackets() throws IOException {
        LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, new ArrayList<>());
        MerchantRecipe offer = offers.offer(trade(5, "queen_bee_banner"), edge(false), false);
        MerchantRecipe restored = new MerchantRecipe(offer.writeToTags().copy());
        assertBannerTranslationKey(restored.getItemToSell());
        assertTrue(ItemStack.areItemStacksEqual(offer.getItemToSell(), restored.getItemToSell()));

        MerchantRecipeList recipes = new MerchantRecipeList();
        recipes.add(restored);
        PacketBuffer packet = new PacketBuffer(Unpooled.buffer());
        try {
            recipes.writeToBuf(packet);
            MerchantRecipe clientOffer = MerchantRecipeList.readFromBuf(packet).get(0);
            assertBannerTranslationKey(clientOffer.getItemToSell());
            assertTrue(ItemStack.areItemStacksEqual(offer.getItemToSell(), clientOffer.getItemToSell()));
        } finally {
            packet.release();
        }
    }

    @Test
    public void ffdRecipeRoundTripsXpPriceAndUsesAgainstPinnedClass() {
        LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, new ArrayList<>());
        // Use a banner so all input/output items in the round trip have a real vanilla registry entry.
        FFDModernMerchantRecipe banner = (FFDModernMerchantRecipe) offers.offer(trade(5, "queen_bee_banner"), edge(false), true);
        assertEquals(3, banner.getVillagerExperience());
        assertEquals(0.2F, banner.getPriceMultiplier(), 0);
        banner.incrementToolUses();
        FFDModernMerchantRecipe restored = new FFDModernMerchantRecipe(banner.writeToTags().copy());
        assertBannerTranslationKey(banner.getItemToSell());
        assertBannerTranslationKey(restored.getItemToSell());
        assertEquals(32, restored.getBaseCost().getCount());
        assertEquals(1, restored.getToolUses());
        assertEquals(1, restored.getMaxTradeUses());
        assertEquals(3, restored.getVillagerExperience());
        assertEquals(0.2F, restored.getPriceMultiplier(), 0);
        assertTrue(ItemStack.areItemStacksEqual(banner.getItemToSell(), restored.getItemToSell()));
    }

    @Test
    public void careerAppendsLaterRanksWithoutRerollingExistingOffers() {
        boolean previous = FFDConfig.modernVillagerSystem;
        FFDConfig.modernVillagerSystem = false;
        try {
            LegacyTradeOffers offers = bind(items(new ItemBeeJar()), bee -> true, new ArrayList<>());
            BeekeeperProfession.Career career = (BeekeeperProfession.Career) BeekeeperProfession.create(offers).getCareer(0);
            assertEquals("beekeeper", career.getName());
            MerchantRecipeList recipes = new MerchantRecipeList();
            career.getTrades(0).get(0).addMerchantRecipe(null, recipes, edge(false));
            assertEquals(2, recipes.size());
            MerchantRecipe first = recipes.get(0);
            first.incrementToolUses();
            FfdBeekeeperProgression.appendRanks(career, 1, FfdBeekeeperProgression.unlockedRank(10), recipes, edge(false));
            assertEquals(4, recipes.size());
            FfdBeekeeperProgression.appendRanks(career, 2, FfdBeekeeperProgression.unlockedRank(249), recipes, edge(false));
            assertEquals(8, recipes.size());
            FfdBeekeeperProgression.appendRanks(career, 4, FfdBeekeeperProgression.unlockedRank(250), recipes, edge(false));
            assertEquals(10, recipes.size());
            FfdBeekeeperProgression.appendRanks(career, 5, FfdBeekeeperProgression.unlockedRank(1000), recipes, edge(true));
            assertEquals(10, recipes.size());
            assertSame(first, recipes.get(0));
            assertEquals(1, first.getToolUses());
            assertNull(career.getTrades(5));
        } finally {
            FFDConfig.modernVillagerSystem = previous;
        }
    }

    @Test
    public void unlocksAtTheSourceXpThresholds() {
        int[] xp = {10, 70, 150, 250};
        for (int i = 0; i < xp.length; i++) {
            assertEquals(i + 1, FfdBeekeeperProgression.unlockedRank(xp[i] - 1));
            assertEquals(i + 2, FfdBeekeeperProgression.unlockedRank(xp[i]));
        }
    }

    @Test
    public void forgeHasTheLegacyCareerTranslation() throws Exception {
        Map<String, String> lang = new HashMap<>();
        try (InputStream stream = getClass().getResourceAsStream("/assets/resourcefulbees/lang/en_us.lang")) {
            assertNotNull(stream);
            FMLCommonHandler.instance().loadLanguage(lang, stream);
        }
        assertEquals("Beekeeper", lang.get("entity.Villager.beekeeper"));
    }

    private static void assertBannerTranslationKey(ItemStack stack) {
        NBTTagCompound display = stack.getSubCompound("display");
        assertNotNull(display);
        assertEquals(QUEEN_BANNER_NAME_KEY, display.getString("LocName"));
        assertFalse(display.hasKey("Name"));
        assertFalse(stack.hasDisplayName());
    }

    private static Map<String, String> loadBannerLanguage(String locale) throws IOException {
        String path = "/assets/resourcefulbees/lang/" + locale + ".lang";
        try (InputStream stream = LegacyTradeOffersTest.class.getResourceAsStream(path)) {
            assertNotNull(path, stream);
            return LanguageMap.parseLangFile(stream);
        }
    }

    private BeekeeperTradeTable.Trade trade(int rank, String path) {
        return table.level(rank).trades.stream().filter(t -> t.id.equals(id(rank, path))).findFirst().get();
    }

    private LegacyTradeOffers bind(Function<ResourceLocation, Item> lookup, Predicate<ResourceLocation> bees, List<String> unavailable) {
        return LegacyTradeOffers.bind(table, lookup, bees, (id, reason) -> unavailable.add(id));
    }

    private static Function<ResourceLocation, Item> items(ItemBeeJar jar) {
        // The app is not launched for JUnit. Use stand-in item instances only here for non-vanilla keys.
        return name -> {
            if (name.equals(new ResourceLocation("resourcefulbees:bee_jar"))) return jar;
            if ("minecraft".equals(name.getResourceDomain())) return Item.REGISTRY.getObject(name);
            return Items.APPLE;
        };
    }
}
