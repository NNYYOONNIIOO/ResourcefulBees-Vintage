package com.teamresourceful.resourcefulbees.smoke.hivebreak;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.storage.loot.LootContext;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.conditions.LootCondition;
import net.minecraft.world.storage.loot.functions.EnchantRandomly;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry;
import xy177.farmersfuturedelight.common.registry.FFDModernVillagerTrades;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.stream.Collectors;

final class HiveBreakPoolChecks {
    private static final int DRAWS = 1024;
    private static final int MODERN_DRAWS = 256;
    private final List<String> matrix = new ArrayList<>();
    private final EntityPlayerMP player;
    private final Enchantment hiveBreak;
    private final Enchantment swiftSneak = ForgeRegistries.ENCHANTMENTS.getValue(
            new ResourceLocation("farmers_future_delight", "swift_sneak"));
    private final LootContext context;
    private final boolean legacy = Boolean.getBoolean("rb.hiveBreakLegacyPools");
    private final Consumer<String> log;

    HiveBreakPoolChecks(EntityPlayerMP player, Enchantment hiveBreak, Consumer<String> log) {
        this.player = player;
        this.hiveBreak = hiveBreak;
        this.log = log;
        this.context = new LootContext.Builder(player.getServerWorld()).build();
    }

    void run(Path profile) throws IOException, ReflectiveOperationException {
        require(swiftSneak != null, "missing FFD Swift Sneak control");
        directLoot("implicit-book", Items.BOOK, false, true);
        directLoot("implicit-pickaxe", Items.DIAMOND_PICKAXE, false, true);
        directLoot("implicit-sword", Items.DIAMOND_SWORD, false, false);
        directLoot("explicit-hive-break", Items.BOOK, true, true);
        ItemStack stick = new ItemStack(Items.STICK);
        Random noChoices = new Random(41L);
        require(new EnchantRandomly(new LootCondition[0], Collections.emptyList()).apply(stick, noChoices, context) == stick
                && noChoices.nextLong() == new Random(41L).nextLong(), "empty loot candidates consumed RNG or replaced input");
        loadedLoot("dungeon", "minecraft:chests/simple_dungeon", false);
        loadedLoot("ancient-city", "farmers_future_delight:chests/ancient_city", true);
        checkTrades();
        Files.write(profile.resolve("hive-break-pools.tsv"), matrix, StandardCharsets.UTF_8);
        log.accept("PASS RB112 HIVE BREAK POOLS " + (legacy ? "BASELINE" : "FIXED"));
    }

    private void directLoot(String name, Item item, boolean explicit, boolean previouslyEligible) {
        EnchantRandomly roll = new EnchantRandomly(new LootCondition[0], explicit
                ? Collections.singletonList(hiveBreak) : Collections.emptyList());
        int hits = 0;
        for (int i = 0; i < DRAWS; i++) {
            long seed = i * 31L;
            Random random = new Random(seed);
            ItemStack stack = roll.apply(new ItemStack(item), random, context);
            Map<Enchantment, Integer> enchants = EnchantmentHelper.getEnchantments(stack);
            require(enchants.size() == 1 && !enchants.containsKey(swiftSneak), name + " wrong enchantment");
            require(stack.getItem() == (item == Items.BOOK ? Items.ENCHANTED_BOOK : item), name + " wrong item");
            Enchantment selected = enchants.keySet().iterator().next();
            require(item == Items.BOOK || selected.canApply(stack), name + " incompatible enchantment");
            int level = enchants.get(selected);
            require(level >= selected.getMinLevel() && level <= selected.getMaxLevel(), name + " bad level");
            boolean hit = selected == hiveBreak;
            if (hit) hits++;
            row(name, seed, hit, random, stack.writeToNBT(new NBTTagCompound()));
        }
        require(explicit ? hits == DRAWS : (legacy && previouslyEligible ? hits > 0 : hits == 0), name + " unexpected Hive Break hits: " + hits);
        log.accept(name + " draws=" + DRAWS + " Hive Break=" + hits);
    }

