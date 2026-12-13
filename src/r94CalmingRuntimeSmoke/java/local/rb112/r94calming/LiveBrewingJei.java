package local.rb112.r94calming;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import mezz.jei.Internal;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeWrapper;
import mezz.jei.api.recipe.VanillaRecipeCategoryUid;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.ingredients.Ingredients;
import mezz.jei.plugins.vanilla.brewing.BrewingRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiBrewingStand;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static local.rb112.r94calming.NativeBrewer.*;
import static local.rb112.r94calming.R94CalmingRuntime.require;
import static mezz.jei.api.recipe.IFocus.Mode.INPUT;
import static mezz.jei.api.recipe.IFocus.Mode.OUTPUT;

/** Read the installed runtime and one real, focused JEI screen. Never register a wrapper or build a mock layout. */
final class LiveBrewingJei {
    private static final String BREWING = VanillaRecipeCategoryUid.BREWING;
    private final IRecipeRegistry registry;
    private final IRecipeCategory<?> category;
    private final ItemStack honey;
    private final ItemStack splashAwkward = potion(Items.SPLASH_POTION, AWKWARD);
    private final ItemStack splashCalming = potion(Items.SPLASH_POTION, CALM);
    private final GuiBrewingStand parent;
    private final Field layouts;
    final RecipesGui screen;

    LiveBrewingJei(Item item, GuiBrewingStand parent) throws ReflectiveOperationException {
        this.parent = parent;
        honey = new ItemStack(item);
        IJeiRuntime runtime = Internal.getRuntime();
        require(runtime != null && runtime.getRecipesGui() instanceof RecipesGui, "missing live JEI 4 runtime/screen");
        screen = (RecipesGui) runtime.getRecipesGui();
        registry = runtime.getRecipeRegistry();
        category = registry.getRecipeCategory(BREWING);
        require(category != null, "missing native Brewing category");
        layouts = RecipesGui.class.getDeclaredField("recipeLayouts");
        layouts.setAccessible(true);
    }

