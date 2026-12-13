package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BrewingRecipeRuntime;
import com.teamresourceful.resourcefulbees.data.BrewingRecipeView;
import com.teamresourceful.resourcefulbees.data.R95BrewingPacketFixture;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.R93CalmingBrewingJeiBootstrap;
import mezz.jei.Internal;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus.Mode;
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
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionType;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static mezz.jei.api.recipe.IFocus.Mode.INPUT;
import static mezz.jei.api.recipe.IFocus.Mode.OUTPUT;

/** Real JEI 4 registry, native Brewing wrappers and layout, with server-only and accepted packet views. */
public final class R95BrewingDataJeiFixture {
    private static final String BREWING = VanillaRecipeCategoryUid.BREWING;
    private static final ResourceLocation MOVED = new ResourceLocation("trial", "moved/step");
    private final IRecipeRegistry registry;
    private final BrewingRecipeCategory category;
    private final ItemStack stand;

    public static void main(String[] args) throws Exception {
        ItemStack honey = R93CalmingBrewingJeiBootstrap.bootstrap();
        ItemStack stand = new ItemStack(Items.BREWING_STAND);
        ItemStack wart = new ItemStack(Items.NETHER_WART);
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        ItemStack coal = new ItemStack(Items.COAL);
        ItemStack beet = new ItemStack(Items.BEETROOT);
        List<ItemStack> water = forms(PotionTypes.WATER, false);
        List<ItemStack> thick = forms(PotionTypes.THICK, false);
        List<ItemStack> longCalming = forms(CalmingContent.LONG, true);
        List<ItemStack> calming = forms(CalmingContent.NORMAL, false);

        R95BrewingPacketFixture.accept(BrewingRecipeView.EMPTY);
        BrewingRecipeRuntime.Snapshot first = snapshot("water", "charcoal", "{\"potion\":\"resourcefulbees:long_calming\",\"custom_color\":2468}");
        BrewingRecipeRuntime.publish(first);
        check(first.view().rows().size() == 3 && first.view().rows().stream().allMatch(row -> row.id.equals(MOVED)), "all first rows are relocated");
        check(first.view().admits(coal) && first.lookup(water.get(0), coal, null) == null, "server admission is item-only, not a full match");

        List<ItemStack> ingredients = new ArrayList<>(Arrays.asList(honey, stand, wart, charcoal, coal, beet, new ItemStack(Items.GUNPOWDER),
                new ItemStack(Items.DRAGON_BREATH), new ItemStack(Items.GLOWSTONE_DUST)));
        ingredients.addAll(water);
        ingredients.addAll(thick);
        ingredients.addAll(forms(PotionTypes.AWKWARD, false));
        ingredients.addAll(longCalming);
        ingredients.addAll(calming);
        R95BrewingDataJeiFixture test = makeRegistry(ingredients, stand, args.length == 0);
        List<BrewingRecipeWrapper> nativeRows = new ArrayList<>(test.all());
        check(!nativeRows.isEmpty() && !test.focused(INPUT, wart).isEmpty(), "native Brewing controls are indexed");
        test.nativeOnly(nativeRows);
        test.absent(INPUT, charcoal);
        check(!BrewingRecipeRegistry.isValidIngredient(charcoal), "unaccepted server snapshot does not affect client admission");

        R95BrewingPacketFixture.accept(first.view());
        check(BrewingRecipeRegistry.isValidIngredient(charcoal) && BrewingRecipeRegistry.isValidIngredient(coal), "accepted client admission is item-only");
        check(BrewingRecipeRegistry.getOutput(water.get(0), charcoal).isEmpty(), "the client projection is not a match engine");
        List<BrewingRecipeWrapper> before = test.populated(nativeRows, charcoal, water, longCalming);
        test.absent(INPUT, coal);
        test.absent(INPUT, honey);
        test.absent(OUTPUT, CalmingContent.potionStack(CalmingContent.LONG)); // Same potion but no output color.
        Map<Integer, ? extends IGuiIngredient<ItemStack>> oldLayout = test.layout(before.get(0), longCalming.get(0));

        BrewingRecipeRuntime.Snapshot next = snapshot("thick", "beetroot", "\"resourcefulbees:calming\"");
        BrewingRecipeRuntime.publish(next);
        test.absent(INPUT, beet);
        check(test.focused(INPUT, charcoal).equals(before), "server-only replacement leaves the accepted wrappers intact");
        R95BrewingPacketFixture.accept(next.view());
        List<BrewingRecipeWrapper> after = test.populated(nativeRows, beet, thick, calming);
        check(Collections.disjoint(before, after) && !test.all().contains(before.get(0)), "replaced packet removes old wrappers");
        test.absent(INPUT, charcoal);
        test.absent(OUTPUT, longCalming.get(0));
        check(singleStack(oldLayout.get(3), charcoal), "existing layout was not mutated by reload");

        R95BrewingPacketFixture.accept(BrewingRecipeView.EMPTY);
        test.nativeOnly(nativeRows);
        test.absent(INPUT, beet);
        test.absent(OUTPUT, calming.get(0));
        check(!BrewingRecipeRegistry.isValidIngredient(beet) && next.view().admits(beet), "present empty wins over the server view");
        System.out.println("PASS: accepted relocated and replaced RB Brewing rows, real native JEI queries/layout, authoritative empty, and side isolation");

        test.overlappingDisplays(nativeRows, charcoal, beet);
        System.out.println("PASS: fresh Brewing queries collapse only identical RB layouts, including after empty and recovery");
    }

