package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.LegacyJarColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBanner;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.BannerPattern;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Resolves item identities and converts the bundled result components to 1.12 stacks. */
final class LegacyTradeOffers {
    static final ResourceLocation CURRENCY = new ResourceLocation("resourcefulbees", "gold_rose_bush");
    private static final String JAR_BEE = "resourcefulbees:jar_bee";
    private static final String BANNER_PATTERNS = "minecraft:banner_patterns";
    private static final String CUSTOM_NAME = "minecraft:custom_name";

    private final BeekeeperTradeTable table;
    private final Map<BeekeeperTradeTable.Trade, ResolvedTrade> resolved = new HashMap<>();

    private LegacyTradeOffers(BeekeeperTradeTable table) {
        this.table = table;
    }

    static LegacyTradeOffers bind(BeekeeperTradeTable table, Function<ResourceLocation, Item> items,
                                  Predicate<ResourceLocation> beeExists, BiConsumer<String, String> onUnavailable) {
        LegacyTradeOffers offers = new LegacyTradeOffers(table);
        for (int rank = 1; rank <= BeekeeperTradeTable.LEVELS; rank++) {
            for (BeekeeperTradeTable.Trade trade : table.level(rank).trades) {
                try {
                    ItemStack wants = template(trade.wants, items, beeExists);
                    ItemStack additional = trade.additional == null ? ItemStack.EMPTY : template(trade.additional, items, beeExists);
                    ItemStack gives = template(trade.gives, items, beeExists);
                    offers.resolved.put(trade, new ResolvedTrade(wants, additional, gives));
                } catch (MissingContent e) {
                    onUnavailable.accept(trade.id, e.getMessage());
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("Cannot adapt beekeeper trade " + trade.id, e);
                }
            }
        }
        return offers;
    }

    List<MerchantRecipe> select(int level, Random random, boolean modernFfd) {
        return table.select(level, random, (trade, rng) -> offer(trade, rng, modernFfd));
    }

    MerchantRecipe offer(BeekeeperTradeTable.Trade trade, Random rng, boolean modernFfd) {
        ResolvedTrade spec = resolved.get(trade);
        if (spec == null) return null; // Keep drawing from this set, not a different trade level.
        ItemStack gives = sized(spec.gives, trade.resultCount(rng));
        if (gives.isEmpty()) return null;
        ItemStack wants = sized(spec.wants, trade.wants.count.roll(rng));
        if (wants.isEmpty()) return null;
        ItemStack additional = trade.additional == null ? ItemStack.EMPTY : sized(spec.additional, trade.additional.count.roll(rng));
        if (trade.additional != null && additional.isEmpty()) return null;
        MerchantRecipe recipe = new MerchantRecipe(wants, additional, gives, 0, Math.max(1, trade.uses.roll(rng)));
        if (!modernFfd) return recipe;

        // FFD 1.7.1 recognizes and persists these two fields, including multipliers above one.
        NBTTagCompound serialized = recipe.writeToTags();
        NBTTagCompound modern = new NBTTagCompound();
        modern.setInteger("experience", trade.xp.roll(rng));
        modern.setFloat("priceMultiplier", trade.rollDiscount(rng));
        serialized.setTag(FFDModernMerchantRecipe.DATA_TAG, modern);
        return new FFDModernMerchantRecipe(serialized);
    }

    /** Exact legacy IDs or the matching pinned FFD backports. No lookup by similarity or ore dictionary. */
    static ResourceLocation itemId(String id) {
        switch (id) {
            case "minecraft:grass_block": return new ResourceLocation("minecraft", "grass");
            case "minecraft:slime_block": return new ResourceLocation("minecraft", "slime");
            case "minecraft:black_banner": return new ResourceLocation("minecraft", "banner");
            case "minecraft:honeycomb":
            case "minecraft:honey_bottle":
            case "minecraft:honey_block":
            case "minecraft:beehive":
            case "minecraft:bee_nest":
            case "minecraft:crimson_hyphae":
            case "minecraft:warped_hyphae":
                return new ResourceLocation("farmers_future_delight", id.substring("minecraft:".length()));
            default: return new ResourceLocation(id);
        }
    }

