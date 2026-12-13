package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.FMLLog;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.function.Predicate;

/** Breeding machine recipes, separate from the natural bee-family table. */
public final class BreederRecipes {
    private static volatile Snapshot active = new Snapshot(Collections.emptyList());

    private BreederRecipes() {}

    public static void load() throws IOException {
        Snapshot bundled = prepare(Collections.emptyMap());
        publish(bundled);
        FMLLog.log.info("Loaded {} bundled breeder recipes", bundled.all().size());
    }

    /**
     * Prepare a complete replacement after item/entity registration, without changing the active recipes.
     * Keys are the full IDs relative to data/&lt;namespace&gt;/recipe/ (without .json). Only
     * resourcefulbees:breeder types are read, regardless of path. Each call starts from the
     * bundled recipes, so removing an override restores the original.
     * A bad breeder recipe aborts preparation with its ID in the exception.
     */
    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexedRecipes) throws IOException {
        return prepare(indexedRecipes, RecipeItemTags.none());
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexedRecipes, RecipeItemTags itemTags) throws IOException {
        return prepare(indexedRecipes, itemTags, LegacyRecipeOrder.FILE_ORDER);
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexedRecipes, RecipeItemTags itemTags,
                                   Comparator<ResourceLocation> order) throws IOException {
        return prepare(indexedRecipes, itemTags, order, LegacyRecipeConditions.Context.withoutTags());
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexedRecipes, RecipeItemTags itemTags,
                                   Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        return new Snapshot(BreederRecipeData.read(indexedRecipes, itemTags, order, conditions));
    }

    /** Replace the active generation. No parsing, registry access or file I/O happens here. */
    public static void publish(Snapshot prepared) {
        active = Objects.requireNonNull(prepared, "prepared");
    }

    /** The snapshot reference itself is the generation token, including for cached tile lookups. */
    public static Snapshot active() { return active; }

    public static List<Recipe> all() { return active.all(); }

    @Nullable static Recipe find(ItemStack parent1, ItemStack feed1, ItemStack parent2, ItemStack feed2, ItemStack ingredient) {
        return active.find(parent1, feed1, parent2, feed2, ingredient);
    }

    public static final class Snapshot {
        private final List<Recipe> recipes;
        private List<BreederDisplay> displays;

        private Snapshot(List<Recipe> recipes) { this.recipes = recipes; }

        public List<Recipe> all() { return recipes; }

        /**
         * Resolve this candidate's bound inputs against the common registries once. Call after
         * registration, on the server before sending a display snapshot. No JEI, live recipe pool,
         * or further data-pack/tag lookup is needed to consume these rows on a client.
         */
        public synchronized List<BreederDisplay> displays() {
            if (displays == null) {
                if (recipes.isEmpty()) return Collections.emptyList();
                BreederDisplayProjection projection = new BreederDisplayProjection();
                List<BreederDisplay> rows = new ArrayList<>();
                for (Recipe recipe : recipes) recipe.appendDisplays(projection, rows);
                displays = Collections.unmodifiableList(rows);
            }
            return displays;
        }

        @Nullable Recipe find(ItemStack parent1, ItemStack feed1, ItemStack parent2, ItemStack feed2, ItemStack ingredient) {
            for (Recipe recipe : recipes) if (recipe.matches(parent1, feed1, parent2, feed2, ingredient)) return recipe;
            return null;
        }
    }

    public static final class Recipe {
        public final ResourceLocation id;
        final Parent first;
        final Parent second;
        final int time;
        private final Predicate<ItemStack> ingredient;
        private final List<Output> outputs;
        private final double totalWeight;
        private boolean warnedInvalidFeed;

        Recipe(ResourceLocation id, Parent first, Parent second, Predicate<ItemStack> ingredient, List<Output> outputs, double totalWeight, int time) {
            this.id = id; this.first = first; this.second = second; this.ingredient = ingredient; this.outputs = outputs;
            this.totalWeight = totalWeight; this.time = time;
        }

        public boolean matches(ItemStack p1, ItemStack f1, ItemStack p2, ItemStack f2, ItemStack optional) {
            return ingredient.test(optional) && (normalOrder(p1, f1, p2, f2) || second.matches(p1, f1) && first.matches(p2, f2));
        }

        boolean normalOrder(ItemStack p1, ItemStack f1, ItemStack p2, ItemStack f2) { return first.matches(p1, f1) && second.matches(p2, f2); }

        private void appendDisplays(BreederDisplayProjection projection, List<BreederDisplay> rows) {
            if (!first.hasDisplayableFeed() || !second.hasDisplayableFeed()) return;
            BreederDisplay.Parent left = first.display(projection);
            BreederDisplay.Parent right = second.display(projection);
            ResolvedIngredient extra = projection.resolve(ingredient, 1);
            if (left.jar.isEmpty() || left.feed.isEmpty() || right.jar.isEmpty() || right.feed.isEmpty() || extra.isEmpty()) return;
            for (Output output : outputs) {
                // TileBreeder inserts one child even if the decoded template specified more.
                ItemStack child = BreederDisplayProjection.sized(output.stack, 1);
                rows.add(new BreederDisplay(id, left, right, extra, child, projection.childBee(child),
                        output.weight, totalWeight, output.chance, output.displayEntity));
            }
        }

        synchronized void warnInvalidFeed(BlockPos pos, int slot, String reason) {
            // Tiles share this decoded recipe. Retry normally without logging every cycle or
            // swapping to a lower-priority rule; a newly decoded recipe can report again.
            if (!warnedInvalidFeed) {
                warnedInvalidFeed = true;
                FMLLog.log.warn("Breeder recipe {} aborted at {} (feed slot {}): {}; inventory unchanged", id, pos, slot, reason);
            }
        }

        Output choose(Random random) {
            double roll = random.nextDouble() * totalWeight;
            for (Output output : outputs) if ((roll -= output.weight) < 0) return output;
            return outputs.get(outputs.size() - 1);
        }
    }

    static final class Parent {
        final int amount;
        final ItemStack returnItem;
        private final Predicate<ItemStack> jar;
        private final Predicate<ItemStack> feed;
        @Nullable private final ResourceLocation displayEntity;

        Parent(Predicate<ItemStack> jar, Predicate<ItemStack> feed, int amount, ItemStack returnItem) {
            this(jar, feed, amount, returnItem, null);
        }

        Parent(Predicate<ItemStack> jar, Predicate<ItemStack> feed, int amount, ItemStack returnItem,
               @Nullable ResourceLocation displayEntity) {
            this.jar = jar; this.feed = feed; this.amount = amount; this.returnItem = returnItem;
            this.displayEntity = displayEntity;
        }

        private boolean matches(ItemStack p, ItemStack f) {
            // Even free and negative feed amounts still require an actual matching resource.
            return jar.test(p) && !f.isEmpty() && feed.test(f) && f.getCount() >= amount;
        }

        private boolean hasDisplayableFeed() {
            // Negative or overstacked amounts remain machine-only. Zero with a return cannot
            // commit on either version; don't advertise it as a usable zero-cost recipe.
            return amount >= 0 && amount <= 64 && (amount != 0 || returnItem.isEmpty());
        }

        private BreederDisplay.Parent display(BreederDisplayProjection projection) {
            return new BreederDisplay.Parent(projection.resolve(jar, 1), projection.resolve(feed, amount),
                    BreederDisplayProjection.sized(returnItem, amount), displayEntity);
        }
    }

    static final class Output {
        final ItemStack stack;
        final double chance;
        private final double weight;
        @Nullable private final ResourceLocation displayEntity;

        Output(ItemStack stack, double weight, double chance) { this(stack, weight, chance, null); }

        Output(ItemStack stack, double weight, double chance, @Nullable ResourceLocation displayEntity) {
            this.stack = stack; this.weight = weight; this.chance = chance;
            this.displayEntity = displayEntity;
        }
    }
}
