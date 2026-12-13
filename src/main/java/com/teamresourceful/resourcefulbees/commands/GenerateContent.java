package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.HoneycombDefinition;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.CombContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Joins registered content with metadata (e.g. trade settings) retained by the startup catalog. */
final class GenerateContent {
    static final ResourceLocation BEE_JAR = PortContent.id("bee_jar");
    static final ResourceLocation GOLD_ROSE = PortContent.id("gold_rose_bush");
    static final ResourceLocation POLLEN = PortContent.id("pollen");

    final BundledDefaults defaults;
    final Map<ResourceLocation, BeeDefinition> bees = new LinkedHashMap<>();
    final Set<ResourceLocation> eggs, traits;
    final Collection<Comb> combs;
    final Collection<Honey> honeys;
    final boolean hasJar, hasGoldRose, hasPollen;

    GenerateContent(BundledDefaults defaults, Collection<BeeDefinition> bees, Set<ResourceLocation> eggs,
                    Collection<Comb> combs, Collection<Honey> honeys, boolean hasJar, boolean hasGoldRose, boolean hasPollen) {
        this(defaults, bees, eggs, combs, honeys, hasJar, hasGoldRose, hasPollen, defaults.ids(BundledDefaults.Kind.TRAIT));
    }

    private GenerateContent(BundledDefaults defaults, Collection<BeeDefinition> bees, Set<ResourceLocation> eggs,
                            Collection<Comb> combs, Collection<Honey> honeys, boolean hasJar, boolean hasGoldRose, boolean hasPollen,
                            Set<ResourceLocation> traits) {
        this.defaults = defaults;
        this.traits = traits;
        bees.forEach(bee -> this.bees.put(bee.id(), bee));
        this.eggs = eggs;
        this.combs = combs;
        this.honeys = honeys;
        this.hasJar = hasJar;
        this.hasGoldRose = hasGoldRose;
        this.hasPollen = hasPollen;
    }

    static GenerateContent fromGame() {
        BundledDefaults defaults = ResourcefulBees.defaults();
        List<BeeDefinition> bees = new ArrayList<>();
        Set<ResourceLocation> eggs = new LinkedHashSet<>();
        for (BeeDefinition bee : BeeContent.definitions()) {
            if (!ForgeRegistries.ENTITIES.containsKey(bee.id())) continue;
            bees.add(bee);
            ResourceLocation egg = itemId(BeeContent.egg(bee.id()));
            if (egg != null) eggs.add(egg);
        }
        return new GenerateContent(defaults, bees, eggs, registeredCombs(comb -> true, combTradeData(defaults)),
                registeredHoneys(honey -> true), registeredItem(BEE_JAR), registeredItem(GOLD_ROSE),
                registeredItem(POLLEN), BeeTraitRuntime.traitIds(false));
    }

    static List<Comb> registeredCombs(Predicate<CombContent> include, Map<ResourceLocation, JsonObject> tradeData) {
        List<Comb> combs = new ArrayList<>();
        for (CombContent comb : PortContent.combs()) {
            if (!include.test(comb)) continue;
            Block storage = comb.block();
            ResourceLocation block = blockId(storage);
            ResourceLocation blockItem = block == null ? null : itemId(Item.getItemFromBlock(storage));
            combs.add(new Comb(itemId(comb.item()), block, blockItem, tradeData.get(comb.definition().itemId())));
        }
        return combs;
    }

    static List<Honey> registeredHoneys(Predicate<HoneyContent.Variant> include) {
        List<Honey> honeys = new ArrayList<>();
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            if (!include.test(honey)) continue;
            Fluid fluid = honey.fluid();
            boolean hasFluid = fluid != null && FluidRegistry.getFluid(fluid.getName()) == fluid;
            honeys.add(new Honey(honey, itemId(honey.bottle()), itemId(honey.bucket()), itemId(honey.solidItem()), blockId(honey.liquid()), hasFluid));
        }
        return honeys;
    }

    static Map<ResourceLocation, JsonObject> combTradeData(BundledDefaults defaults) {
        Map<ResourceLocation, JsonObject> result = new LinkedHashMap<>();
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.HONEYCOMB)) {
            JsonObject raw = defaults.definition(BundledDefaults.Kind.HONEYCOMB, id).get();
            JsonObject trade = GenerateTradeJson.fromSection(raw.getAsJsonObject("honeycomb"));
            if (trade == null) continue;
            // As in 26.3 HoneycombRegistry, the file defines the tradable item;
            // variations only select hive/apiary outputs, which may be unrelated items.
            HoneycombDefinition definition = HoneycombDefinition.load(defaults, id);
            if (definition != null) result.put(definition.itemId(), trade);
        }
        return result;
    }

    @Nullable private static ResourceLocation blockId(@Nullable Block block) {
        if (block == null) return null;
        ResourceLocation id = block.getRegistryName();
        return id != null && ForgeRegistries.BLOCKS.getValue(id) == block ? id : null;
    }

    @Nullable private static ResourceLocation itemId(@Nullable Item item) {
        if (item == null) return null;
        ResourceLocation id = item.getRegistryName();
        return id != null && ForgeRegistries.ITEMS.getValue(id) == item && !"minecraft:air".equals(id.toString()) ? id : null;
    }

    private static boolean registeredItem(ResourceLocation id) { return ForgeRegistries.ITEMS.containsKey(id); }

    static final class Comb {
        @Nullable final ResourceLocation item, block, blockItem;
        @Nullable final JsonObject trade;

        Comb(@Nullable ResourceLocation item, @Nullable ResourceLocation block, @Nullable ResourceLocation blockItem, @Nullable JsonObject trade) {
            this.item = item;
            this.block = block;
            this.blockItem = blockItem;
            this.trade = trade;
        }
    }

    static final class Honey {
        // Null type denotes the built-in honey fluid, not a HoneyRegistry entry in 26.3.
        @Nullable final ResourceLocation type, bottle, bucket, blockItem, liquid, source, fluidType;

        Honey(HoneyContent.Variant variant, @Nullable ResourceLocation bottle, @Nullable ResourceLocation bucket,
              @Nullable ResourceLocation blockItem, @Nullable ResourceLocation liquid, boolean hasFluid) {
            // A single Forge fluid represents both levels; use the source alias understood by HoneyContent.fromUpstream.
            this(variant.definition == null ? null : variant.definition.id(), bottle, bucket, blockItem, liquid,
                    hasFluid ? variant.id("_fluid_source") : null, hasFluid ? variant.stem : null);
        }

        Honey(@Nullable ResourceLocation type, @Nullable ResourceLocation bottle, @Nullable ResourceLocation bucket,
              @Nullable ResourceLocation blockItem, @Nullable ResourceLocation liquid, @Nullable ResourceLocation source,
              @Nullable ResourceLocation fluidType) {
            this.type = type;
            this.bottle = bottle;
            this.bucket = bucket;
            this.blockItem = blockItem;
            this.liquid = liquid;
            this.source = source;
            this.fluidType = fluidType;
        }
    }
}
