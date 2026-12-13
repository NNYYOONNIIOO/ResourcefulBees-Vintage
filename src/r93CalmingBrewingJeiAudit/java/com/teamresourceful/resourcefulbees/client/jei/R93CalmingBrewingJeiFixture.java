package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.R93CalmingBrewingTagPacketFixture;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.R93CalmingBrewingJeiBootstrap;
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
import mezz.jei.ingredients.Ingredients;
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
import net.minecraft.potion.PotionUtils;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.oredict.OreDictionary;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static mezz.jei.api.recipe.IFocus.Mode.INPUT;
import static mezz.jei.api.recipe.IFocus.Mode.OUTPUT;

/** Queries pinned JEI 4's real scanner, registry, native wrapper graph, and native five-slot layout. */
public final class R93CalmingBrewingJeiFixture {
    private static final String BREWING = VanillaRecipeCategoryUid.BREWING;
    private static final String HONEY_ORE = "bottleHoney";

    public static void main(String[] args) throws Exception {
        ItemStack honey = R93CalmingBrewingJeiBootstrap.bootstrap();
        ItemStack oreOnly = new ItemStack(Items.APPLE);
        ItemStack alternate = new ItemStack(Items.FISH, 1, 1);
        ItemStack otherFish = new ItemStack(Items.FISH, 1, 0);
        ItemStack replacement = new ItemStack(Items.BEETROOT);
        ItemStack station = new ItemStack(Items.BREWING_STAND);
        ItemStack wart = new ItemStack(Items.NETHER_WART);
        OreDictionary.registerOre(HONEY_ORE, oreOnly);
        OreDictionary.registerOre(HONEY_ORE, new ItemStack(Items.FISH, 1, OreDictionary.WILDCARD_VALUE));
        R93CalmingBrewingTagPacketFixture.publishServerOnly(oreOnly);
        R93CalmingBrewingTagPacketFixture.accept();

        List<Item> forms = Arrays.asList(Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION);
        List<ItemStack> awkward = forms.stream().map(form -> CalmingContent.potionStack(form, PotionTypes.AWKWARD)).collect(Collectors.toList());
        List<ItemStack> calming = forms.stream().map(form -> CalmingContent.potionStack(form, CalmingContent.NORMAL)).collect(Collectors.toList());
        ItemStack artificial = CalmingContent.potionStack(Items.GLASS_BOTTLE, PotionTypes.AWKWARD);
        ItemStack arrow = CalmingContent.potionStack(Items.TIPPED_ARROW, PotionTypes.AWKWARD);
        ItemStack water = CalmingContent.potionStack(PotionTypes.WATER);
        ItemStack redstone = new ItemStack(Items.REDSTONE);
        ItemStack downstreamOutput = CalmingContent.potionStack(CalmingContent.LONG);
        // This is a graph witness, not a Resourceful Bees recipe. The shipped rules have no such row.
        BrewingRecipeRegistry.addRecipe(calming.get(0), redstone, downstreamOutput);

        SubtypeRegistry subtypes = new SubtypeRegistry();
        new VanillaPlugin().registerItemSubtypes(subtypes);
        StackHelper stacks = new StackHelper(subtypes);
        Internal.setStackHelper(stacks);
        IngredientBlacklistInternal blacklist = new IngredientBlacklistInternal();
        ModIngredientRegistration registration = new ModIngredientRegistration();
        List<ItemStack> itemStacks = new ArrayList<>(Arrays.asList(honey, oreOnly, alternate, otherFish, replacement, station,
                wart, water, redstone, new ItemStack(Items.GUNPOWDER), new ItemStack(Items.DRAGON_BREATH), downstreamOutput,
                artificial, arrow));
        itemStacks.addAll(awkward);
        itemStacks.addAll(calming);
        registration.register(VanillaTypes.ITEM, itemStacks, new ItemStackHelper(stacks), new ItemStackRenderer());
        registration.register(VanillaTypes.FLUID, Collections.emptyList(), new FluidStackHelper(), new FluidStackRenderer());
        IngredientRegistry ingredients = registration.createIngredientRegistry(ForgeModIdHelper.getInstance(), blacklist);
        Internal.setIngredientRegistry(ingredients);
        IngredientFilter filter = new IngredientFilter(blacklist);
        Internal.setIngredientFilter(filter);
        MinecraftForge.EVENT_BUS.unregister(filter); // No live GUI event dispatch in this fixture.
        GuiHelper gui = new GuiHelper(ingredients, new Textures(new JeiTextureMap("textures")));
        JeiHelpers helpers = new JeiHelpers(gui, ingredients, blacklist, stacks);
        Internal.setHelpers(helpers);

        BrewingRecipeCategory category = new BrewingRecipeCategory(gui);
        ModRegistry mod = new ModRegistry(helpers, ingredients);
        mod.addRecipeCategories(category);
        List<BrewingRecipeWrapper> scanned = BrewingRecipeMaker.getBrewingRecipes(ingredients);
        check(calmingRows(scanned).isEmpty(), "native scanner skipped the plain Forge recipe (no duplicate or ore-only row)");
        mod.addRecipes(scanned, BREWING);
        mod.addRecipeCatalyst(station, BREWING); // The vanilla plugin's catalyst, not a second custom registration.
        if (args.length == 0) CalmingBrewingJeiRecipes.register(mod);
        IRecipeRegistry registry = mod.createRecipeRegistry(ingredients);
        Fixture fixture = new Fixture(registry, category);

        int nativeCount = fixture.all().size();
        check(nativeCount == scanned.size() && nativeCount > 1, "all native controls remain listed");
        check(!fixture.focused(INPUT, wart).isEmpty(), "vanilla wart Uses control");
        BrewingRecipeWrapper downstream = only(fixture.focused(OUTPUT, downstreamOutput), "the downstream witness");
        fixture.empty(honey, station, awkward, calming, nativeCount);
        check(downstream.getBrewingSteps() == Integer.MAX_VALUE, "first empty snapshot did not create a potion edge");

        R93CalmingBrewingTagPacketFixture.accept(honey, alternate);
        // Read this native row before opening a calming row. A new Brewing query prepares the graph.
        check(only(fixture.focused(OUTPUT, downstreamOutput), "the downstream witness remains listed") == downstream,
                "the downstream wrapper is unchanged");
        int firstDownstreamSteps = downstream.getBrewingSteps();
        List<BrewingRecipeWrapper> first = fixture.populated(station, awkward, calming, nativeCount, honey, alternate);
        check(firstDownstreamSteps == 3, "a downstream query sees the three-step path before a calming row is queried");
        check(fixture.focused(INPUT, honey.copy().setStackDisplayName("still a member")).equals(first), "named honey Uses");
        fixture.noCategory(INPUT, oreOnly);
        fixture.noCategory(INPUT, otherFish);
        fixture.noCategory(INPUT, replacement);
        fixture.noCategory(INPUT, artificial);
        fixture.noCategory(INPUT, arrow);
        fixture.noCategory(OUTPUT, CalmingContent.potionStack(Items.GLASS_BOTTLE, CalmingContent.NORMAL));
        fixture.noCategory(OUTPUT, CalmingContent.potionStack(Items.TIPPED_ARROW, CalmingContent.NORMAL));
        check(calmingRows(fixture.focused(INPUT, water)).isEmpty(), "water Uses does not return calming");
        Map<Integer, ? extends IGuiIngredient<ItemStack>> oldLayout = fixture.slots(first.get(0), calming.get(0));

        R93CalmingBrewingTagPacketFixture.accept(replacement);
        List<BrewingRecipeWrapper> second = fixture.populated(station, awkward, calming, nativeCount, replacement);
        check(first.get(0) != second.get(0), "new snapshot yields new wrappers");
        fixture.noCategory(INPUT, honey);
        fixture.noCategory(INPUT, alternate);
        fixture.noCategory(INPUT, oreOnly);
        check(sameStacks(oldLayout.get(3).getAllIngredients(), Arrays.asList(honey, alternate)), "previous layout is not mutated");

        R93CalmingBrewingTagPacketFixture.accept();
        fixture.empty(replacement, station, awkward, calming, nativeCount);
        fixture.noCategory(INPUT, honey);
        fixture.noCategory(INPUT, oreOnly);
        check(downstream.getBrewingSteps() == 3, "pinned JEI keeps the unavailable shared edge after the rows disappear");
        R93CalmingBrewingTagPacketFixture.accept(honey);
        fixture.populated(station, awkward, calming, nativeCount, honey);
        fixture.noCategory(INPUT, replacement);
        System.out.println("PASS: packet-driven native Brewing Recipes/Uses/catalyst, three layouts, no stale rows, native graph boundary");
    }

