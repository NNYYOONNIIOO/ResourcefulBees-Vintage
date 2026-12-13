package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.BrewingRecipeRuntime;
import com.teamresourceful.resourcefulbees.data.BrewingRecipeView;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeRegistryPlugin;
import mezz.jei.api.recipe.IRecipeWrapper;
import mezz.jei.api.recipe.IVanillaRecipeFactory;
import mezz.jei.api.recipe.VanillaRecipeCategoryUid;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionUtils;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Recipe rows from the accepted server view, queried in JEI's native Brewing category. */
@SideOnly(Side.CLIENT)
final class CalmingBrewingJeiRecipes implements IRecipeRegistryPlugin {
    private static final String BREWING = VanillaRecipeCategoryUid.BREWING;
    private final IVanillaRecipeFactory factory;
    private final IIngredientHelper<ItemStack> items;
    private BrewingRecipeView indexed;
    private List<Display> displays = Collections.emptyList();
    private List<IRecipeWrapper> wrappers = Collections.emptyList();

    static void register(IModRegistry registry) {
        registry.addRecipeRegistryPlugin(new CalmingBrewingJeiRecipes(registry.getJeiHelpers().getVanillaRecipeFactory(),
                registry.getIngredientRegistry().getIngredientHelper(VanillaTypes.ITEM)));
    }

    private CalmingBrewingJeiRecipes(IVanillaRecipeFactory factory, IIngredientHelper<ItemStack> items) {
        this.factory = factory;
        this.items = items;
    }

    @Override public <V> List<String> getRecipeCategoryUids(IFocus<V> focus) {
        return forFocus(focus).isEmpty() ? Collections.emptyList() : Collections.singletonList(BREWING);
    }

    @SuppressWarnings("unchecked") // The native factory supplies exactly the wrapper type Brewing expects.
    @Override public <T extends IRecipeWrapper, V> List<T> getRecipeWrappers(IRecipeCategory<T> category, IFocus<V> focus) {
        return BREWING.equals(category.getUid()) ? (List<T>) forFocus(focus) : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    @Override public <T extends IRecipeWrapper> List<T> getRecipeWrappers(IRecipeCategory<T> category) {
        if (!BREWING.equals(category.getUid())) return Collections.emptyList();
        refresh();
        return (List<T>) wrappers;
    }

    private List<IRecipeWrapper> forFocus(IFocus<?> focus) {
        if (!(focus.getValue() instanceof ItemStack)) return Collections.emptyList();
        ItemStack stack = (ItemStack) focus.getValue();
        if (stack.isEmpty()) return Collections.emptyList();
        refresh();
        boolean input = focus.getMode() == IFocus.Mode.INPUT;
        // JEI's own catalyst lookup expands only the static recipes, not plugin rows.
        if (input && stack.getItem() == Items.BREWING_STAND) return wrappers;
        List<IRecipeWrapper> matches = new ArrayList<>();
        for (Display row : displays) {
            if (input ? items.getMatch(row.reagents, stack) != null || potionMatch(row.input, stack)
                    : potionMatch(row.output, stack)) {
                matches.add(row.wrapper);
            }
        }
        return matches;
    }

    private static boolean potionMatch(ItemStack example, ItemStack focus) {
        return example.getItem() == focus.getItem() && PotionUtils.getPotionFromItem(example) == PotionUtils.getPotionFromItem(focus)
                && Objects.equals(potionTag(example, "CustomPotionEffects"), potionTag(focus, "CustomPotionEffects"))
                && Objects.equals(potionTag(example, "CustomPotionColor"), potionTag(focus, "CustomPotionColor"));
    }

    private static NBTBase potionTag(ItemStack stack, String key) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag == null ? null : tag.getTag(key);
    }

    private void refresh() {
        BrewingRecipeView next = BrewingRecipeRuntime.client();
        if (indexed == next) return;
        List<Display> fresh = new ArrayList<>();
        List<IRecipeWrapper> recipes = new ArrayList<>();
        Set<List<NBTTagCompound>> seen = new HashSet<>();
        for (BrewingRecipeView.Row row : next.rows()) {
            ItemStack input = row.input();
            ItemStack output = row.output();
            List<ItemStack> reagents = row.reagents();
            if (!seen.add(layoutKey(input, output, reagents))) continue;
            // The native factory adds to JEI's shared step graph, which has no edge removal.
            // Keep wrapper stacks separate from the copies used to match future focuses.
            IRecipeWrapper wrapper = factory.createBrewingRecipe(row.reagents(), row.input(), row.output());
            fresh.add(new Display(input, output, reagents, wrapper));
            recipes.add(wrapper);
        }
        indexed = next;
        displays = Collections.unmodifiableList(fresh);
        wrappers = Collections.unmodifiableList(recipes);
    }

    private static List<NBTTagCompound> layoutKey(ItemStack input, ItemStack output, List<ItemStack> reagents) {
        // Per-ID rows can share a layout. JEI wrapper equality ignores custom potion contents,
        // so key on the exact displayed stacks, including the ordered reagent alternatives.
        List<NBTTagCompound> key = new ArrayList<>(reagents.size() + 2);
        key.add(input.serializeNBT());
        key.add(output.serializeNBT());
        for (ItemStack reagent : reagents) key.add(reagent.serializeNBT());
        return key;
    }

    private static final class Display {
        final ItemStack input;
        final ItemStack output;
        final List<ItemStack> reagents;
        final IRecipeWrapper wrapper;

        Display(ItemStack input, ItemStack output, List<ItemStack> reagents, IRecipeWrapper wrapper) {
            this.input = input;
            this.output = output;
            this.reagents = reagents;
            this.wrapper = wrapper;
        }
    }
}