    private static ItemStack template(BeekeeperTradeTable.Stack stack, Function<ResourceLocation, Item> items,
                                      Predicate<ResourceLocation> beeExists) {
        ResourceLocation id = itemId(stack.item);
        Item item = items.apply(id);
        if (item == null || item == Items.AIR) throw new MissingContent("missing item " + id + " for " + stack.item);
        boolean blackBanner = "minecraft:black_banner".equals(stack.item);
        if (stack.components == null) return new ItemStack(item, 1, blackBanner ? EnumDyeColor.BLACK.getDyeDamage() : 0);

        if (stack.components.has(JAR_BEE)) {
            BeekeeperTradeTable.fields(stack.components, JAR_BEE);
            JsonObject bee = stack.components.getAsJsonObject(JAR_BEE);
            BeekeeperTradeTable.fields(bee, "entity_type", "insertion_game_time", "display_name", "color");
            ResourceLocation type = new ResourceLocation(bee.get("entity_type").getAsString());
            JsonObject name = bee.getAsJsonObject("display_name");
            BeekeeperTradeTable.fields(name, "translate");
            String translation = name.get("translate").getAsString();
            if (!(item instanceof ItemBeeJar) || bee.get("insertion_game_time").getAsLong() != 0
                    || !(translation.equals("entity_type." + type.getResourceDomain() + "." + type.getResourcePath())
                    || translation.equals("entity_type.resourcefulbees." + type.getResourcePath()))) {
                throw new IllegalArgumentException("Unsupported bee jar payload");
            }
            if (!beeExists.test(type)) throw new MissingContent("missing bee entity " + type);
            return ((ItemBeeJar) item).displayJar(type, LegacyJarColor.decodeRequired(bee.get("color")));
        }

        if (!blackBanner || item != Items.BANNER) throw new IllegalArgumentException("Unsupported result components for " + stack.item);
        return queenBanner(stack.components);
    }

    private static ItemStack queenBanner(JsonObject components) {
        BeekeeperTradeTable.fields(components, BANNER_PATTERNS, CUSTOM_NAME);
        NBTTagList patterns = new NBTTagList();
        for (JsonElement value : components.getAsJsonArray(BANNER_PATTERNS)) {
            JsonObject pattern = value.getAsJsonObject();
            BeekeeperTradeTable.fields(pattern, "pattern", "color");
            String id = pattern.get("pattern").getAsString();
            if (!id.startsWith("minecraft:")) throw new IllegalArgumentException("Unknown banner pattern " + id);
            String key = id.substring("minecraft:".length());
            BannerPattern legacy = "rhombus".equals(key) ? BannerPattern.RHOMBUS_MIDDLE
                    : BannerPattern.valueOf(key.toUpperCase(Locale.ROOT));
            EnumDyeColor dye = EnumDyeColor.valueOf(pattern.get("color").getAsString().toUpperCase(Locale.ROOT));
            NBTTagCompound layer = new NBTTagCompound();
            layer.setString("Pattern", legacy.getHashname());
            layer.setInteger("Color", dye.getDyeDamage());
            patterns.appendTag(layer);
        }
        JsonObject name = components.getAsJsonObject(CUSTOM_NAME);
        BeekeeperTradeTable.fields(name, "translate", "color", "italic");
        String nameKey = name.get("translate").getAsString();
        if (!QueenBeeBannerTile.NAME_KEY.equals(nameKey)
                || !"gold".equals(name.get("color").getAsString()) || name.get("italic").getAsBoolean()) {
            throw new IllegalArgumentException("Unknown custom banner name");
        }
        // The item translation supplies the reset and gold formatting when displayed.
        return ItemBanner.makeBanner(EnumDyeColor.BLACK, patterns).setTranslatableName(nameKey);
    }

    private static ItemStack sized(ItemStack template, int count) {
        if (count <= 0) return ItemStack.EMPTY;
        ItemStack stack = template.copy();
        // TradeCost and SetItemCountFunction cap to the stack limit on 26.3 too.
        stack.setCount(Math.min(count, stack.getMaxStackSize()));
        return stack;
    }

    private static final class MissingContent extends RuntimeException {
        private MissingContent(String message) { super(message); }
    }

    private static final class ResolvedTrade {
        final ItemStack wants, additional, gives;

        private ResolvedTrade(ItemStack wants, ItemStack additional, ItemStack gives) {
            this.wants = wants;
            this.additional = additional;
            this.gives = gives;
        }
    }
}
