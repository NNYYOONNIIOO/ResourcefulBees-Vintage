package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** A recipe candidate is complete before any machine sees it. Recipe lookup remains server-authoritative. */
public final class MachineRecipeRuntime {
    static final String RECIPES = "recipe";
    static final String FLUID_TAGS = "tags/fluid";
    static final String ITEM_TAGS = "tags/item";
    static final String ENTITY_TAGS = "tags/entity_type";
    private static final ResourceLocation HONEY_TAG = new ResourceLocation("c", "honey");
    @Nullable private static volatile Snapshot bundled;
    @Nullable private static volatile Set<String> activeHoneyIntake;

    private MachineRecipeRuntime() {}

    public static void initialize() throws IOException {
        bundled = prepare(Collections.emptyMap(), Collections.emptyMap(), RecipeItemTags.prepare(Collections.emptyMap()),
                RecipeEntityTags.prepare(Collections.emptyMap()), LegacyRecipeOrder.FILE_ORDER);
        bundled.publish();
    }

    static void reset() { if (bundled != null) bundled.publish(); }

    static Snapshot prepare(Map<ResourceLocation, LegacyDataPacks.Resource> recipes,
                            Map<ResourceLocation, List<LegacyDataPacks.Resource>> tagLayers,
                            RecipeItemTags itemTags, Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                            Comparator<ResourceLocation> order) throws IOException {
        return prepareWithFluidTagIds(recipes, prepareFluidTagIds(tagLayers), itemTags, entityTags,
                LegacyBeeIngredients.prepareBlockTags(Collections.emptyMap()), prepareSpawnFluidTagIds(tagLayers), order);
    }

    /** Keep source, flowing, and empty identities for location predicates before folding the recipe view. */
    static Map<ResourceLocation, Set<ResourceLocation>> prepareFluidTagIds(
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers) throws IOException {
        return LegacyTags.resolve(layers, fluidTagDefaults(), id -> LegacyFluidIds.isRegistered(id) ? id : null);
    }

    /** Complete world membership for locations and recipe conditions, before machine-specific fluid folding. */
    static Map<ResourceLocation, Set<ResourceLocation>> prepareSpawnFluidTagIds(
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers) throws IOException {
        return LegacyTags.resolveWorld(layers, fluidTagDefaults(), Collections.emptyMap(),
                id -> LegacyFluidIds.isRegistered(id) ? id : null, resource -> false);
    }

    static Snapshot prepareWithFluidTagIds(Map<ResourceLocation, LegacyDataPacks.Resource> recipes,
                            Map<ResourceLocation, Set<ResourceLocation>> fluidTagIds,
                            RecipeItemTags itemTags, Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                            LegacyBeeIngredients.PreparedBlockTags blockTags,
                            Map<ResourceLocation, Set<ResourceLocation>> worldFluidTagIds,
                            Comparator<ResourceLocation> order) throws IOException {
        return prepareWithConditions(recipes, fluidTagIds, itemTags, entityTags, order,
                LegacyRecipeConditions.Context.candidate(itemTags, blockTags.spawnBlocks, worldFluidTagIds, entityTags));
    }

    static Snapshot prepareWithConditions(Map<ResourceLocation, LegacyDataPacks.Resource> recipes,
                            Map<ResourceLocation, Set<ResourceLocation>> fluidTagIds,
                            RecipeItemTags itemTags, Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                            Comparator<ResourceLocation> order,
                            LegacyRecipeConditions.Context conditions) throws IOException {
        return prepareWithConditions(recipes, fluidTagIds, itemTags, entityTags,
                Collections.emptyMap(), order, conditions);
    }

    static Snapshot prepareWithConditions(Map<ResourceLocation, LegacyDataPacks.Resource> recipes,
                            Map<ResourceLocation, Set<ResourceLocation>> fluidTagIds,
                            RecipeItemTags itemTags, Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                            Map<ResourceLocation, List<LegacyDataPacks.Resource>> potionTags,
                            Comparator<ResourceLocation> order,
                            LegacyRecipeConditions.Context conditions) throws IOException {
        Map<ResourceLocation, Set<Fluid>> fluidTags = machineFluidTags(fluidTagIds);
        Map<ResourceLocation, JsonObject> json = new LinkedHashMap<>();
        CraftTweakerRecipeOverrides.apply(recipes).forEach((id, source) -> json.put(id, source.object()));
        return new Snapshot(SolidificationRecipes.prepare(json, fluidTags, order, conditions),
                HoneyGeneratorRecipes.prepare(json, fluidTags, order, conditions), BreederRecipes.prepare(json, itemTags, order, conditions),
                FlowHiveRecipes.prepare(json, entityTags, order, conditions), CentrifugeRecipes.prepare(json, itemTags, order, conditions),
                HiveRecipes.prepare(json, entityTags, order, conditions), MutationRecipes.prepare(json, order, conditions), entityTags, itemTags,
                fluidNames(fluidTags.get(HONEY_TAG).stream()),
                BrewingRecipeRuntime.prepare(json, potionTags, itemTags, order, conditions));
    }

    static Map<ResourceLocation, Set<Fluid>> machineFluidTags(Map<ResourceLocation, Set<ResourceLocation>> fluidTagIds) {
        Map<ResourceLocation, Set<Fluid>> fluidTags = new LinkedHashMap<>();
        fluidTagIds.forEach((id, members) -> {
            Set<Fluid> compatible = new LinkedHashSet<>();
            members.forEach(member -> {
                if (!LegacyFluidIds.EMPTY.equals(member)) compatible.add(Objects.requireNonNull(LegacyFluidIds.resolve(member)));
            });
            fluidTags.put(id, Collections.unmodifiableSet(compatible));
        });
        return Collections.unmodifiableMap(fluidTags);
    }