    private void overlappingDisplays(List<BrewingRecipeWrapper> nativeRows, ItemStack charcoal, ItemStack beet) throws IOException {
        String both = "[\"minecraft:charcoal\",\"minecraft:beetroot\"]";
        String plain = "\"resourcefulbees:calming\"";
        Map<ResourceLocation, JsonObject> recipes = withoutBundled();
        recipes.put(new ResourceLocation("trial", "overlap/a"), brew("water", both, plain));
        recipes.put(new ResourceLocation("trial", "overlap/b_color"), brew("water", both,
                "{\"potion\":\"resourcefulbees:calming\",\"custom_color\":2468}"));
        recipes.put(new ResourceLocation("trial", "overlap/c_copy"), brew("water", both, plain));
        recipes.put(new ResourceLocation("trial", "overlap/d_narrow"), brew("water", "\"minecraft:charcoal\"", plain));
        BrewingRecipeView overlap = R95BrewingPacketFixture.prepare(recipes).view();

        R95BrewingPacketFixture.accept(overlap);
        check(BrewingRecipeRuntime.client().rows().size() == 12, "accepted packet still projects all four IDs in three forms");
        // Start with a focused query: no category, layout or catalyst lookup has primed the new view.
        int charcoalUses = focused(INPUT, charcoal).size();
        check(charcoalUses == 9, "fresh overlapping reagent Uses: expected 9, found " + charcoalUses);
        check(hasCategory(INPUT, charcoal) && focused(INPUT, beet).size() == 6, "overlapping reagent choices stay actionable");
        int total = nativeRows.size() + 9;
        check(all().size() == total && all().containsAll(nativeRows), "unfiltered Brewing retains native rows and distinct RB layouts");
        check(focused(INPUT, stand).size() == total && focused(INPUT, stand).containsAll(nativeRows), "catalyst Uses includes the same layouts");

        List<ItemStack> plainOutputs = forms(CalmingContent.NORMAL, false);
        List<ItemStack> coloredOutputs = forms(CalmingContent.NORMAL, true);
        for (int i = 0; i < plainOutputs.size(); i++) {
            ItemStack ordinary = plainOutputs.get(i), colored = coloredOutputs.get(i);
            List<BrewingRecipeWrapper> ordinaryRows = focused(OUTPUT, ordinary);
            List<BrewingRecipeWrapper> coloredRows = focused(OUTPUT, colored);
            check(ordinaryRows.size() == 2 && coloredRows.size() == 1, "distinct outputs and alternative lists at form " + i);
            Map<Integer, ? extends IGuiIngredient<ItemStack>> first = layout(ordinaryRows.get(0), ordinary);
            List<ItemStack> choices = first.get(3).getAllIngredients();
            check(choices.size() == 2 && ItemStack.areItemStacksEqual(choices.get(0), charcoal)
                    && ItemStack.areItemStacksEqual(choices.get(1), beet), "first layout keeps its ordered alternatives");
            check(singleStack(layout(ordinaryRows.get(1), ordinary).get(3), charcoal), "narrower alternative list survives");
            check(singleStack(layout(coloredRows.get(0), colored).get(4), colored), "color variant survives in the native output slot");
        }

        R95BrewingPacketFixture.accept(BrewingRecipeView.EMPTY);
        absent(INPUT, charcoal);
        nativeOnly(nativeRows);
        R95BrewingPacketFixture.accept(overlap);
        check(focused(OUTPUT, coloredOutputs.get(0)).size() == 1 && focused(INPUT, charcoal).size() == 9,
                "a fresh query restores the distinct layouts after empty");
    }

