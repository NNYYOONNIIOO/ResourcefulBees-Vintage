package com.teamresourceful.resourcefulbees.registry;

import mezz.jei.Internal;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.VanillaRecipeCategoryUid;
import mezz.jei.gui.GuiHelper;
import mezz.jei.gui.textures.JeiTextureMap;
import mezz.jei.gui.textures.Textures;
import mezz.jei.ingredients.IngredientBlacklistInternal;
import mezz.jei.ingredients.IngredientFilter;
import mezz.jei.ingredients.IngredientRegistry;
import mezz.jei.plugins.vanilla.VanillaPlugin;
import mezz.jei.plugins.vanilla.brewing.BrewingRecipeCategory;
import mezz.jei.plugins.vanilla.brewing.BrewingRecipeMaker;
import mezz.jei.plugins.vanilla.brewing.BrewingRecipeWrapper;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackHelper;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackRenderer;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackHelper;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackRenderer;
import mezz.jei.runtime.JeiHelpers;
import mezz.jei.runtime.SubtypeRegistry;
import mezz.jei.startup.ForgeModIdHelper;
import mezz.jei.startup.ModIngredientRegistration;
import mezz.jei.startup.ModRegistry;
import mezz.jei.startup.StackHelper;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.oredict.OreDictionary;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.registry.R92CalmingBrewingForgeFixture.check;
import static com.teamresourceful.resourcefulbees.registry.R92CalmingBrewingForgeFixture.potion;

/** Exercises the pinned JEI 4 brewing scanner, native registry focus, and native layout, without rendering. */
public final class R92CalmingBrewingJeiFixture {
    public static void main(String[] args) throws ReflectiveOperationException {
        ItemStack honey = R92CalmingBrewingForgeFixture.bootstrap();
        R92CalmingBrewingForgeFixture.registerCalming();
        ItemStack extra = new ItemStack(Items.APPLE);
        OreDictionary.registerOre("bottleHoney", extra); // After Forge brew registration, before JEI's scan.
        ItemStack wildcardOnlyFish = new ItemStack(Items.FISH, 1, 1);
        OreDictionary.registerOre("bottleHoney", new ItemStack(Items.FISH, 1, OreDictionary.WILDCARD_VALUE));
        ItemStack awkward = potion(Items.POTIONITEM, PotionTypes.AWKWARD);
        ItemStack water = potion(Items.POTIONITEM, PotionTypes.WATER);
        ItemStack calming = potion(Items.POTIONITEM, CalmingContent.NORMAL);
        ItemStack wart = new ItemStack(Items.NETHER_WART);
        SubtypeRegistry subtypes = new SubtypeRegistry();
        new VanillaPlugin().registerItemSubtypes(subtypes);
        StackHelper stacks = new StackHelper(subtypes);
        Internal.setStackHelper(stacks);
        IngredientBlacklistInternal blacklist = new IngredientBlacklistInternal();
        ModIngredientRegistration registration = new ModIngredientRegistration();
        registration.register(VanillaTypes.ITEM, Arrays.asList(honey, extra, wildcardOnlyFish, awkward, water, calming, wart),
                new ItemStackHelper(stacks), new ItemStackRenderer());
        // RecipeLayout always creates a fluid ingredient group, even for these item-only slots.
        registration.register(VanillaTypes.FLUID, Collections.emptyList(), new FluidStackHelper(), new FluidStackRenderer());
        IngredientRegistry ingredients = registration.createIngredientRegistry(ForgeModIdHelper.getInstance(), blacklist);
        Internal.setIngredientRegistry(ingredients);
        // Set the normal JEI filter without attaching GUI event listeners that require FML class transformers.
        Field filter = Internal.class.getDeclaredField("ingredientFilter");
        filter.setAccessible(true);
        filter.set(null, new IngredientFilter(blacklist));
        GuiHelper gui = new GuiHelper(ingredients, new Textures(new JeiTextureMap("textures")));
        JeiHelpers helpers = new JeiHelpers(gui, ingredients, blacklist, stacks);
        Internal.setHelpers(helpers);

        BrewingRecipeCategory category = new BrewingRecipeCategory(gui);
        ModRegistry mod = new ModRegistry(helpers, ingredients);
        mod.addRecipeCategories(category);
        // The same scanner/category registration as JEI 4's VanillaPlugin, isolated from other client categories.
        mod.addRecipes(BrewingRecipeMaker.getBrewingRecipes(ingredients), VanillaRecipeCategoryUid.BREWING);
        IRecipeRegistry registry = mod.createRecipeRegistry(ingredients);
        check(!registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, wart)).isEmpty(), "vanilla brewing control");

        IFocus<ItemStack> output = registry.createFocus(IFocus.Mode.OUTPUT, calming);
        List<BrewingRecipeWrapper> recipes = registry.getRecipeWrappers(category, output);
        check(recipes.size() == 1, "expected one native calming Recipes row, found " + recipes.size());
        check(registry.getRecipeCategories(output).contains(category), "calming Recipes exposes the native brewing category");
        BrewingRecipeWrapper wrapper = recipes.get(0);
        check(registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, honey)).contains(wrapper),
                "FFD honey Uses finds the same native calming row");
        check(registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, extra)).contains(wrapper),
                "late OreDictionary alternative Uses finds that same row");
        check(registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, awkward)).contains(wrapper),
                "ordinary awkward Uses finds the calming row");
        for (ItemStack wrong : new ItemStack[]{water, wildcardOnlyFish, potion(Items.SPLASH_POTION, PotionTypes.AWKWARD),
                potion(Items.LINGERING_POTION, PotionTypes.AWKWARD), new ItemStack(Items.GLASS_BOTTLE)}) {
            check(!registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, wrong)).contains(wrapper),
                    "wrong input does not index the calming row: " + wrong);
        }

        IRecipeLayout layout = registry.createRecipeLayoutDrawable(category, wrapper, output);
        check(layout != null, "native brewing layout created");
        Map<Integer, ? extends IGuiIngredient<ItemStack>> slots = layout.getItemStacks().getGuiIngredients();
        check(slots.size() == 5, "native brewing layout defines its three potion slots, reagent slot, and result");
        for (int i = 0; i < 3; i++) {
            List<ItemStack> inputs = slots.get(i).getAllIngredients();
            check(inputs.size() == 1 && ItemStack.areItemStacksEqual(awkward, inputs.get(0)), "only awkward in bottle slot " + i);
        }
        List<ItemStack> alternatives = slots.get(3).getAllIngredients();
        check(alternatives.size() == 2 && contains(alternatives, honey) && contains(alternatives, extra), "native reagent alternatives");
        List<ItemStack> results = slots.get(4).getAllIngredients();
        check(results.size() == 1 && ItemStack.areItemStacksEqual(calming, results.get(0)), "normal calming in native output slot");
        check(results.get(0) != BrewingRecipeRegistry.getOutput(awkward, honey), "real brew does not return the JEI display stack");
        System.out.println("PASS: minecraft.brewing one native wrapper, calming Recipes, FFD and ore-alternative Uses, and native slot layout");
    }

    private static boolean contains(List<ItemStack> stacks, ItemStack expected) {
        return stacks.stream().anyMatch(stack -> ItemStack.areItemStacksEqual(expected, stack));
    }
}