    private static List<BrewingRecipeWrapper> calmingRows(List<BrewingRecipeWrapper> wrappers) {
        return wrappers.stream().filter(wrapper -> {
            Ingredients ingredients = new Ingredients();
            wrapper.getIngredients(ingredients);
            return ingredients.getOutputs(VanillaTypes.ITEM).stream().flatMap(List::stream)
                    .anyMatch(stack -> PotionUtils.getPotionFromItem(stack) == CalmingContent.NORMAL);
        }).collect(Collectors.toList());
    }

    private static final class Fixture {
        private final IRecipeRegistry registry;
        private final BrewingRecipeCategory category;

        Fixture(IRecipeRegistry registry, BrewingRecipeCategory category) {
            this.registry = registry;
            this.category = category;
        }

        List<BrewingRecipeWrapper> all() { return registry.getRecipeWrappers(category); }

        List<BrewingRecipeWrapper> focused(IFocus.Mode mode, ItemStack stack) {
            return registry.getRecipeWrappers(category, registry.createFocus(mode, stack));
        }

        void hasCategory(IFocus.Mode mode, ItemStack stack) {
            check(Collections.frequency(registry.getRecipeCategories(registry.createFocus(mode, stack)), category) == 1,
                    "one native Brewing category for " + mode + " " + stack);
        }