    private void loadedLoot(String name, String id, boolean explicitSwiftSneak) {
        LootTable table = player.getServerWorld().getLootTableManager().getLootTableFromLocation(new ResourceLocation(id));
        require(table != LootTable.EMPTY_LOOT_TABLE, "missing loaded loot table " + id);
        int hits = 0, books = 0, swift = 0;
        for (int i = 0; i < DRAWS; i++) {
            long seed = i * 31L;
            Random random = new Random(seed);
            List<ItemStack> stacks = table.generateLootForPools(random, context);
            boolean hit = stacks.stream().anyMatch(stack -> has(stack, hiveBreak));
            if (hit) hits++;
            books += stacks.stream().filter(stack -> stack.getItem() == Items.ENCHANTED_BOOK).count();
            swift += stacks.stream().filter(stack -> has(stack, swiftSneak)).count();
            row(name, seed, hit, random, stacks.stream().map(stack -> stack.writeToNBT(new NBTTagCompound())).collect(Collectors.toList()));
        }
        require(books > 0 && (explicitSwiftSneak ? swift > 0 : swift == 0), name + " expected book/explicit Swift Sneak control missing");
        require(legacy ? hits > 0 : hits == 0, name + " unexpected Hive Break hits: " + hits);
        log.accept(id + " seeds=" + DRAWS + " books=" + books + " Swift Sneak=" + swift + " Hive Break=" + hits);
    }

    private void checkTrades() throws ReflectiveOperationException {
        VillagerRegistry.VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(new ResourceLocation("minecraft", "librarian"));
        require(profession != null && "librarian".equals(profession.getCareer(0).getName()), "missing registered librarian career");
        EntityVillager villager = librarian(profession);
        EntityVillager.ITradeList offer = profession.getCareer(0).getTrades(0).stream()
                .filter(entry -> entry instanceof EntityVillager.ListEnchantedBookForEmeralds).findFirst()
                .orElseThrow(() -> new AssertionError("missing registered legacy book offer"));
        int hits = 0, treasure = 0, capped = 0;
        for (int i = 0; i < DRAWS; i++) {
            long seed = i * 31L;
            TracedRandom random = new TracedRandom(seed);
            MerchantRecipeList recipes = new MerchantRecipeList();
            offer.addMerchantRecipe(villager, recipes, random);
            require(recipes.size() == 1, "wrong legacy offer count");
            MerchantRecipe recipe = recipes.get(0);
            Map<Enchantment, Integer> enchants = EnchantmentHelper.getEnchantments(recipe.getItemToSell());
            require(recipe.getItemToSell().getItem() == Items.ENCHANTED_BOOK && recipe.getItemToBuy().getItem() == Items.BOOK
                    && recipe.getItemToBuy().getCount() == 1 && recipe.getSecondItemToBuy().getItem() == Items.EMERALD
                    && enchants.size() == 1 && !enchants.containsKey(swiftSneak), "wrong legacy offer contents");
            Enchantment selected = enchants.keySet().iterator().next();
            int level = enchants.get(selected);
            require(level >= selected.getMinLevel() && level <= selected.getMaxLevel()
                    && random.bound == 5 + 10 * level, "wrong legacy book level or price draw");
            int price = 2 + random.roll + 3 * level;
            if (selected.isTreasureEnchantment()) {
                treasure++;
                price *= 2;
            }
            if (price > 64) capped++;
            require(recipe.getSecondItemToBuy().getCount() == Math.min(price, 64), "wrong legacy emerald price");
            boolean hit = selected == hiveBreak;
            if (hit) hits++;
            row("legacy-librarian", seed, hit, random, recipe.writeToTags());
        }
        require((legacy ? hits > 0 : hits == 0) && treasure > 0 && capped > 0, "legacy librarian hit/treasure/cap coverage");
        log.accept("registered legacy librarian offers=" + DRAWS + " Hive Break=" + hits + " treasure=" + treasure + " capped=" + capped);

        int modernBooks = 0;
        for (int i = 0; i < MODERN_DRAWS; i++) {
            long seed = i * 31L;
            EntityVillager modern = librarian(profession);
            Random random = ((EntityLivingBase) modern).getRNG();
            random.setSeed(seed);
            require("librarian".equals(FFDModernVillagerTrades.getModernProfession(modern))
                    && FFDModernVillagerTrades.populate(modern), "FFD did not handle modern librarian");
            MerchantRecipeList recipes = modern.getRecipes(player);
            require(recipes != null && !recipes.isEmpty(), "missing FFD modern librarian offers");
            for (MerchantRecipe recipe : recipes) {
                ItemStack result = recipe.getItemToSell();
                if (result.getItem() == Items.ENCHANTED_BOOK) modernBooks++;
                require(!has(result, hiveBreak), "FFD's packaged modern librarian whitelist leaked Hive Break");
            }
            row("ffd-modern-librarian", seed, false, random, recipes.stream().map(MerchantRecipe::writeToTags).collect(Collectors.toList()));
        }
        log.accept("FFD modern librarian seeds=" + MODERN_DRAWS + " books=" + modernBooks + " Hive Break=0");
        modernBookModifier();
    }

