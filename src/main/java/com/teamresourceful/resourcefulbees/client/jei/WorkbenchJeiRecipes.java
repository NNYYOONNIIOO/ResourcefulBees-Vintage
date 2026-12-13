package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.CraftingItemTagIngredient;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRegistry;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeRegistryPlugin;
import mezz.jei.api.recipe.IRecipeWrapper;
import mezz.jei.api.recipe.IStackHelper;
import mezz.jei.api.recipe.VanillaRecipeCategoryUid;
import mezz.jei.api.recipe.wrapper.ICraftingRecipeWrapper;
import mezz.jei.api.recipe.wrapper.ICustomCraftingRecipeWrapper;
import mezz.jei.api.recipe.wrapper.IShapedCraftingRecipeWrapper;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CompoundIngredient;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.oredict.ShapedOreRecipe;
import net.minecraftforge.oredict.ShapelessOreRecipe;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The native JEI input map is append-only. Replace only our tag-dependent workbench rows at query time. */
final class WorkbenchJeiRecipes implements IRecipeRegistryPlugin {
    private static final String CRAFTING = VanillaRecipeCategoryUid.CRAFTING;
    private final IIngredientRegistry ingredients;
    private final IStackHelper stacks;
    private final List<Row> rows = new ArrayList<>();
    private IRecipeRegistry registry;
    private IRecipeCategory<?> crafting;

    WorkbenchJeiRecipes(IIngredientRegistry ingredients, IStackHelper stacks) {
        this.ingredients = ingredients;
        this.stacks = stacks;
    }

    void attach(IRecipeRegistry registry, Iterable<IRecipe> recipes) {
        if (this.registry != null) return; // once per JEI registry, not once per accepted world view
        this.registry = registry;
        crafting = registry.getRecipeCategory(CRAFTING);
        if (crafting == null) return;
        Map<ResourceLocation, List<IRecipeWrapper>> visible = new HashMap<>();
        for (IRecipeWrapper wrapper : registry.getRecipeWrappers(crafting)) {
            if (wrapper instanceof ICraftingRecipeWrapper) {
                ResourceLocation id = ((ICraftingRecipeWrapper) wrapper).getRegistryName();
                if (id != null && ResourcefulBees.MOD_ID.equals(id.getResourceDomain())) {
                    visible.computeIfAbsent(id, key -> new ArrayList<>()).add(wrapper);
                }
            }
        }
        for (IRecipe recipe : recipes) {
            ResourceLocation id = recipe.getRegistryName();
            if (id == null || !ResourcefulBees.MOD_ID.equals(id.getResourceDomain()) || !ordinary(recipe)) continue;
            Row row = new Row(recipe);
            if (!row.hasTags()) continue;
            List<IRecipeWrapper> existing = visible.getOrDefault(id, Collections.emptyList());
            if (existing.isEmpty()) {
                // JEI's vanilla checker omits a recipe with an empty non-simple input at startup.
                // Do not revive a displayable recipe omitted/hidden by another plugin.
                if (row.hasEmptyTag(stacks)) rows.add(row);
            } else if (existing.size() == 1) {
                IRecipeWrapper original = existing.get(0);
                if (!(original instanceof ICustomCraftingRecipeWrapper)
                        && original == registry.getRecipeWrapper(recipe, CRAFTING)) {
                    registry.hideRecipe(original, CRAFTING);
                    rows.add(row);
                }
            }
        }
    }

    private static boolean ordinary(IRecipe recipe) {
        Class<?> type = recipe.getClass();
        return (type == ShapedRecipes.class || type == ShapelessRecipes.class
                || type == ShapedOreRecipe.class || type == ShapelessOreRecipe.class)
                && !recipe.isDynamic() && !recipe.getRecipeOutput().isEmpty();
    }

    @Override public <V> List<String> getRecipeCategoryUids(IFocus<V> focus) {
        return select(focus, true).isEmpty() ? Collections.emptyList() : Collections.singletonList(CRAFTING);
    }

    @Override public <T extends IRecipeWrapper, V> List<T> getRecipeWrappers(IRecipeCategory<T> category, IFocus<V> focus) {
        return craftingRows(category, focus);
    }

    @Override public <T extends IRecipeWrapper> List<T> getRecipeWrappers(IRecipeCategory<T> category) {
        return craftingRows(category, null);
    }

    @SuppressWarnings("unchecked") // This plugin contributes only standard crafting wrappers to minecraft.crafting.
    private <T extends IRecipeWrapper> List<T> craftingRows(IRecipeCategory<T> category, @Nullable IFocus<?> focus) {
        return CRAFTING.equals(category.getUid()) ? (List<T>) select(focus, false) : Collections.emptyList();
    }