    private static BrewingRecipeRuntime.Snapshot snapshot(String input, String reagent, String output) throws IOException {
        Map<ResourceLocation, JsonObject> recipes = withoutBundled();
        recipes.put(MOVED, brew(input, "\"minecraft:" + reagent + "\"", output));
        return R95BrewingPacketFixture.prepare(recipes);
    }

    private static Map<ResourceLocation, JsonObject> withoutBundled() {
        Map<ResourceLocation, JsonObject> recipes = new LinkedHashMap<>();
        recipes.put(new ResourceLocation("resourcefulbees", "brewing/calming_potion"),
                new JsonParser().parse("{\"type\":\"minecraft:brewing\"}").getAsJsonObject());
        return recipes;
    }

    private static JsonObject brew(String input, String reagent, String output) {
        return new JsonParser().parse("{\"type\":\"resourcefulbees:potion_ingredient_brewing\",\"input\":{\"potions\":\"minecraft:"
                + input + "\"},\"reagent\":" + reagent + ",\"output\":" + output + "}").getAsJsonObject();
    }

    private static R95BrewingDataJeiFixture makeRegistry(List<ItemStack> contents, ItemStack stand, boolean enablePlugin) {
        SubtypeRegistry subtypes = new SubtypeRegistry();
        new VanillaPlugin().registerItemSubtypes(subtypes);
        StackHelper stacks = new StackHelper(subtypes);
        Internal.setStackHelper(stacks);
        IngredientBlacklistInternal blacklist = new IngredientBlacklistInternal();
        ModIngredientRegistration registration = new ModIngredientRegistration();
        registration.register(VanillaTypes.ITEM, contents, new ItemStackHelper(stacks), new ItemStackRenderer());
        registration.register(VanillaTypes.FLUID, Collections.emptyList(), new FluidStackHelper(), new FluidStackRenderer());
        IngredientRegistry ingredients = registration.createIngredientRegistry(ForgeModIdHelper.getInstance(), blacklist);
        Internal.setIngredientRegistry(ingredients);
        IngredientFilter filter = new IngredientFilter(blacklist);
        Internal.setIngredientFilter(filter);
        MinecraftForge.EVENT_BUS.unregister(filter);
        GuiHelper gui = new GuiHelper(ingredients, new Textures(new JeiTextureMap("textures")));
        JeiHelpers helpers = new JeiHelpers(gui, ingredients, blacklist, stacks);
        Internal.setHelpers(helpers);
        BrewingRecipeCategory category = new BrewingRecipeCategory(gui);
        ModRegistry mod = new ModRegistry(helpers, ingredients);
        mod.addRecipeCategories(category);
        mod.addRecipes(BrewingRecipeMaker.getBrewingRecipes(ingredients), BREWING);
        mod.addRecipeCatalyst(stand, BREWING);
        if (enablePlugin) CalmingBrewingJeiRecipes.register(mod);
        return new R95BrewingDataJeiFixture(mod.createRecipeRegistry(ingredients), category, stand);
    }

