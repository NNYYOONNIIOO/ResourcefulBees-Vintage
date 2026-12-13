package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.CombVariation;
import com.teamresourceful.resourcefulbees.data.HoneycombDefinition;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.item.ItemHiveUpgrade;
import net.minecraft.block.Block;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.registries.IForgeRegistry;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class PortContent {
    public static final ResourceLocation COAL = id("coal");
    public static final ResourceLocation COAL_BEE = id("coal_bee");
    private static final Map<ResourceLocation, CombContent> COMBS = new LinkedHashMap<>();
    private static volatile Map<ResourceLocation, CombVariation> VARIATIONS = Collections.emptyMap();
    private static final Map<ResourceLocation, BlockResourcefulNest> NESTS = new LinkedHashMap<>();

    private static final Map<HiveTier, ItemHiveUpgrade> UPGRADES = new EnumMap<>(HiveTier.class);

    private PortContent() {}

    @SubscribeEvent
    public static void registerBlocks(RegistryEvent.Register<Block> event) {
        registerCombBlocks(ResourcefulBees.defaults(), event.getRegistry());
        for (NestMaterial material : NestMaterial.values()) {
            for (HiveTier tier : HiveTier.values()) {
                ResourceLocation id = id(material.registryPath(tier));
                BlockResourcefulNest nest = new BlockResourcefulNest(material, tier);
                nest.setRegistryName(id).setUnlocalizedName(translationPath(id));
                NESTS.put(id, nest);
                event.getRegistry().register(nest);
            }
        }
    }

    static void registerCombBlocks(BundledDefaults defaults, IForgeRegistry<Block> registry) {
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.HONEYCOMB)) {
            HoneycombDefinition comb = HoneycombDefinition.load(defaults, id);
            if (comb != null) COMBS.put(id, new CombContent(comb, registry));
        }
    }

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        COMBS.values().forEach(comb -> comb.registerItem(event.getRegistry()));
        SpecialBeeFoodContent.register(ResourcefulBees.defaults(), event.getRegistry());
        for (BlockResourcefulNest nest : NESTS.values()) {
            event.getRegistry().register(new ItemBlock(nest).setRegistryName(nest.getRegistryName()));
        }
        HiveTier[] tiers = HiveTier.values();
        for (int i = 1; i < tiers.length; i++) {
            HiveTier target = tiers[i];
            ResourceLocation id = id("t" + target.number() + "_nest_upgrade");
            ItemHiveUpgrade upgrade = new ItemHiveUpgrade(tiers[i - 1], target);
            upgrade.setRegistryName(id).setUnlocalizedName(translationPath(id));
            UPGRADES.put(target, upgrade);
            event.getRegistry().register(upgrade);
        }
    }

    public static ResourceLocation id(String path) {
        return new ResourceLocation(ResourcefulBees.MOD_ID, path);
    }

    public static String translationPath(ResourceLocation id) {
        return id.getResourceDomain() + "." + id.getResourcePath().replace('/', '.');
    }

    public static Collection<CombContent> combs() { return Collections.unmodifiableCollection(COMBS.values()); }
    public static Block coalCombBlock() { return COMBS.get(COAL).block(); }
    public static Item coalComb() { return COMBS.get(COAL).item(); }
    public static Collection<BlockResourcefulNest> nests() { return Collections.unmodifiableCollection(NESTS.values()); }
    public static BlockResourcefulNest nest(NestMaterial material, HiveTier tier) { return NESTS.get(id(material.registryPath(tier))); }
    public static Collection<ItemHiveUpgrade> upgrades() { return Collections.unmodifiableCollection(UPGRADES.values()); }
    public static ItemHiveUpgrade upgradeFor(HiveTier tier) { return UPGRADES.get(tier); }
    public static void loadCombVariations(BundledDefaults defaults) {
        Map<ResourceLocation, CombVariation> loaded = new LinkedHashMap<>();
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.HONEYCOMB)) {
            for (CombVariation variation : CombVariation.load(defaults, id)) loaded.put(variation.id(), variation);
        }
        VARIATIONS = Collections.unmodifiableMap(loaded);
    }

    public static boolean hasCombVariation(ResourceLocation id) { return VARIATIONS.containsKey(id); }

    public static ItemStack nestOutput(ResourceLocation id, HiveTier tier) {
        CombVariation variation = VARIATIONS.get(id);
        CombVariation.Output output = variation == null ? null : variation.hive(tier);
        return output == null ? ItemStack.EMPTY : output.create(PortContent::combOutputItem);
    }

    public static ItemStack apiaryOutput(ResourceLocation id, ApiaryTier tier) {
        CombVariation variation = VARIATIONS.get(id);
        return variation == null ? ItemStack.EMPTY : variation.apiary(tier).create(PortContent::combOutputItem);
    }

    /** Resolve the item in a comb variation or a hive recipe, including FFD's honey items. */
    public static ItemStack combOutputItem(ResourceLocation id) {
        if ("minecraft".equals(id.getResourceDomain())) {
            switch (id.getResourcePath()) {
                case "honeycomb": return ffdCombItem(id, () -> FFDItems.HONEYCOMB);
                case "honeycomb_block": return ffdCombItem(id, () -> FFDItems.HONEYCOMB_BLOCK);
                case "honey_bottle": return ffdCombItem(id, () -> FFDItems.HONEY_BOTTLE);
                case "honey_block": return ffdCombItem(id, () -> FFDItems.HONEY_BLOCK);
            }
        }
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    private static ItemStack ffdCombItem(ResourceLocation id, Supplier<Item> fallback) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, id.getResourcePath()));
        // In AUTO mode FFD may delegate this item to a compat provider instead of registering it.
        return item == null || item == Items.AIR ? FFDItems.effectiveStack(fallback.get()) : new ItemStack(item);
    }

    public static Item coalEgg() { return BeeContent.egg(COAL_BEE); }
    public static BeeDefinition coalBeeDefinition() { return BeeContent.definition(COAL_BEE); }
}
