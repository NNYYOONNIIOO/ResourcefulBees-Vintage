package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.CraftingItemTagIngredient;
import com.teamresourceful.resourcefulbees.data.WorkbenchTagFixture;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import mezz.jei.Internal;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeRegistryPlugin;
import mezz.jei.api.recipe.IRecipeWrapper;
import mezz.jei.api.recipe.VanillaRecipeCategoryUid;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.wrapper.ICraftingRecipeWrapper;
import mezz.jei.api.recipe.wrapper.IShapedCraftingRecipeWrapper;
import mezz.jei.config.ServerInfo;
import mezz.jei.gui.GuiHelper;
import mezz.jei.gui.textures.JeiTextureMap;
import mezz.jei.gui.textures.Textures;
import mezz.jei.ingredients.IngredientBlacklistInternal;
import mezz.jei.ingredients.IngredientFilter;
import mezz.jei.ingredients.IngredientRegistry;
import mezz.jei.ingredients.Ingredients;
import mezz.jei.plugins.vanilla.crafting.CraftingRecipeCategory;
import mezz.jei.plugins.vanilla.crafting.CraftingRecipeChecker;
import mezz.jei.plugins.vanilla.crafting.ShapedOreRecipeWrapper;
import mezz.jei.plugins.vanilla.crafting.ShapedRecipesWrapper;
import mezz.jei.plugins.vanilla.crafting.ShapelessRecipeWrapper;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackHelper;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackRenderer;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackHelper;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackRenderer;
import mezz.jei.recipes.RecipeRegistry;
import mezz.jei.runtime.JeiHelpers;
import mezz.jei.startup.ForgeModIdHelper;
import mezz.jei.startup.ModIngredientRegistration;
import mezz.jei.startup.ModRegistry;
import mezz.jei.startup.StackHelper;
import mezz.jei.runtime.SubtypeRegistry;
import mezz.jei.transfer.PlayerRecipeTransferHandler;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.crafting.CompoundIngredient;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.IIngredientFactory;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import net.minecraftforge.oredict.ShapedOreRecipe;
import net.minecraftforge.oredict.ShapelessOreRecipe;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Headless: real Forge recipe/packet types and JEI lookup, crafting layout and transfer dry run. */
public final class WorkbenchJeiCompatFixture {
    private static final String UID = VanillaRecipeCategoryUid.CRAFTING;
    private static final String MACHINE_UID = "r91fixture:machine";
    private static final ResourceLocation TAG_FACTORY = new ResourceLocation("resourcefulbees", "item_tag");
    private static final ResourceLocation PLAIN_FACTORY = new ResourceLocation("r91fixture", "flint");
    private static ItemStack a, b, wax, flint, table, stick;