        void noCategory(IFocus.Mode mode, ItemStack stack) {
            check(!registry.getRecipeCategories(registry.createFocus(mode, stack)).contains(category) && focused(mode, stack).isEmpty(),
                    "no native Brewing focus for " + mode + " " + stack);
        }

        List<BrewingRecipeWrapper> populated(ItemStack stand, List<ItemStack> inputs, List<ItemStack> outputs, int nativeCount,
                                            ItemStack... reagents) {
            List<BrewingRecipeWrapper> result = new ArrayList<>();
            for (int i = 0; i < inputs.size(); i++) {
                ItemStack output = outputs.get(i);
                BrewingRecipeWrapper wrapper = only(focused(OUTPUT, output), "calming Recipes at form " + i);
                hasCategory(OUTPUT, output);
                hasCategory(INPUT, inputs.get(i));
                check(calmingRows(focused(INPUT, inputs.get(i))).equals(Collections.singletonList(wrapper)),
                        "awkward Uses only the matching form " + i);
                check(wrapper.getBrewingSteps() == i + 2, "native step count at form " + i + ": " + wrapper.getBrewingSteps());
                Map<Integer, ? extends IGuiIngredient<ItemStack>> slots = slots(wrapper, output);
                check(slots.size() == 5, "native five-slot layout");
                for (int j = 0; j < 3; j++) {
                    check(slots.get(j).isInput() && sameStacks(slots.get(j).getAllIngredients(), Collections.singletonList(inputs.get(i))),
                            "awkward potion in native bottle slot " + j);
                }
                check(slots.get(3).isInput() && sameStacks(slots.get(3).getAllIngredients(), Arrays.asList(reagents)),
                        "native reagent slot advertises only the accepted packet in order");
                check(!slots.get(4).isInput() && sameStacks(slots.get(4).getAllIngredients(), Collections.singletonList(output)),
                        "native output slot preserves the bottle form");
                result.add(wrapper);
            }
            List<BrewingRecipeWrapper> all = all();
            check(all.size() == nativeCount + 3 && calmingRows(all).equals(result), "unfiltered Brewing has exactly three new rows");
            hasCategory(INPUT, stand);
            check(calmingRows(focused(INPUT, stand)).equals(result) && focused(INPUT, stand).size() == all.size(),
                    "native Brewing Stand Uses combines static and dynamic rows once each");
            for (ItemStack reagent : reagents) {
                hasCategory(INPUT, reagent);
                check(calmingRows(focused(INPUT, reagent)).equals(result), "advertised reagent Uses all three forms: " + reagent);
            }
            return result;
        }

        void empty(ItemStack reagent, ItemStack stand, List<ItemStack> inputs, List<ItemStack> outputs, int nativeCount) {
            noCategory(INPUT, reagent);
            for (ItemStack input : inputs) check(calmingRows(focused(INPUT, input)).isEmpty(), "empty tag rejects awkward Uses");
            for (ItemStack output : outputs) noCategory(OUTPUT, output);
            hasCategory(INPUT, stand);
            check(all().size() == nativeCount && focused(INPUT, stand).size() == nativeCount
                    && calmingRows(focused(INPUT, stand)).isEmpty(), "only native controls remain at empty tag");
        }

        Map<Integer, ? extends IGuiIngredient<ItemStack>> slots(BrewingRecipeWrapper wrapper, ItemStack output) {
            IRecipeLayout layout = registry.createRecipeLayoutDrawable(category, wrapper, registry.createFocus(OUTPUT, output));
            check(layout != null, "pinned native category accepts the wrapper");
            return layout.getItemStacks().getGuiIngredients();
        }
    }

    private static <T> T only(List<T> rows, String what) {
        check(rows.size() == 1, what + ": expected one wrapper, found " + rows.size());
        return rows.get(0);
    }

    private static boolean sameStacks(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!ItemStack.areItemStacksEqual(a.get(i), b.get(i))) return false;
        return true;
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