    private List<ICraftingRecipeWrapper> select(@Nullable IFocus<?> focus, boolean firstOnly) {
        if (rows.isEmpty()) return Collections.emptyList();
        Object value = focus == null ? null : focus.getValue();
        boolean output = focus != null && focus.getMode() == IFocus.Mode.OUTPUT;
        boolean catalyst = focus != null && !output && isCatalyst(value);
        ItemStack item = value instanceof ItemStack ? (ItemStack) value : ItemStack.EMPTY;
        if (focus != null && item.isEmpty() && !catalyst) return Collections.emptyList();
        IIngredientHelper<ItemStack> helper = ingredients.getIngredientHelper(VanillaTypes.ITEM);
        List<ICraftingRecipeWrapper> result = new ArrayList<>();
        for (Row row : rows) {
            ItemStack product = row.recipe.getRecipeOutput();
            if (output && !matchesKey(helper, product, item)) continue;
            // Snapshot the choices for this lookup/layout, not for the lifetime of JEI or the connection.
            List<List<ItemStack>> inputs = stacks.expandRecipeItemStackInputs(row.displaySlots);
            if (row.missingRequiredSlot(inputs)) continue;
            if (focus == null || output || catalyst || row.matchesInput(helper, inputs, item)) {
                result.add(row.wrapper(inputs));
                if (firstOnly) break;
            }
        }
        return result;
    }

    private boolean isCatalyst(Object value) {
        for (Object catalyst : registry.getRecipeCatalysts(crafting)) {
            if (ingredients.getIngredientType(catalyst) == ingredients.getIngredientType(value)
                    && matchesKey(ingredients.getIngredientHelper(value), catalyst, value)) return true;
        }
        return false;
    }

    private static <V> boolean matchesKey(IIngredientHelper<V> helper, V indexed, V focus) {
        // Like JEI's RecipeMap, compare the indexed UID to the two lookup keys, not two wildcard IDs.
        String uid = helper.getUniqueId(indexed);
        return uid.equals(helper.getUniqueId(focus)) || uid.equals(helper.getWildcardId(focus));
    }

    private static boolean hasTag(Ingredient slot) {
        if (slot instanceof CraftingItemTagIngredient) return true;
        if (slot.getClass() == CompoundIngredient.class) {
            for (Ingredient child : ((CompoundIngredient) slot).getChildren()) {
                if (hasTag(child)) return true;
            }
        }
        return false;
    }

    private static Object displaySource(Ingredient slot) {
        if (slot.getClass() != CompoundIngredient.class || !hasTag(slot)) return slot;
        List<Object> children = new ArrayList<>();
        // Use Forge's public children accessor: CompoundIngredient caches its own getMatchingStacks().
        for (Ingredient child : ((CompoundIngredient) slot).getChildren()) children.add(displaySource(child));
        return children;
    }

    private static final class Row {
        private final IRecipe recipe;
        private final List<Ingredient> slots;
        private final List<Object> displaySlots;
        private final boolean[] tags;

        private Row(IRecipe recipe) {
            this.recipe = recipe;
            slots = new ArrayList<>(recipe.getIngredients());
            displaySlots = new ArrayList<>(slots.size());
            tags = new boolean[slots.size()];
            for (int i = 0; i < slots.size(); i++) {
                tags[i] = hasTag(slots.get(i));
                displaySlots.add(displaySource(slots.get(i)));
            }
        }

        private boolean hasTags() {
            for (boolean tag : tags) if (tag) return true;
            return false;
        }

        private boolean hasEmptyTag(IStackHelper stacks) {
            for (int i = 0; i < slots.size(); i++) {
                if (tags[i] && stacks.toItemStackList(displaySlots.get(i)).isEmpty()) return true;
            }
            return false;
        }

        private boolean missingRequiredSlot(List<List<ItemStack>> inputs) {
            for (int i = 0; i < slots.size(); i++) {
                // Do not turn a currently impossible required input into an apparently empty grid cell.
                if (slots.get(i) != Ingredient.EMPTY && inputs.get(i).isEmpty()) return true;
            }
            return false;
        }

        private boolean matchesInput(IIngredientHelper<ItemStack> helper, List<List<ItemStack>> inputs, ItemStack focus) {
            for (int i = 0; i < slots.size(); i++) {
                if (tags[i]) {
                    // Tag predicates preserve exact metadata and identity NBT even when JEI collapses UIDs.
                    if (slots.get(i).apply(focus)) return true;
                } else {
                    for (ItemStack stack : inputs.get(i)) if (matchesKey(helper, stack, focus)) return true;
                }
            }
            return false;
        }

        private ICraftingRecipeWrapper wrapper(List<List<ItemStack>> inputs) {
            if (recipe instanceof IShapedRecipe) return new Shaped(recipe, inputs, (IShapedRecipe) recipe);
            return new View(recipe, inputs);
        }
    }

    private static class View implements ICraftingRecipeWrapper {
        private final IRecipe recipe;
        private final List<List<ItemStack>> inputs;

        private View(IRecipe recipe, List<List<ItemStack>> inputs) {
            this.recipe = recipe;
            this.inputs = inputs;
        }

        @Override public ResourceLocation getRegistryName() { return recipe.getRegistryName(); }

        @Override public void getIngredients(IIngredients ingredients) {
            ingredients.setInputLists(VanillaTypes.ITEM, inputs);
            ingredients.setOutput(VanillaTypes.ITEM, recipe.getRecipeOutput());
        }
    }

    private static final class Shaped extends View implements IShapedCraftingRecipeWrapper {
        private final IShapedRecipe shape;

        private Shaped(IRecipe recipe, List<List<ItemStack>> inputs, IShapedRecipe shape) {
            super(recipe, inputs);
            this.shape = shape;
        }

        @Override public int getWidth() { return shape.getRecipeWidth(); }
        @Override public int getHeight() { return shape.getRecipeHeight(); }
    }
}