    public static void main(String[] args) throws Exception {
        boolean patched = args.length == 0;
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", true);
        Bootstrap.register();
        a = new ItemStack(Blocks.PLANKS, 1, 0);
        b = new ItemStack(Blocks.PLANKS, 1, 1);
        wax = new ItemStack(Items.FEATHER);
        flint = new ItemStack(Items.FLINT);
        table = new ItemStack(Blocks.CRAFTING_TABLE);
        stick = new ItemStack(Items.STICK);
        WorkbenchTagFixture.accept(a, ItemStack.EMPTY);

        IIngredientFactory factory = new CraftingItemTagIngredient.Factory();
        CraftingHelper.register(TAG_FACTORY, factory);
        CraftingHelper.register(PLAIN_FACTORY, (IIngredientFactory) (context, json) -> Ingredient.fromStacks(flint));
        JsonContext context = new JsonContext("resourcefulbees");
        JsonObject planks = tag("minecraft:planks");
        Ingredient dynamic = CraftingHelper.getIngredient(planks, context);
        Ingredient direct = Ingredient.fromStacks(stick);
        JsonArray choices = new JsonArray();
        choices.add(planks);
        JsonObject plain = new JsonObject();
        plain.addProperty("type", PLAIN_FACTORY.toString());
        choices.add(plain);
        Ingredient compound = CraftingHelper.getIngredient(choices, context);
        check(compound.getClass() == CompoundIngredient.class, "fixture needs Forge's cached OR ingredient");
        check(compound.getMatchingStacks().length == 2, "warm the compound with A + flint");

        IRecipe shaped = register("resourcefulbees:r91_shaped", new ShapedRecipes("", 2, 2,
                slots(dynamic, Ingredient.EMPTY, Ingredient.EMPTY, direct), new ItemStack(Items.BOWL, 2)));
        IRecipe ore = register("resourcefulbees:r91_ore", new ShapedOreRecipe(null, new ItemStack(Items.BRICK), " X", "SX", 'X', dynamic, 'S', stick));
        IRecipe mixed = register("resourcefulbees:r91_mixed", new ShapelessRecipes("", new ItemStack(Items.SHEARS), slots(compound)));
        IRecipe emptyAtStart = register("resourcefulbees:r91_empty", new ShapelessOreRecipe(null,
                slots(CraftingHelper.getIngredient(tag("c:wax"), context)), new ItemStack(Items.PAPER)));
        IRecipe hidden = register("resourcefulbees:r91_hidden", new ShapelessRecipes("", new ItemStack(Items.SUGAR), slots(dynamic)));
        IRecipe frozen = register("resourcefulbees:r91_static", new ShapelessRecipes("", new ItemStack(Items.COMPASS), slots(direct)));
        IRecipe outside = register("r91fixture:outside", new ShapelessRecipes("", new ItemStack(Items.DIAMOND), slots(dynamic)));

        StackHelper stacks = new StackHelper(new SubtypeRegistry());
        Internal.setStackHelper(stacks);
        IngredientBlacklistInternal blacklist = new IngredientBlacklistInternal();
        ModIngredientRegistration registration = new ModIngredientRegistration();
        registration.register(VanillaTypes.ITEM, Arrays.asList(a, b, wax, flint, table, stick), new ItemStackHelper(stacks), new ItemStackRenderer());
        registration.register(VanillaTypes.FLUID, Collections.emptyList(), new FluidStackHelper(), new FluidStackRenderer());
        IngredientRegistry ingredients = registration.createIngredientRegistry(ForgeModIdHelper.getInstance(), blacklist);
        Internal.setIngredientRegistry(ingredients);
        IngredientFilter filter = new IngredientFilter(blacklist);
        Internal.setIngredientFilter(filter);
        // No FML event-transforming loader in this process. Don't dispatch untransformed JEI events.
        MinecraftForge.EVENT_BUS.unregister(filter);
        GuiHelper gui = new GuiHelper(ingredients, new Textures(new JeiTextureMap("textures")));
        JeiHelpers helpers = new JeiHelpers(gui, ingredients, blacklist, stacks);
        Internal.setHelpers(helpers);

        CraftingRecipeCategory crafting = new CraftingRecipeCategory(gui);
        IRecipeCategory<IRecipeWrapper> machineCategory = new IRecipeCategory<IRecipeWrapper>() {
            @Override public String getUid() { return MACHINE_UID; }
            @Override public String getTitle() { return "Unrelated test category"; }
            @Override public String getModName() { return "Fixture"; }
            @Override public IDrawable getBackground() { return gui.createBlankDrawable(1, 1); }
            @Override public void setRecipe(IRecipeLayout layout, IRecipeWrapper recipe, IIngredients slots) {}
        };
        IRecipeWrapper machine = inputs -> {
            inputs.setInput(VanillaTypes.ITEM, a);
            inputs.setOutput(VanillaTypes.ITEM, wax);
        };
        ModRegistry mod = new ModRegistry(helpers, ingredients);
        mod.addRecipeCategories(crafting, machineCategory);
        mod.handleRecipes(ShapedRecipes.class, recipe -> new ShapedRecipesWrapper(helpers, recipe), UID);
        mod.handleRecipes(ShapelessRecipes.class, recipe -> new ShapelessRecipeWrapper<>(helpers, recipe), UID);
        mod.handleRecipes(ShapedOreRecipe.class, recipe -> new ShapedOreRecipeWrapper(helpers, recipe), UID);
        mod.handleRecipes(ShapelessOreRecipe.class, recipe -> new ShapelessRecipeWrapper<>(helpers, recipe), UID);
        mod.addRecipeCatalyst(table, UID);
        mod.addRecipeCatalyst(stick, MACHINE_UID);
        mod.getRecipeTransferRegistry().addRecipeTransferHandler(ContainerWorkbench.class, UID, 1, 9, 10, 36);
        mod.getRecipeTransferRegistry().addRecipeTransferHandler(new PlayerRecipeTransferHandler(helpers.recipeTransferHandlerHelper()), UID);
        mod.addRecipes(Collections.singletonList(machine), MACHINE_UID);
        List<IRecipe> scanned = CraftingRecipeChecker.getValidRecipes(helpers).getLeft();
        check(scanned.contains(shaped) && scanned.contains(ore) && scanned.contains(mixed) && !scanned.contains(emptyAtStart),
                "actual JEI checker accepts A and omits the initially empty tag recipe");
        mod.addRecipes(scanned, UID);
        WorkbenchJeiRecipes plugin = new WorkbenchJeiRecipes(ingredients, stacks);
        if (patched) mod.addRecipeRegistryPlugin(plugin);
        IRecipeRegistry registry = mod.createRecipeRegistry(ingredients);
        IRecipeWrapper original = registry.getRecipeWrapper(shaped, UID);
        IRecipeWrapper originalStatic = registry.getRecipeWrapper(frozen, UID);
        IRecipeWrapper originalOutside = registry.getRecipeWrapper(outside, UID);
        registry.hideRecipe(registry.getRecipeWrapper(hidden, UID), UID);
        IFocus<ItemStack> product = registry.createFocus(IFocus.Mode.OUTPUT, shaped.getRecipeOutput());
        Map<Integer, ItemStack> nativeLayout = grid(registry.createRecipeLayoutDrawable(crafting, original, product));
        check(rows(registry, crafting, IFocus.Mode.INPUT, a, shaped).size() == 1, "native registry indexed A");
        check(rows(registry, crafting, IFocus.Mode.INPUT, b, shaped).isEmpty(), "native registry did not index B");
        if (patched) {
            plugin.attach(registry, CraftingManager.REGISTRY);
            plugin.attach(registry, CraftingManager.REGISTRY); // callbacks must not duplicate rows
        }
        check(rows(registry, crafting, IFocus.Mode.INPUT, a, shaped).size() == 1, "initial A has a single row");
        check(rows(registry, crafting, IFocus.Mode.OUTPUT, emptyAtStart.getRecipeOutput(), emptyAtStart).isEmpty(), "startup-empty output stays absent");
        IRecipeWrapper first = only(rows(registry, crafting, IFocus.Mode.OUTPUT, shaped.getRecipeOutput(), shaped));
        check(sameGrid(nativeLayout, grid(registry.createRecipeLayoutDrawable(crafting, first, product))), "native A shape and output preserved");

        WorkbenchTagFixture.accept(b, wax);
        if (!patched) {
            check(rows(registry, crafting, IFocus.Mode.INPUT, a, shaped).size() == 1, "native red control still returns old A");
            check(rows(registry, crafting, IFocus.Mode.INPUT, b, shaped).isEmpty(), "native red control omits new B");
            System.out.println("NATIVE RED: original JEI registry keeps the startup input map after accepting B");
        }
        check(rows(registry, crafting, IFocus.Mode.INPUT, a, shaped).isEmpty(), "stale A workbench usage");
        IRecipeWrapper next = only(rows(registry, crafting, IFocus.Mode.INPUT, b, shaped));
        check(registry.getRecipeCategories(registry.createFocus(IFocus.Mode.INPUT, b)).contains(crafting), "B discovers the native category");
        check(next instanceof IShapedCraftingRecipeWrapper && ((IShapedCraftingRecipeWrapper) next).getWidth() == 2
                && ((IShapedCraftingRecipeWrapper) next).getHeight() == 2, "rectangular width and height remain native");
        check(registry.getRecipeWrapper(shaped, UID) == original && CraftingManager.REGISTRY.getObject(shaped.getRegistryName()) == shaped,
                "original registry ID and Forge/JEI object lookup remain unchanged");
        only(rows(registry, crafting, IFocus.Mode.OUTPUT, shaped.getRecipeOutput(), shaped));
        only(rows(registry, crafting, IFocus.Mode.INPUT, table, shaped));
        only(rows(registry, crafting, IFocus.Mode.INPUT, stick, shaped));
        only(byId(registry.getRecipeWrappers(crafting), shaped));
        only(rows(registry, crafting, IFocus.Mode.INPUT, b, ore));
        check(rows(registry, crafting, IFocus.Mode.INPUT, a, ore).isEmpty(), "Forge shaped ore usage refreshed too");
        only(rows(registry, crafting, IFocus.Mode.INPUT, wax, emptyAtStart));
        check(!(only(rows(registry, crafting, IFocus.Mode.OUTPUT, emptyAtStart.getRecipeOutput(), emptyAtStart)) instanceof IShapedCraftingRecipeWrapper),
                "startup-empty Forge shapeless recovers without becoming shaped");
        check(rows(registry, crafting, IFocus.Mode.OUTPUT, hidden.getRecipeOutput(), hidden).isEmpty(), "pre-hidden valid recipe is not revived");
        IRecipeWrapper mixedView = only(rows(registry, crafting, IFocus.Mode.INPUT, b, mixed));
        check(rows(registry, crafting, IFocus.Mode.INPUT, a, mixed).isEmpty(), "no stale compound A input");
        check(!(mixedView instanceof IShapedCraftingRecipeWrapper), "shapeless stays shapeless");
        only(rows(registry, crafting, IFocus.Mode.INPUT, flint, mixed));
        Ingredients read = new Ingredients();
        mixedView.getIngredients(read);
        check(read.getInputs(VanillaTypes.ITEM).get(0).stream().anyMatch(stack -> ItemStack.areItemsEqual(stack, b))
                && read.getInputs(VanillaTypes.ITEM).get(0).stream().noneMatch(stack -> ItemStack.areItemsEqual(stack, a)), "compound JEI layout bypasses stale Forge display cache");
        check(ItemStack.areItemsEqual(compound.getMatchingStacks()[0], a), "production does not invalidate Forge's compound cache globally");
        check(only(rows(registry, crafting, IFocus.Mode.INPUT, stick, frozen)) == originalStatic, "unrelated RB workbench wrapper unchanged");
        check(only(rows(registry, crafting, IFocus.Mode.INPUT, a, outside)) == originalOutside, "other namespace untouched");
        check(only(registry.getRecipeWrappers(machineCategory, registry.createFocus(IFocus.Mode.INPUT, a))) == machine, "other category untouched");

        IRecipeLayout current = registry.createRecipeLayoutDrawable(crafting, next, product);
        Map<Integer, ItemStack> nextGrid = grid(current);
        Map<Integer, ItemStack> expectedB = new HashMap<>(nativeLayout);
        expectedB.replaceAll((index, stack) -> ItemStack.areItemsEqual(stack, a) ? b : stack);
        check(sameGrid(expectedB, nextGrid), "fresh vanilla layout uses B at the original grid slot only");
        transferDryRun(registry, crafting, current);
        System.out.println("PASS: A -> B, stable IDs/shape/transfer, catalyst, compound, startup recovery, unrelated rows");

        WorkbenchTagFixture.accept(ItemStack.EMPTY, ItemStack.EMPTY);
        for (IFocus.Mode mode : IFocus.Mode.values()) {
            ItemStack focus = mode == IFocus.Mode.INPUT ? b : shaped.getRecipeOutput();
            check(rows(registry, crafting, mode, focus, shaped).isEmpty(), "empty required tag has no " + mode + " row");
        }
        check(byId(registry.getRecipeWrappers(crafting), shaped).isEmpty() && rows(registry, crafting, IFocus.Mode.INPUT, table, shaped).isEmpty(),
                "empty required tag cannot produce a partially transferable row");
        only(rows(registry, crafting, IFocus.Mode.INPUT, flint, mixed));
        check(sameGrid(nextGrid, grid(current)), "already-created JEI layout is retained even though fresh lookups omit the row");
        for (int reload = 0; reload < 3; reload++) {
            WorkbenchTagFixture.accept(b, wax);
            only(rows(registry, crafting, IFocus.Mode.INPUT, b, shaped));
            only(rows(registry, crafting, IFocus.Mode.INPUT, table, shaped));
            only(byId(registry.getRecipeWrappers(crafting), shaped));
        }
        BeeTraitRuntime.clearClient(); // the existing client disconnect task calls this same method
        check(rows(registry, crafting, IFocus.Mode.INPUT, b, shaped).isEmpty(), "previous connection's B must not survive disconnect");
        check(rows(registry, crafting, IFocus.Mode.INPUT, wax, emptyAtStart).isEmpty(), "previous wax must not survive disconnect");
        WorkbenchTagFixture.accept(a, ItemStack.EMPTY);
        only(rows(registry, crafting, IFocus.Mode.INPUT, a, shaped));
        check(rows(registry, crafting, IFocus.Mode.INPUT, b, shaped).isEmpty(), "same JEI registry now sees the next connection's A only");
        check(only(rows(registry, crafting, IFocus.Mode.INPUT, stick, frozen)) == originalStatic, "static recipe survives lifecycle checks");
        BeeTraitRuntime.clearClient();
        System.out.println("PASS: empty -> restore, repeated lookups, same-registry disconnect and reconnect");
        verifyMachineUses(ingredients, helpers);
    }