    private R95BrewingDataJeiFixture(IRecipeRegistry registry, BrewingRecipeCategory category, ItemStack stand) {
        this.registry = registry;
        this.category = category;
        this.stand = stand;
    }

    private List<BrewingRecipeWrapper> all() { return registry.getRecipeWrappers(category); }

    private List<BrewingRecipeWrapper> focused(Mode mode, ItemStack stack) {
        return registry.getRecipeWrappers(category, registry.createFocus(mode, stack));
    }

    private boolean hasCategory(Mode mode, ItemStack stack) {
        return Collections.frequency(registry.getRecipeCategories(registry.createFocus(mode, stack)), category) == 1;
    }

    private void absent(Mode mode, ItemStack stack) {
        check(!registry.getRecipeCategories(registry.createFocus(mode, stack)).contains(category) && focused(mode, stack).isEmpty(),
                "stale Brewing focus: " + mode + " " + stack);
    }

    private void nativeOnly(List<BrewingRecipeWrapper> nativeRows) {
        check(all().equals(nativeRows) && focused(INPUT, stand).equals(nativeRows), "native-only category and catalyst stay intact");
    }

    private List<BrewingRecipeWrapper> populated(List<BrewingRecipeWrapper> nativeRows, ItemStack reagent,
                                                List<ItemStack> inputs, List<ItemStack> outputs) {
        List<BrewingRecipeWrapper> rows = new ArrayList<>(all());
        rows.removeAll(nativeRows);
        check(rows.size() == 3, "accepted RB rows are indexed: expected 3, found " + rows.size());
        check(all().size() == nativeRows.size() + rows.size() && hasCategory(INPUT, stand) && focused(INPUT, stand).containsAll(all())
                && focused(INPUT, stand).size() == all().size(), "real catalyst includes native and RB rows once each");
        check(hasCategory(INPUT, reagent) && focused(INPUT, reagent).equals(rows), "reagent Uses includes all three forms");
        for (int i = 0; i < rows.size(); i++) {
            BrewingRecipeWrapper row = rows.get(i);
            ItemStack input = inputs.get(i), output = outputs.get(i);
            check(hasCategory(OUTPUT, output) && focused(OUTPUT, output).equals(Collections.singletonList(row)), "output Recipes at form " + i);
            check(hasCategory(INPUT, input) && focused(INPUT, input.copy().setStackDisplayName("Named probe")).contains(row), "bottle Uses at form " + i);
            Map<Integer, ? extends IGuiIngredient<ItemStack>> slots = layout(row, output);
            check(slots.size() == 5, "native five-slot layout");
            for (int slot = 0; slot < 3; slot++) check(slots.get(slot).isInput() && singleStack(slots.get(slot), input), "native bottle slot " + slot);
            check(slots.get(3).isInput() && singleStack(slots.get(3), reagent), "native reagent slot");
            check(!slots.get(4).isInput() && singleStack(slots.get(4), output), "native output slot preserves contents and form");
        }
        return rows;
    }

    private Map<Integer, ? extends IGuiIngredient<ItemStack>> layout(BrewingRecipeWrapper row, ItemStack output) {
        return registry.createRecipeLayoutDrawable(category, row, registry.createFocus(OUTPUT, output)).getItemStacks().getGuiIngredients();
    }

    private static List<ItemStack> forms(PotionType type, boolean color) {
        List<ItemStack> result = new ArrayList<>(3);
        for (Item item : Arrays.asList(Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            ItemStack stack = CalmingContent.potionStack(item, type);
            if (color) stack.getTagCompound().setInteger("CustomPotionColor", 2468);
            result.add(stack);
        }
        return result;
    }

    private static boolean singleStack(IGuiIngredient<ItemStack> slot, ItemStack stack) {
        return slot.getAllIngredients().size() == 1 && ItemStack.areItemStacksEqual(slot.getAllIngredients().get(0), stack);
    }

    private static void check(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
}
