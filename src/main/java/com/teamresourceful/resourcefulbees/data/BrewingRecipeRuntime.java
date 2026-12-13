package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionType;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Immutable accepted brewing data; Forge continues to own the position and lifetime of the adapter. */
public final class BrewingRecipeRuntime {
    public static final String POTION_TAGS = "tags/potion";
    private static final String TYPE = "resourcefulbees:potion_ingredient_brewing";
    private static final String[] BUNDLED = {"calming_potion"};
    private static final Snapshot EMPTY = new Snapshot(Collections.emptyMap(), BrewingRecipeView.EMPTY);
    private static volatile Snapshot active = EMPTY;

    private BrewingRecipeRuntime() {}

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> winners,
                                   Map<ResourceLocation, List<LegacyDataPacks.Resource>> potionLayers,
                                   RecipeItemTags itemTags, Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        Map<ResourceLocation, Set<PotionType>> potionTags = LegacyTags.resolveWorld(potionLayers,
                Collections.emptyMap(), Collections.emptyMap(), BrewingRecipeData::resolvePotion, resource -> false);
        Map<ResourceLocation, Rule> recipes = MachineRecipeData.read("brewing", TYPE, BUNDLED,
                winners, Collections.emptyMap(), order, conditions, data -> BrewingRecipeData.decode(data, itemTags, potionTags));
        List<ItemStack> reagents = new ArrayList<>();
        List<BrewingRecipeView.Row> rows = new ArrayList<>();
        recipes.values().forEach(recipe -> recipe.addDisplays(reagents, rows));
        BrewingRecipeView view = reagents.isEmpty() && rows.isEmpty() ? BrewingRecipeView.EMPTY : new BrewingRecipeView(reagents, rows);
        return new Snapshot(recipes, view);
    }

    public static void publish(Snapshot snapshot) { active = snapshot; }

    public static Snapshot server() { return active; }

    public static BrewingRecipeView client() { return BeeTraitRuntime.clientBrewing(); }

    public static boolean admitsEffective(ItemStack reagent) {
        return FMLCommonHandler.instance().getEffectiveSide().isServer() ? server().view().admits(reagent) : client().admits(reagent);
    }

    public static final class Snapshot {
        private final Map<ResourceLocation, Rule> recipes;
        private final BrewingRecipeView view;

        private Snapshot(Map<ResourceLocation, Rule> recipes, BrewingRecipeView view) {
            this.recipes = recipes;
            this.view = view;
        }

        public BrewingRecipeView view() { return view; }

        @Nullable public Match lookup(ItemStack input, ItemStack reagent, @Nullable ResourceLocation hint) {
            if (input.isEmpty() || !view.admits(reagent)) return null;
            Rule hinted = hint == null ? null : recipes.get(hint);
            if (hinted != null && hinted.matches(input, reagent)) return hinted.assemble(input);
            for (Rule recipe : recipes.values()) {
                if (recipe != hinted && recipe.matches(input, reagent)) return recipe.assemble(input);
            }
            return null;
        }
    }

    public static final class Match {
        public final ResourceLocation id;
        public final ItemStack output;

        private Match(ResourceLocation id, ItemStack output) { this.id = id; this.output = output; }
    }

    static final class Rule {
        private final ResourceLocation id;
        @Nullable private final Collection<PotionType> potions; // null is unspecified; an empty set does not match.
        private final Predicate<ItemStack> input;
        private final BrewingRecipeData.Reagent reagent;
        private final BrewingRecipeData.Output output;

        Rule(ResourceLocation id, @Nullable Collection<PotionType> potions, Predicate<ItemStack> input,
             BrewingRecipeData.Reagent reagent, BrewingRecipeData.Output output) {
            this.id = id;
            this.potions = potions;
            this.input = input;
            this.reagent = reagent;
            this.output = output;
        }

        private boolean matches(ItemStack bottle, ItemStack ingredient) {
            return reagent.test.test(ingredient) && input.test(bottle);
        }

        private Match assemble(ItemStack bottle) { return new Match(id, output.apply(bottle)); }

        private void addDisplays(List<ItemStack> reagents, List<BrewingRecipeView.Row> rows) {
            if (reagent.samples.isEmpty()) return;
            reagents.addAll(reagent.samples);
            Collection<PotionType> bases = potions != null ? potions : ForgeRegistries.POTION_TYPES.getValuesCollection();
            Item[] forms = {Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION};
            for (PotionType base : bases) {
                for (Item form : forms) {
                    ItemStack bottle = PotionUtils.addPotionToItemStack(new ItemStack(form), base);
                    // Match only ordinary concrete representatives. Effect-only matches that require
                    // custom input NBT remain brewable without inventing an inaccurate JEI row.
                    if (input.test(bottle)) rows.add(new BrewingRecipeView.Row(id, bottle, output.apply(bottle), reagent.samples));
                }
            }
        }
    }
}