    private void modernBookModifier() throws ReflectiveOperationException {
        // The default offer's zero initial emeralds are rejected before FFD adds the randomized price.
        // FFD exposes copies of its definitions: supply one initial emerald in a probe-only copy to exercise the whitelist.
        JsonObject group = FFDModernVillagerTrades.getDisplayGroups().get("librarian/level_1");
        require(group != null, "missing FFD modern librarian definition");
        JsonObject book = null;
        for (JsonElement element : group.getAsJsonArray("trades")) {
            JsonObject trade = element.getAsJsonObject();
            if ("minecraft:librarian/1/emerald_and_book_enchanted_book".equals(trade.get("id").getAsString())) {
                book = trade.getAsJsonObject("definition");
            }
        }
        require(book != null, "missing FFD modern book definition");
        Class<?> modifiers = Class.forName("xy177.farmersfuturedelight.common.registry.FFDTradeItemModifiers");
        Method create = modifiers.getDeclaredMethod("create", JsonObject.class, Random.class, boolean.class);
        create.setAccessible(true);
        JsonObject wants = book.getAsJsonObject("wants");
        require(wants.get("count").getAsInt() == 0 && create.invoke(null, book, new Random(31L), true) == null,
                "unexpected result from the original FFD zero-count book offer");
        wants.addProperty("count", 1);
        for (int i = 0; i < MODERN_DRAWS; i++) {
            long seed = i * 31L;
            Random random = new Random(seed);
            MerchantRecipe recipe = (MerchantRecipe) create.invoke(null, book, random, true);
            require(recipe != null && recipe.getItemToSell().getItem() == Items.ENCHANTED_BOOK
                    && EnchantmentHelper.getEnchantments(recipe.getItemToSell()).size() == 1
                    && !has(recipe.getItemToSell(), hiveBreak), "unexpected FFD modern book from the whitelist fixture");
            row("ffd-modern-book-fixture", seed, false, random, recipe.writeToTags());
        }
        log.accept("FFD modern book modifier (1-emerald fixture) offers=" + MODERN_DRAWS + " Hive Break=0");
    }

    private EntityVillager librarian(VillagerRegistry.VillagerProfession profession) {
        EntityVillager villager = new EntityVillager(player.getServerWorld());
        villager.setProfession(profession);
        // Select librarian (not cartographer) without adding an entity to the world or using its UI.
        ObfuscationReflectionHelper.setPrivateValue(EntityVillager.class, villager, 1, "field_175563_bv");
        return villager;
    }

    private boolean has(ItemStack stack, Enchantment enchantment) {
        return EnchantmentHelper.getEnchantments(stack).containsKey(enchantment);
    }

    private void row(String name, long seed, boolean hit, Random random, Object nbt) {
        matrix.add(name + "\t" + seed + "\t" + (hit ? 1 : 0) + "\t" + random.nextLong() + "\t" + nbt);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static final class TracedRandom extends Random {
        int bound, roll;
        TracedRandom(long seed) { super(seed); }
        @Override public int nextInt(int bound) {
            this.bound = bound;
            return roll = super.nextInt(bound);
        }
    }
}