    static List<FlowHiveDisplay> bundledFlowHives() {
        Snapshot prepared = bundled;
        return prepared == null ? Collections.emptyList() : prepared.flowHives;
    }

    static Map<ResourceLocation, Set<ResourceLocation>> bundledEntityTags() {
        Snapshot prepared = bundled;
        return prepared == null ? Collections.emptyMap() : prepared.entityTags;
    }

    @Nullable static RecipeItemTags bundledItemTags() {
        Snapshot prepared = bundled;
        return prepared == null ? null : prepared.itemTags;
    }

    static BrewingRecipeView bundledBrewing() {
        Snapshot prepared = bundled;
        return prepared == null ? BrewingRecipeView.EMPTY : prepared.brewing.view();
    }

    static MachineDisplays bundledMachines() {
        Snapshot prepared = bundled;
        return prepared == null ? MachineDisplays.EMPTY : prepared.machines;
    }

    static List<HiveDisplay> bundledHives() {
        Snapshot prepared = bundled;
        return prepared == null ? Collections.emptyList() : prepared.hive.displays();
    }

    static Map<ResourceLocation, List<RuleView>> bundledMutations() {
        Snapshot prepared = bundled;
        return prepared == null ? Collections.emptyMap() : prepared.mutationDisplays;
    }

    /** The published tag, including an explicitly empty tag, is authoritative on the server. */
    public static Set<String> serverHoneyIntake() {
        Set<String> active = activeHoneyIntake;
        // Before the recipe runtime is initialized, keep the registered default honeys.
        return active != null ? active : fluidNames(HoneyContent.variants().stream().map(HoneyContent.Variant::fluid));
    }

    private static Set<String> fluidNames(Stream<Fluid> fluids) {
        Set<String> names = fluids.filter(Objects::nonNull).map(Fluid::getName)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return Collections.unmodifiableSet(names);
    }

    private static Map<ResourceLocation, List<ResourceLocation>> fluidTagDefaults() {
        Map<ResourceLocation, List<ResourceLocation>> tags = new LinkedHashMap<>();
        for (String type : Arrays.asList("water", "lava")) {
            ResourceLocation id = new ResourceLocation("minecraft", type);
            tags.put(id, Arrays.asList(id, new ResourceLocation("minecraft", "flowing_" + type)));
        }
        // The upstream hidden data pack adds all registered honeys below the mod/world layers.
        List<ResourceLocation> honeys = new ArrayList<>();
        for (HoneyContent.Variant variant : HoneyContent.variants()) {
            if (variant.fluid() == null) continue;
            honeys.add(variant.id("_fluid_source"));
            honeys.add(variant.id("_fluid_flowing"));
        }
        tags.put(HONEY_TAG, honeys);
        return Collections.unmodifiableMap(tags);
    }

    static final class Snapshot {
        private final SolidificationRecipes.Prepared solidification;
        private final HoneyGeneratorRecipes.Prepared generator;
        private final BreederRecipes.Snapshot breeder;
        private final FlowHiveRecipes.Snapshot flow;
        final List<FlowHiveDisplay> flowHives;
        final MachineDisplays machines;
        private final CentrifugeRecipes.Prepared centrifuge;
        private final HiveRecipes.Prepared hive;
        private final MutationRecipes.Snapshot mutations;
        final Map<ResourceLocation, List<RuleView>> mutationDisplays;
        private final Map<ResourceLocation, Set<ResourceLocation>> entityTags;
        final RecipeItemTags itemTags;
        private final Set<String> honeyIntake;
        final BrewingRecipeRuntime.Snapshot brewing;

        private Snapshot(SolidificationRecipes.Prepared solidification, HoneyGeneratorRecipes.Prepared generator,
                         BreederRecipes.Snapshot breeder, FlowHiveRecipes.Snapshot flow,
                         CentrifugeRecipes.Prepared centrifuge, HiveRecipes.Prepared hive, MutationRecipes.Snapshot mutations,
                         Map<ResourceLocation, Set<ResourceLocation>> entityTags, RecipeItemTags itemTags,
                         Set<String> honeyIntake, BrewingRecipeRuntime.Snapshot brewing) {
            this.solidification = solidification;
            this.generator = generator;
            this.breeder = breeder;
            this.flow = flow;
            this.flowHives = FlowHiveDisplay.from(flow);
            this.machines = new MachineDisplays(solidification.displays(), generator.displays(), centrifuge.displayRecipes(), breeder.displays());
            this.centrifuge = centrifuge;
            this.hive = hive;
            this.mutations = mutations;
            this.mutationDisplays = mutations.effectiveRules();
            this.entityTags = entityTags;
            this.itemTags = itemTags;
            this.honeyIntake = honeyIntake;
            this.brewing = brewing;
        }

        List<HiveDisplay> hives() { return hive.displays(); }

        void publish() {
            SolidificationRecipes.publish(solidification);
            HoneyGeneratorRecipes.publish(generator);
            BreederRecipes.publish(breeder);
            FlowHiveRecipes.publish(flow);
            CentrifugeRecipes.publish(centrifuge);
            HiveRecipes.publish(hive);
            MutationRecipes.publish(mutations);
            RecipeItemTags.publish(itemTags);
            BrewingRecipeRuntime.publish(brewing);
            activeHoneyIntake = honeyIntake;
        }
    }
}
