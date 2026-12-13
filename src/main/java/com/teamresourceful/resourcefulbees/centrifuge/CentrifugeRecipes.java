package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

public final class CentrifugeRecipes {
    private static volatile Prepared live = new Prepared(Collections.emptyMap());

    private CentrifugeRecipes() {}

    public static void load() throws IOException {
        Prepared bundled = prepare(Collections.emptyMap());
        publish(bundled);
        FMLLog.log.info("Loaded {} active bundled centrifuge recipes", bundled.ids().size());
    }

    /**
     * Prepare from the entire winning recipe index after Forge registration. Keys are the full
     * IDs relative to data/&lt;namespace&gt;/recipe/ (without .json). A winning resource masks the
     * same bundled ID even if its type or conditions exclude it. Preparation does not change live.
     * Fluid outputs are concrete templates, so there is no fluid tag parameter.
     * Predicates or component patches with no 1.12 mapping fail preparation rather than guessing.
     */
    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources) throws IOException {
        return prepare(resources, RecipeItemTags.none());
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources, RecipeItemTags itemTags) throws IOException {
        return prepare(resources, itemTags, LegacyRecipeOrder.FILE_ORDER);
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources, RecipeItemTags itemTags,
                                   Comparator<ResourceLocation> order) throws IOException {
        return prepare(resources, itemTags, order, LegacyRecipeConditions.Context.withoutTags());
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> resources, RecipeItemTags itemTags,
                                   Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        int ticks = PortConfig.defaultCentrifugeRecipeTime;
        int energy = PortConfig.centrifugeRfPerTick;
        return new Prepared(MachineRecipeData.read(CentrifugeRecipe.DIRECTORY, CentrifugeRecipe.TYPE,
                CentrifugeRecipe.bundledNames(), resources, Collections.emptyMap(), order, conditions,
                data -> bind(data, ticks, energy, itemTags)));
    }

    /**
     * Apply on the server thread after all reload preparation succeeds. No parsing or I/O;
     * existing tiles keep their cached recipe until their normal lookup triggers.
     */
    public static void publish(Prepared prepared) { live = Objects.requireNonNull(prepared, "prepared"); }

    /** The active snapshot for new recipe lookups. */
    public static Prepared current() { return live; }

    public static int activeCount() { return current().ids().size(); }

    @Nullable
    public static Bound forManualInput(ItemStack stack) { return current().forManualInput(stack); }

    @Nullable
    private static Bound bind(MachineRecipeData data, int ticks, int energy, RecipeItemTags itemTags) {
        CentrifugeRecipe recipe = CentrifugeRecipe.decode(data.id, data.json, ticks, energy);
        ResourceLocation ingredient = recipe.ingredient;
        if (data.bundled && ingredient != null && ResourcefulBees.MOD_ID.equals(ingredient.getResourceDomain())) {
            // The two recipes are bundled even when the dev content is disabled.
            String path = ingredient.getResourcePath();
            if ((path.equals("catnip_honeycomb") || path.equals("catnip_honeycomb_block"))
                    && !ForgeRegistries.ITEMS.containsKey(ingredient)) return null;
        }
        try {
            return new Bound(recipe, data, itemTags);
        } catch (IllegalArgumentException unresolved) {
            if (!data.bundled) throw unresolved;
            FMLLog.log.warn("Skipping centrifuge recipe {}: {}", recipe.id, unresolved.getMessage());
            return null;
        }
    }

    public static final class Prepared {
        private final Map<ResourceLocation, Bound> recipes;

        private Prepared(Map<ResourceLocation, Bound> recipes) { this.recipes = recipes; }

        /** All bound recipe IDs, including recipes not usable by the hand crank. */
        public Set<ResourceLocation> ids() { return recipes.keySet(); }

        /** Resolved, ordered display rows; never rolls outputs or reads/publishes the live table. */
        public List<CentrifugeDisplay> displayRecipes() {
            List<CentrifugeDisplay> rows = new ArrayList<>();
            for (Bound recipe : recipes.values()) {
                CentrifugeDisplay row = recipe.display();
                if (row != null) rows.add(row);
            }
            return Collections.unmodifiableList(rows);
        }

        @Nullable Bound forManualInput(ItemStack stack) {
            if (stack.isEmpty()) return null;
            for (Bound recipe : recipes.values()) {
                // Upstream passes getResource(0).toStack(), which always has a count of one.
                if (recipe.data.inputAmount == 1 && recipe.input.test(stack)) return recipe;
            }
            return null;
        }
    }

    public static final class Bound {
        final CentrifugeRecipe data;
        private final Predicate<ItemStack> input;
        private final List<ItemStack> inputCandidates;
        private final Map<CentrifugeRecipe.Output, ItemStack> items = new HashMap<>();
        private final Map<CentrifugeRecipe.Output, FluidStack> fluids = new HashMap<>();

        private Bound(CentrifugeRecipe data, MachineRecipeData context, RecipeItemTags itemTags) {
            this.data = data;
            List<ItemStack> candidates = new ArrayList<>();
            ResourceLocation displayItem = data.input.displayItemId();
            // Bind every base predicate as usual; the override replaces only the display candidates.
            input = data.input.bind(id -> {
                ItemStack stack = LegacyItemIds.requireItem(id);
                if (displayItem == null) candidates.add(stack);
                return LegacyItemIds.inputMatch(stack);
            }, id -> {
                if (displayItem == null) candidates.addAll(itemTags.displayStacks(id));
                return itemTags.ingredient(id);
            });
            if (displayItem != null) {
                ItemStack representative = LegacyItemIds.resolveItem(displayItem);
                if (!representative.isEmpty()) candidates.add(representative);
            }
            inputCandidates = Collections.unmodifiableList(candidates);
            for (CentrifugeRecipe.Output output : data.itemTemplates()) {
                ItemStack stack = LegacyItemIds.requireItem(output.id);
                stack.setCount(output.amount);
                if (output.components != null) output.components.apply(stack);
                items.put(output, stack);
            }
            for (CentrifugeRecipe.Output output : data.fluidTemplates()) {
                // A template is always a concrete ID, so the shared resolver can yield at most one fluid.
                Set<Fluid> resolved = context.fluids(new JsonPrimitive(output.id.toString()));
                if (resolved.isEmpty()) throw new IllegalArgumentException("Unresolved fluid " + output.id);
                fluids.put(output, new FluidStack(resolved.iterator().next(), output.amount));
            }
        }

        @Nullable private CentrifugeDisplay display() {
            List<ItemStack> inputs = new ArrayList<>();
            Set<List<?>> seen = new HashSet<>();
            for (ItemStack candidate : inputCandidates) {
                // Evaluate the real bound predicate, including intersection and difference. Aliases can converge.
                if (!input.test(candidate)) continue;
                List<?> key = Arrays.asList(candidate.getItem(), candidate.getMetadata(), candidate.getTagCompound());
                if (!seen.add(key)) continue;
                ItemStack stack = candidate.copy();
                stack.setCount(data.inputAmount);
                inputs.add(stack);
            }
            if (inputs.isEmpty()) return null;
            return new CentrifugeDisplay(data.id, inputs,
                    displayPools(data.itemPools(), this::item, CentrifugeDisplay.Pool::items),
                    displayPools(data.fluidPools(), this::fluid, CentrifugeDisplay.Pool::fluids));
        }

        @FunctionalInterface
        private interface DisplayPool<T> {
            CentrifugeDisplay.Pool<T> create(double chance, List<T> stacks, List<Double> weights);
        }

        private static <T> List<CentrifugeDisplay.Pool<T>> displayPools(List<CentrifugeRecipe.Pool> pools,
                                                                    Function<CentrifugeRecipe.Output, T> stack,
                                                                    DisplayPool<T> create) {
            List<CentrifugeDisplay.Pool<T>> result = new ArrayList<>();
            for (int i = 0; i < Math.min(CentrifugeRecipe.POOL_LIMIT, pools.size()); i++) {
                CentrifugeRecipe.Pool pool = pools.get(i);
                List<T> stacks = new ArrayList<>(pool.entries.size());
                List<Double> weights = new ArrayList<>(pool.entries.size());
                for (CentrifugeRecipe.Output entry : pool.entries) {
                    stacks.add(stack.apply(entry));
                    weights.add(entry.weight);
                }
                result.add(create.create(pool.chance, stacks, weights));
            }
            return result;
        }

        ItemStack item(CentrifugeRecipe.Output output) { return items.get(output).copy(); }
        FluidStack fluid(CentrifugeRecipe.Output output) { return fluids.get(output).copy(); }
    }

}
