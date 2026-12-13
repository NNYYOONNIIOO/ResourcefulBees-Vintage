package com.teamresourceful.resourcefulbees.hive;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.entity.EntityList;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** The recipe portion of tiered hive and apiary nectar delivery. */
public final class HiveRecipes {
    private static final String DIRECTORY = "hive";
    private static final String TYPE = "resourcefulbees:hive";
    private static final String[] DEFAULTS = {"vanilla_hive_output"};
    private static final ResourceLocation HONEYCOMB = new ResourceLocation("minecraft", "honeycomb");
    private static final ResourceLocation HONEYCOMB_BLOCK = new ResourceLocation("minecraft", "honeycomb_block");
    private static volatile Prepared live = new Prepared(Collections.emptyMap());

    private HiveRecipes() {}

    /** Prepare from all winning IDs relative to data/&lt;namespace&gt;/recipe/, without touching the live recipe pool. */
    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources) throws IOException {
        return prepare(resources, Collections.emptyMap());
    }

    /** As above, with optional already-resolved entity-type tags for the bees holder set. No tag scanning here. */
    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources,
                                   Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags) throws IOException {
        return prepare(resources, entityTags, LegacyRecipeOrder.FILE_ORDER);
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources,
                                   Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags,
                                   Comparator<ResourceLocation> order) throws IOException {
        return prepare(resources, entityTags, order, LegacyRecipeConditions.Context.withoutTags());
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources,
                                   Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags,
                                   Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        Objects.requireNonNull(entityTags, "entityTags");
        Map<ResourceLocation, HiveRecipeData> recipes = new TreeMap<>(order);
        recipes.putAll(MachineRecipeData.read(DIRECTORY, TYPE, DEFAULTS, resources, Collections.emptyMap(), LegacyRecipeOrder.FILE_ORDER,
                conditions, data -> HiveRecipeData.read(data, entityTags)));
        // 26.3's bottom in-memory pack generates a hive recipe from each loaded bee's comb variation.
        // Reuse the port's equivalent outputs at those IDs, without building/scanning another resource pack.
        BeeContent.forEachType((bee, discriminator, entityClass) -> {
            ResourceLocation id = PortContent.id(DIRECTORY + "/" + bee.getResourcePath() + "_hive_output");
            if (resources.containsKey(id) || recipes.containsKey(id)) return;
            BeeContent.definition(bee).honeycomb().ifPresent(variation -> {
                HiveRecipeData rule = HiveRecipeData.fromVariation(bee, variation);
                if (rule != null) recipes.put(id, rule);
            });
        });
        return new Prepared(recipes);
    }

    /** Server-side snapshot replacement only; no I/O or tile state changes. */
    public static void publish(Prepared prepared) { live = Objects.requireNonNull(prepared, "prepared"); }

    public static Prepared current() { return live; }

    public static ItemStack hiveOutput(HiveTier tier, EntityBee bee) {
        HiveRecipeData recipe = live.first.get(EntityList.getKey(bee));
        if (recipe != null) return recipe.hiveOutput(tier);
        if (bee instanceof EntityResourcefulBee) {
            return ((EntityResourcefulBee) bee).definition().honeycomb()
                    .map(variation -> PortContent.nestOutput(variation, tier)).orElse(ItemStack.EMPTY);
        }
        return PortContent.combOutputItem(HONEYCOMB);
    }

    public static ItemStack apiaryOutput(ApiaryTier tier, EntityBee bee) {
        HiveRecipeData recipe = live.first.get(EntityList.getKey(bee));
        if (recipe != null) return recipe.apiaryOutput(tier);
        if (bee instanceof EntityResourcefulBee) {
            return ((EntityResourcefulBee) bee).definition().honeycomb()
                    .map(variation -> PortContent.apiaryOutput(variation, tier)).orElse(ItemStack.EMPTY);
        }
        ItemStack stack = PortContent.combOutputItem(tier.outputsBlock() ? HONEYCOMB_BLOCK : HONEYCOMB);
        if (!stack.isEmpty()) stack.setCount(tier.quantity());
        return stack;
    }

    public static final class Prepared {
        private final Set<ResourceLocation> ids;
        private final Map<ResourceLocation, HiveRecipeData> first;
        private final List<HiveDisplay> displays;

        private Prepared(Map<ResourceLocation, HiveRecipeData> recipes) {
            this.ids = Collections.unmodifiableSet(recipes.keySet());
            Map<ResourceLocation, HiveRecipeData> first = new HashMap<>();
            // Match the bee before consulting the tier. An absent tier produces nothing; it must not
            // select a later rule or recover via BeeCompat (the upstream tier dereference throws).
            recipes.values().forEach(rule -> rule.bees.forEach(bee -> first.putIfAbsent(bee, rule)));
            this.first = Collections.unmodifiableMap(first);
            // The upstream JEI lists every decoded recipe/tier, even later matches and native-bee apiary
            // previews. The production tile retains its first-match rule and existing admission restrictions.
            List<HiveDisplay> displays = new ArrayList<>();
            recipes.forEach((id, rule) -> {
                for (HiveTier tier : HiveTier.values()) {
                    addDisplays(displays, id, rule.bees, false, tier.number(), rule.hiveOutput(tier));
                }
                for (ApiaryTier tier : ApiaryTier.values()) {
                    addDisplays(displays, id, rule.bees, true, tier.number(), rule.apiaryOutput(tier));
                }
            });
            this.displays = Collections.unmodifiableList(displays);
        }

        private static void addDisplays(List<HiveDisplay> rows, ResourceLocation recipe, Set<ResourceLocation> bees,
                                        boolean apiary, int tier, ItemStack output) {
            if (!output.isEmpty()) for (ResourceLocation bee : bees) rows.add(new HiveDisplay(recipe, bee, apiary, tier, output));
        }

        public Set<ResourceLocation> ids() { return ids; }
        public List<HiveDisplay> displays() { return displays; }
    }
}
