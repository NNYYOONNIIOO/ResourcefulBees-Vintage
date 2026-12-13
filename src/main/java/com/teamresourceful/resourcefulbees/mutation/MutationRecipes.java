package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;

/** Reloadable 26.3 mutation recipes shared by flying bees and pollen projectiles. */
public final class MutationRecipes {
    public static final int DEFAULT_BASE = 12681264;
    public static final int DEFAULT_TOP = 13408304;
    private static final String DIRECTORY = "mutations/";
    private static final String ROOT = "resourcefulbees-port/" + DIRECTORY;
    private static volatile Snapshot current = new Snapshot(Collections.emptyMap());

    private MutationRecipes() {}

    public static void load() throws IOException {
        Snapshot bundled = prepare(Collections.emptyMap());
        publish(bundled);
        FMLLog.log.info("Loaded {} bundled mutation recipes ({} active)", bundled.recipes.size(), bundled.pollen.size());
    }

    /**
     * Prepares a complete replacement from the unfiltered winning JSON index for
     * data/&lt;namespace&gt;/recipe/. Keys are recipe IDs without {@code recipe/} or {@code .json}.
     * A pack ID shadows the bundled ID even when its recipe type changes. No live state is changed.
     */
    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed) throws IOException {
        return prepare(indexed, LegacyRecipeOrder.FILE_ORDER);
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed,
                                   Comparator<ResourceLocation> order) throws IOException {
        return prepare(indexed, order, LegacyRecipeConditions.Context.withoutTags());
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed,
                                   Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        Map<ResourceLocation, Recipe> loaded = new TreeMap<>(order);
        JsonParser parser = new JsonParser();
        try (BufferedReader index = open("index.txt")) {
            for (String name; (name = index.readLine()) != null;) {
                if (name.isEmpty()) continue;
                ResourceLocation id = new ResourceLocation(ResourcefulBees.MOD_ID, DIRECTORY + name.substring(0, name.length() - 5));
                try {
                    if (indexed.containsKey(id)) {
                        JsonObject raw = indexed.get(id);
                        JsonObject replacement = LegacyRecipeConditions.select(raw, MutationRecipeData.TYPE, conditions);
                        if (raw == null || replacement != null) MutationRecipeData.validateType(replacement);
                        continue;
                    }
                    try (BufferedReader file = open(name)) {
                        loaded.put(id, bind(id, parser.parse(file).getAsJsonObject(), true));
                    }
                } catch (RuntimeException invalid) {
                    throw invalidRecipe(id, invalid);
                }
            }
        }
        for (Map.Entry<ResourceLocation, JsonObject> entry : indexed.entrySet()) {
            ResourceLocation id = entry.getKey();
            try {
                JsonObject data = LegacyRecipeConditions.select(entry.getValue(), MutationRecipeData.TYPE, conditions);
                if (MutationRecipeData.isMutation(data)) loaded.put(id, bind(id, data, false));
            } catch (RuntimeException invalid) {
                throw invalidRecipe(id, invalid);
            }
        }
        return new Snapshot(loaded);
    }

    public static void publish(Snapshot prepared) { current = Objects.requireNonNull(prepared); }

    public static Map<ResourceLocation, Recipe> all() { return current.recipes; }
    @Nullable public static Recipe get(ResourceLocation id) { return current.recipes.get(id); }
    @Nullable public static Recipe random(Random rng) {
        List<Recipe> active = current.pollen;
        return active.isEmpty() ? null : active.get(rng.nextInt(active.size()));
    }

    private static Recipe bind(ResourceLocation id, JsonObject raw, boolean bundled) {
        MutationRecipeData data = MutationRecipeData.read(raw);
        List<Rule> rules = new ArrayList<>();
        for (MutationRecipeData.Entry entry : data.entries) {
            try {
                MutationAction input = MutationAction.read(entry.input);
                List<MutationAction> outputs = new ArrayList<>();
                for (JsonObject output : entry.outputs) {
                    MutationAction action = MutationAction.read(output);
                    if (action.weight > 0) outputs.add(action);
                }
                rules.add(new Rule(input, outputs, entry.total));
            } catch (MutationAction.MissingContent missing) {
                if (!bundled) throw missing;
                // Pack actions must all resolve; only existing packaged rules may be inactive.
                FMLLog.log.warn("Mutation {} has an inactive bundled rule: {}", id, missing.getMessage());
            }
        }
        return new Recipe(id, data.baseColor, data.topColor, rules);
    }

    private static IOException invalidRecipe(ResourceLocation id, RuntimeException invalid) {
        return new IOException("Invalid mutation recipe " + id + ": " + invalid.getMessage(), invalid);
    }

    private static BufferedReader open(String name) throws IOException {
        InputStream stream = MutationRecipes.class.getClassLoader().getResourceAsStream(ROOT + name);
        if (stream == null) throw new IOException("Missing mutation recipe resource " + ROOT + name);
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }

    public static final class Snapshot {
        private final Map<ResourceLocation, Recipe> recipes;
        private final List<Recipe> pollen;

        private Snapshot(Map<ResourceLocation, Recipe> recipes) {
            this.recipes = Collections.unmodifiableMap(new LinkedHashMap<>(recipes));
            List<Recipe> active = new ArrayList<>();
            for (Recipe recipe : this.recipes.values()) if (recipe.active()) active.add(recipe);
            this.pollen = Collections.unmodifiableList(active);
        }

        /**
         * Immutable, registry-bound rules from this generation, in runtime order. Rules that failed to
         * bind and recipe IDs with no rules are absent. Output order and total weight are the same as
         * the runtime draw; a positive-weight result with zero chance still occupies its share.
         * This projection does not read or modify the live generation and has no client dependencies.
         */
        public Map<ResourceLocation, List<RuleView>> effectiveRules() {
            Map<ResourceLocation, List<RuleView>> result = new LinkedHashMap<>();
            for (Recipe recipe : recipes.values()) {
                if (!recipe.active()) continue;
                List<RuleView> rules = new ArrayList<>();
                for (Rule rule : recipe.rules) {
                    List<ActionView> outputs = new ArrayList<>();
                    for (MutationAction output : rule.outputs) outputs.add(output.view());
                    rules.add(new RuleView(rule.input.view(), outputs, rule.total));
                }
                result.put(recipe.id, Collections.unmodifiableList(rules));
            }
            return Collections.unmodifiableMap(result);
        }
    }

    public enum ActionType { BLOCK, FLUID, ENTITY, ITEM }

    public static final class RuleView {
        public final ActionView input;
        public final List<ActionView> outputs;
        public final double totalWeight;

        /** Creates a detached display rule; it is not executable or publishable. */
        public RuleView(ActionView input, List<ActionView> outputs, double totalWeight) {
            this.input = input;
            this.outputs = Collections.unmodifiableList(new ArrayList<>(outputs));
            this.totalWeight = totalWeight;
        }
    }

    /** Data only; cannot consume or activate an action. */
    public static final class ActionView {
        public final ActionType type;
        /** The decoded action ID; use {@link #registryId()} for ingredient lookup. */
        public final ResourceLocation id;
        public final double chance;
        public final double weight;
        @Nullable public final IBlockState state;
        /** Whether the input must match only the plain legacy stone state. */
        public final boolean exactState;
        @Nullable public final ResourceLocation lootTable;
        @Nullable public final Item item;
        /** Exact dropped-stack size, or -1 for any size. Output activation always drops one item. */
        public final int itemPredicateCount;
        public final boolean brownMooshroom;
        /** Original display binding, retained even if the recipient cannot resolve it. Null for local projections. */
        @Nullable public final Binding displayBinding;
        @Nullable private final NBTTagCompound entityData;

        ActionView(ActionType type, ResourceLocation id, double chance, double weight, @Nullable IBlockState state,
                   boolean exactState, @Nullable ResourceLocation lootTable, @Nullable Item item, int itemPredicateCount,
                   @Nullable NBTTagCompound entityData, boolean brownMooshroom) {
            this(type, id, chance, weight, state, exactState, lootTable, item, itemPredicateCount, entityData,
                    brownMooshroom, null);
        }

        /** Creates a display action from a wire binding. Unavailable states and items remain null. */
        public ActionView(ActionType type, ResourceLocation id, double chance, double weight, @Nullable IBlockState state,
                          boolean exactState, @Nullable ResourceLocation lootTable, @Nullable Item item, int itemPredicateCount,
                          @Nullable NBTTagCompound entityData, boolean brownMooshroom, @Nullable Binding displayBinding) {
            this.type = type;
            this.id = id;
            this.chance = chance;
            this.weight = weight;
            this.state = state;
            this.exactState = exactState;
            this.lootTable = lootTable;
            this.item = item;
            this.itemPredicateCount = itemPredicateCount;
            this.entityData = entityData == null || entityData.hasNoTags() ? null : entityData.copy();
            this.brownMooshroom = brownMooshroom;
            this.displayBinding = displayBinding;
        }

        /** Registry identity for ingredient lookup, not a fallback to a different client entry. */
        public ResourceLocation registryId() {
            if (displayBinding != null) return displayBinding.registryId;
            if (state != null) return state.getBlock().getRegistryName();
            if (item != null) return item.getRegistryName();
            return id;
        }

        public boolean hasEntityVariant() { return brownMooshroom || entityData != null; }

        @Nullable public NBTTagCompound entityData() { return entityData == null ? null : entityData.copy(); }

        public static final class Binding {
            public final ResourceLocation registryId;
            /** Legacy metadata for a block or fluid state; -1 for other kinds. */
            public final int meta;
            public final Map<String, String> properties;

            public Binding(ResourceLocation registryId, int meta, Map<String, String> properties) {
                this.registryId = Objects.requireNonNull(registryId);
                this.meta = meta;
                this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
            }
        }
    }

    public static final class Recipe {
        public final ResourceLocation id;
        public final int baseColor;
        public final int topColor;
        private final List<Rule> rules;

        private Recipe(ResourceLocation id, int baseColor, int topColor, List<Rule> rules) {
            this.id = id;
            this.baseColor = baseColor;
            this.topColor = topColor;
            this.rules = Collections.unmodifiableList(rules);
        }

        public boolean active() { return !rules.isEmpty(); }
        public boolean apply(WorldServer world, BlockPos start) {
            // Preserve the existing 1.12 rule order and world RNG; 26.3 uses a hash map of inputs.
            for (Rule rule : rules) {
                if (rule.input.chance < world.rand.nextFloat()) continue;
                BlockPos target = rule.input.consume(world, start);
                if (target == null) continue;
                MutationAction result = rule.choose(world.rand);
                if (result.chance >= world.rand.nextFloat() && result.activate(world, target)) return true;
            }
            return false;
        }
    }

    private static final class Rule {
        final MutationAction input;
        private final List<MutationAction> outputs;
        private final double total;

        private Rule(MutationAction input, List<MutationAction> outputs, double total) {
            this.input = input;
            this.outputs = Collections.unmodifiableList(outputs);
            this.total = total;
        }

        MutationAction choose(Random rng) {
            double roll = rng.nextDouble() * total;
            for (MutationAction action : outputs) if ((roll -= action.weight) < 0) return action;
            return outputs.get(outputs.size() - 1);
        }
    }
}