    JsonObject queryAndOpen(Minecraft mc) {
        List<Row> honeyUses = rows(INPUT, honey, true);
        List<Row> standUses = rows(INPUT, new ItemStack(Items.BREWING_STAND), true);
        List<ItemStack> reagents = Arrays.asList(new ItemStack(Items.GUNPOWDER), new ItemStack(Items.DRAGON_BREATH), new ItemStack(Items.REDSTONE));
        List<List<Row>> reagentUses = new ArrayList<>();
        for (ItemStack item : reagents) reagentUses.add(rows(INPUT, item, true));

        JsonArray forms = new JsonArray();
        int negativePairs = 0;
        for (Item form : Arrays.asList(Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            ItemStack awkward = potion(form, AWKWARD), calming = potion(form, CALM);
            require(count(honeyUses, awkward, honey, calming) == 1 && count(standUses, awkward, honey, calming) == 1
                            && count(rows(INPUT, awkward, true), awkward, honey, calming) == 1
                            && count(rows(OUTPUT, calming, true), awkward, honey, calming) == 1,
                    "missing/duplicate live Brewing honey edge for " + form.getRegistryName());
            forms.add(form.getRegistryName().toString());
            for (String type : Arrays.asList(CALM, LONG)) {
                ItemStack input = potion(form, type);
                List<Row> potionUses = rows(INPUT, input, false);
                for (int i = 0; i < reagents.size(); i++) {
                    ItemStack reagent = reagents.get(i);
                    require(count(potionUses, input, reagent, null) == 0 && count(reagentUses.get(i), input, reagent, null) == 0,
                            "unexpected live JEI follow-on for " + type + '/' + form.getRegistryName() + " + " + reagent.getItem().getRegistryName());
                    ++negativePairs;
                }
            }
        }
        require(count(reagentUses.get(0), potion(Items.POTIONITEM, AWKWARD), reagents.get(0), splashAwkward) == 1
                        && count(reagentUses.get(1), splashAwkward, reagents.get(1), potion(Items.LINGERING_POTION, AWKWARD)) == 1,
                "vanilla JEI awkward carrier controls missing");

        IFocus<ItemStack> focus = registry.createFocus(OUTPUT, splashCalming);
        List<IRecipeCategory> categories = registry.getRecipeCategories(focus);
        require(categories.size() == 1 && BREWING.equals(categories.get(0).getUid()), "splash calming did not focus only the native Brewing category");
        screen.show(focus);
        require(mc.currentScreen == screen && screen.getParentScreen() == parent, "JEI did not open over the real brewing stand");
        JsonObject proof = new JsonObject();
        proof.add("honey_uses_stand_uses_awkward_uses_calming_recipes", forms);
        proof.addProperty("absent_follow_on_pairs", negativePairs);
        proof.addProperty("awkward_carrier_controls", 2);
        proof.addProperty("display_focus", splashCalming.serializeNBT().toString());
        return proof;
    }

    JsonObject drawnLayout() throws IllegalAccessException {
        require(screen.getParentScreen() == parent, "changed native JEI parent");
        for (Object entry : (List<?>) layouts.get(screen)) {
            RecipeLayout layout = (RecipeLayout) entry;
            if (!BREWING.equals(layout.getRecipeCategory().getUid())) continue;
            Map<Integer, ? extends IGuiIngredient<ItemStack>> slots = layout.getItemStacks().getGuiIngredients();
            require(slots.size() == 5, "wrong stock JEI Brewing layout size");
            JsonArray state = new JsonArray();
            for (int i = 0; i < 5; i++) {
                IGuiIngredient<ItemStack> slot = slots.get(i);
                require(slot != null && slot.isInput() == (i < 4), "wrong real Brewing layout slot " + i);
                ItemStack shown = slot.getDisplayedIngredient();
                if (i == 3) {
                    require(contains(slot.getAllIngredients(), honey) && shown != null && contains(slot.getAllIngredients(), shown),
                            "native JEI reagent slot does not offer the real FFD honey");
                } else {
                    ItemStack expected = i == 4 ? splashCalming : splashAwkward;
                    require(slot.getAllIngredients().size() == 1 && shown != null && equal(shown, expected),
                            "wrong displayed potion in native JEI slot " + i);
                }
                state.add(shown.serializeNBT().toString());
            }
            JsonObject result = new JsonObject();
            result.add("drawn_slots_nbt", state);
            result.addProperty("ffd_honey_offered", true);
            return result;
        }
        return null;
    }

    private List<Row> rows(IFocus.Mode mode, ItemStack query, boolean brewingRequired) {
        IFocus<ItemStack> focus = registry.createFocus(mode, query);
        if (brewingRequired) require(registry.getRecipeCategories(focus).stream().anyMatch(c -> BREWING.equals(c.getUid())),
                "no live Brewing category for " + query.serializeNBT());
        List<Row> result = new ArrayList<>();
        for (IRecipeWrapper wrapper : registry.getRecipeWrappers(category, focus)) {
            if (!(wrapper instanceof BrewingRecipeWrapper)) continue;
            Ingredients values = new Ingredients();
            wrapper.getIngredients(values);
            List<List<ItemStack>> inputs = values.getInputs(VanillaTypes.ITEM), outputs = values.getOutputs(VanillaTypes.ITEM);
            require(inputs.size() == 4 && outputs.size() == 1, "wrong JEI native wrapper shape");
            result.add(new Row(inputs.get(0), inputs.get(3), outputs.get(0)));
        }
        return result;
    }

    private static int count(List<Row> rows, ItemStack input, ItemStack reagent, ItemStack output) {
        int matches = 0;
        for (Row row : rows) {
            if (contains(row.bottles, input) && contains(row.reagents, reagent)
                    && (output == null || contains(row.outputs, output))) ++matches;
        }
        return matches;
    }

    private static boolean contains(List<ItemStack> stacks, ItemStack expected) {
        return stacks.stream().anyMatch(stack -> equal(stack, expected));
    }

    private static final class Row {
        private final List<ItemStack> bottles, reagents, outputs;
        Row(List<ItemStack> bottles, List<ItemStack> reagents, List<ItemStack> outputs) {
            this.bottles = bottles;
            this.reagents = reagents;
            this.outputs = outputs;
        }
    }
}