    @SuppressWarnings("unchecked")
    private static void verifyMachineUses(IngredientRegistry ingredients, JeiHelpers helpers) throws Exception {
        RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
        RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
        SolidificationContent.registerBlock(blocks);
        GeneratorContent.blocks(blocks);
        FlowHiveContent.blocks(blocks);
        BreederContent.blocks(blocks);
        CentrifugeContent.registerBlocks(blocks);
        SolidificationContent.registerItem(items);
        GeneratorContent.items(items);
        FlowHiveContent.items(items);
        BreederContent.items(items);
        CentrifugeContent.registerItems(items);
        WorldJeiRecipes[] live = new WorldJeiRecipes[1];
        ModRegistry mod = new ModRegistry(helpers, ingredients) {
            @Override public void addRecipeRegistryPlugin(IRecipeRegistryPlugin plugin) {
                if (plugin instanceof WorldJeiRecipes) live[0] = (WorldJeiRecipes) plugin;
                super.addRecipeRegistryPlugin(plugin);
            }
        };
        JEICompat production = new JEICompat();
        production.registerCategories(mod);
        production.register(mod);
        IRecipeRegistry registry = mod.createRecipeRegistry(ingredients);
        IRecipeCategory<IRecipeWrapper> solid = registry.getRecipeCategory(SolidificationCategory.UID);
        IRecipeCategory<IRecipeWrapper> generator = registry.getRecipeCategory(HoneyGenCategory.UID);
        WorkbenchTagFixture.acceptMachines(true);
        live[0].update(BeeTraitRuntime.current(true), false, registry);
        ItemStack chamber = SolidificationCategory.catalyst();
        ItemStack honeyGenerator = HoneyGenCategory.catalyst();
        boolean solidUses = machineUses(registry, solid, chamber, honeyGenerator);
        boolean generatorUses = machineUses(registry, generator, honeyGenerator, chamber);
        check(solidUses && generatorUses, "machine catalyst Uses misses live rows: solid=" + solidUses + ", generator=" + generatorUses);
        check(registry.getRecipeWrappers(solid, registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.GOLD_INGOT))).size() == 1,
                "solidification still resolves its output focus");
        WorkbenchTagFixture.acceptMachines(false);
        live[0].update(BeeTraitRuntime.current(true), false, registry);
        check(registry.getRecipeWrappers(solid, registry.createFocus(IFocus.Mode.INPUT, chamber)).isEmpty()
                        && registry.getRecipeWrappers(generator, registry.createFocus(IFocus.Mode.INPUT, honeyGenerator)).isEmpty(),
                "empty snapshots cannot expose stale machine rows");
        BeeTraitRuntime.clearClient();
        System.out.println("PASS: both machine catalysts expose precisely their live rows; fluid, output, cross-machine and empty controls");
    }

    private static <T extends IRecipeWrapper> boolean machineUses(IRecipeRegistry registry, IRecipeCategory<T> category,
                                                                     ItemStack station, ItemStack otherStation) {
        check(!station.isEmpty() && ((RecipeRegistry) registry).getRecipeCatalysts(category, true).stream()
                .anyMatch(catalyst -> catalyst instanceof ItemStack && ItemStack.areItemsEqual((ItemStack) catalyst, station)),
                "actual Forge machine stack is registered as a JEI catalyst: " + category.getUid());
        List<T> all = registry.getRecipeWrappers(category);
        check(all.size() == 2, "both live fixture rows exist: " + category.getUid());
        IFocus<ItemStack> uses = registry.createFocus(IFocus.Mode.INPUT, station);
        check(registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, otherStation)).isEmpty()
                        && registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.OUTPUT, station)).isEmpty(),
                "catalyst applies only to its own category and Uses mode: " + category.getUid());
        check(registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.INPUT, new FluidStack(FluidRegistry.WATER, 1))).size() == 1,
                "fluid input focus still selects only the matching row: " + category.getUid());
        return registry.getRecipeWrappers(category, uses).equals(all) && registry.getRecipeCategories(uses).contains(category);
    }

    private static void transferDryRun(IRecipeRegistry registry, IRecipeCategory<IRecipeWrapper> crafting, IRecipeLayout layout) {
        ServerInfo.onConnectedToServer(true);
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.setInventorySlotContents(0, a.copy());
        inventory.setInventorySlotContents(1, stick.copy());
        ContainerWorkbench workbench = new ContainerWorkbench(inventory, null, BlockPos.ORIGIN);
        ContainerPlayer player = new ContainerPlayer(inventory, false, null);
        @SuppressWarnings("unchecked")
        IRecipeTransferHandler<ContainerWorkbench> handler = registry.getRecipeTransferHandler(workbench, crafting);
        @SuppressWarnings("unchecked")
        IRecipeTransferHandler<ContainerPlayer> playerHandler = registry.getRecipeTransferHandler(player, crafting);
        check(handler != null && playerHandler instanceof PlayerRecipeTransferHandler, "original JEI transfer handlers still selected");
        check(handler.transferRecipe(workbench, layout, null, false, false) != null, "old A is insufficient for transfer");
        check(playerHandler.transferRecipe(player, layout, null, false, false) != null, "old A is insufficient for player transfer");
        inventory.setInventorySlotContents(0, b.copy());
        check(handler.transferRecipe(workbench, layout, null, false, false) == null, "same workbench handler accepts B");
        check(playerHandler.transferRecipe(player, layout, null, false, false) == null, "same inventory handler accepts B");
        ServerInfo.onConnectedToServer(false);
    }

    private static Map<Integer, ItemStack> grid(IRecipeLayout layout) {
        check(layout != null, "real JEI layout constructed");
        Map<Integer, ItemStack> result = new HashMap<>();
        layout.getItemStacks().getGuiIngredients().forEach((slot, ingredient) -> {
            if (!ingredient.getAllIngredients().isEmpty()) result.put(slot, ingredient.getAllIngredients().get(0));
        });
        return result;
    }

    private static boolean sameGrid(Map<Integer, ItemStack> expected, Map<Integer, ItemStack> actual) {
        return expected.keySet().equals(actual.keySet())
                && expected.entrySet().stream().allMatch(e -> ItemStack.areItemStacksEqual(e.getValue(), actual.get(e.getKey())));
    }

    private static JsonObject tag(String id) {
        JsonObject definition = new JsonObject();
        definition.addProperty("type", TAG_FACTORY.toString());
        definition.addProperty("tag", id);
        return definition;
    }

    private static NonNullList<Ingredient> slots(Ingredient... slots) { return NonNullList.from(Ingredient.EMPTY, slots); }

    private static IRecipe register(String name, IRecipe recipe) {
        ForgeRegistries.RECIPES.register(recipe.setRegistryName(new ResourceLocation(name)));
        return recipe;
    }

    private static List<IRecipeWrapper> rows(IRecipeRegistry registry, IRecipeCategory<IRecipeWrapper> category, IFocus.Mode mode,
                                             ItemStack item, IRecipe recipe) {
        return byId(registry.getRecipeWrappers(category, registry.createFocus(mode, item)), recipe);
    }

    private static List<IRecipeWrapper> byId(List<IRecipeWrapper> rows, IRecipe recipe) {
        return rows.stream().filter(wrapper -> wrapper instanceof ICraftingRecipeWrapper
                && recipe.getRegistryName().equals(((ICraftingRecipeWrapper) wrapper).getRegistryName())).collect(Collectors.toList());
    }

    private static <T> T only(List<T> rows) {
        check(rows.size() == 1, "expected one row, got " + rows.size());
        return rows.get(0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
