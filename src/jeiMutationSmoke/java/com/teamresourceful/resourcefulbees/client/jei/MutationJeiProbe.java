package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.ITooltipCallback;
import mezz.jei.api.ingredients.IIngredientRegistry;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.gui.ingredients.GuiIngredient;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.entity.FFDMooshroomData;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Independent development-run probe. Drives JEI without sending physical mouse or keyboard events. */
@Mod(modid = "rbmutationjeiprobe", name = "RB Mutation JEI smoke", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:jei", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = "rbmutationjeiprobe", value = Side.CLIENT)
public final class MutationJeiProbe {
    private static final String[] SCENARIOS = {"coal", "beeper", "brown_mushroom", "dungeon", "yeti"};
    private static final int FRAMES_PER_PAGE = 4;
    private static final long TIMEOUT = TimeUnit.MINUTES.toNanos(3);
    private static final List<String> RESULTS = new ArrayList<>();
    private enum Stage {
        MENU, WAIT_BUNDLED, BUNDLED_PAGES, LEAVE_BUNDLED, WAIT_LOGIN, LOGIN_PAGE,
        WAIT_RELOAD, RELOAD_PAGE, LEAVE_OVERRIDE
    }
    private static Stage stage = Stage.MENU;
    private static long deadline = System.nanoTime() + TIMEOUT;
    private static IIngredientRegistry ingredients;
    private static IJeiRuntime runtime;
    private static IRecipeCategory<MutationRecipe> category;
    private static IntegratedServer server;
    private static Future<?> shutdown;
    private static Future<Integer> reload;
    private static ResourceLocation coalRecipe;
    private static Path recipeFile;
    private static boolean done;
    private static int scenario = -1, frames;

    @JEIPlugin public static final class Observe implements IModPlugin {
        @Override public void register(IModRegistry registry) { ingredients = registry.getIngredientRegistry(); }
        @Override @SuppressWarnings("unchecked") public void onRuntimeAvailable(IJeiRuntime instance) {
            runtime = instance;
            category = instance.getRecipeRegistry().getRecipeCategory(MutationCategory.UID);
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END || done) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (System.nanoTime() - deadline >= 0) throw new AssertionError("Timed out at " + stage);
            switch (stage) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    mc.gameSettings.pauseOnLostFocus = false;
                    coalRecipe = PortContent.coalBeeDefinition().mutation().orElseThrow(AssertionError::new);
                    launchWorld(mc, false);
                    break;
                case WAIT_BUNDLED:
                    if (!ready(mc) || (category != null && !hasCoalTarget(Blocks.STONE.getRegistryName()))) return;
                    verifyRegistry();
                    advance(Stage.BUNDLED_PAGES);
                    mc.displayGuiScreen(new GuiInventory(mc.player));
                    show(0);
                    break;
                case BUNDLED_PAGES:
                    if (!pageCaptured(mc)) return;
                    if (scenario + 1 < SCENARIOS.length) show(scenario + 1);
                    else stopWorld(mc, Stage.LEAVE_BUNDLED);
                    break;
                case LEAVE_BUNDLED:
                    if (backAtMenu(mc)) launchWorld(mc, true);
                    break;
                case WAIT_LOGIN:
                    if (ready(mc) && hasCoalTarget(Fixture.LOGIN.target.id)) showFixture(mc, Fixture.LOGIN, Stage.LOGIN_PAGE);
                    break;
                case LOGIN_PAGE:
                    if (pageCaptured(mc)) reloadWorld(mc);
                    break;
                case WAIT_RELOAD:
                    if (!reload.isDone()) return;
                    if (reload.get() != 1) throw new AssertionError("Server /reload did not succeed");
                    if (ready(mc) && hasCoalTarget(Fixture.RELOAD.target.id)) {
                        require(true, "owner ran /reload successfully on the Minecraft server thread");
                        showFixture(mc, Fixture.RELOAD, Stage.RELOAD_PAGE);
                    }
                    break;
                case RELOAD_PAGE:
                    if (pageCaptured(mc)) stopWorld(mc, Stage.LEAVE_OVERRIDE);
                    break;
                case LEAVE_OVERRIDE:
                    if (backAtMenu(mc) && hasCoalTarget(Blocks.STONE.getRegistryName())) {
                        verifyRestoration();
                        finish(mc, null);
                    }
                    break;
            }
        } catch (Throwable failure) {
            finish(mc, failure);
        }
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) throws IOException {
        if (done || (stage != Stage.BUNDLED_PAGES && stage != Stage.LOGIN_PAGE && stage != Stage.RELOAD_PAGE)
                || event.getGui() != runtime.getRecipesGui() || ++frames != FRAMES_PER_PAGE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            List<RecipeLayout> current = layouts();
            require(!current.isEmpty() && current.get(0).getRecipeCategory().getUid().equals(MutationCategory.UID),
                    "visible GUI selected " + MutationCategory.UID + " for " + pageName());
            RecipeLayout layout = current.get(0);
            if (stage != Stage.BUNDLED_PAGES) {
                capture(mc, screenshot());
                verifyFixtureLayout(mc, layout, stage == Stage.LOGIN_PAGE ? Fixture.LOGIN : Fixture.RELOAD);
                return;
            }
            capture(mc, screenshot());
            if (scenario == 0) {
                layout.draw(mc, layout.getPosX() + MutationCategory.WEIGHT_X + 2, layout.getPosY() + MutationCategory.WEIGHT_Y + 2);
                capture(mc, "mutation-coal-weight.png");
            } else if (scenario == 2) {
                GuiIngredient<?> output = layout.getGuiIngredientUnderMouse(layout.getPosX() + 96, layout.getPosY() + 55);
                Object renderer = field(output, GuiIngredient.class, "ingredientRenderer");
                require(renderer instanceof MutationEntityRenderer, "brown mooshroom uses the variant renderer in the actual GUI");
                Method preview = MutationEntityRenderer.class.getDeclaredMethod("preview", Minecraft.class, EntityIngredient.class);
                preview.setAccessible(true);
                EntityLivingBase entity = (EntityLivingBase) preview.invoke(renderer, mc, output.getDisplayedIngredient());
                require(entity instanceof EntityMooshroom && FFDMooshroomData.isBrown((EntityMooshroom) entity),
                        "rendered entity is a real FFD brown mooshroom");
                layout.draw(mc, layout.getPosX() + 96, layout.getPosY() + 55);
                require(contains(outputTip(output), "Brown mooshroom variant."), "actual entity-slot tooltip describes the variant");
                capture(mc, "mutation-brown_mushroom-tooltip.png");
            } else if (scenario == 3) {
                layout.draw(mc, layout.getPosX() + 96, layout.getPosY() + 55);
                GuiIngredient<?> output = layout.getGuiIngredientUnderMouse(layout.getPosX() + 96, layout.getPosY() + 55);
                require(contains(outputTip(output), "Loot table: minecraft:chests/simple_dungeon"),
                        "actual Dungeon chest slot tooltip names its loot table");
                capture(mc, "mutation-dungeon-loot.png");
            }
        } catch (Throwable failure) {
            finish(mc, failure);
        }
    }

    private static List<String> outputTip(GuiIngredient<?> output) throws ReflectiveOperationException {
        return slotTip(output, 2);
    }

    @SuppressWarnings("unchecked") private static <T> List<String> slotTip(GuiIngredient<T> ingredient, int slot) throws ReflectiveOperationException {
        if (ingredient == null) throw new AssertionError("No JEI ingredient under the pointer at slot " + slot);
        ITooltipCallback<T> tip = (ITooltipCallback<T>) field(ingredient, GuiIngredient.class, "tooltipCallback");
        if (tip == null) throw new AssertionError("JEI did not draw the hovered tooltip at slot " + slot);
        List<String> text = new ArrayList<>();
        tip.onTooltip(slot, ingredient.isInput(), ingredient.getDisplayedIngredient(), text);
        return text;
    }

    private static void capture(Minecraft mc, String name) throws IOException {
        ImageIO.write(ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer()),
                "png", new File(mc.mcDataDir, name));
    }

    @SuppressWarnings("unchecked") private static List<RecipeLayout> layouts() throws ReflectiveOperationException {
        return (List<RecipeLayout>) field(runtime.getRecipesGui(), RecipesGui.class, "recipeLayouts");
    }

    private static void show(int index) throws ReflectiveOperationException {
        scenario = index;
        frames = 0;
        IRecipeRegistry registry = runtime.getRecipeRegistry();
        IFocus<?> focus = index == 3 ? registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Blocks.CHEST))
                : index == 4 ? registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.SNOWBALL))
                : registry.createFocus(IFocus.Mode.INPUT, bee(SCENARIOS[index]));
        show(focus);
    }

    private static void show(IFocus<?> focus) throws ReflectiveOperationException {
        IRecipeRegistry registry = runtime.getRecipeRegistry();
        runtime.getRecipesGui().show(focus);
        RecipesGui gui = (RecipesGui) runtime.getRecipesGui();
        GuiButton next = (GuiButton) field(gui, RecipesGui.class, "nextRecipeCategory");
        Method action = RecipesGui.class.getDeclaredMethod("actionPerformed", GuiButton.class);
        action.setAccessible(true);
        for (int i = 0; i < registry.getRecipeCategories(focus).size(); i++) {
            if (!layouts().isEmpty() && layouts().get(0).getRecipeCategory().getUid().equals(MutationCategory.UID)) return;
            action.invoke(gui, next);
        }
        throw new AssertionError("JEI could not navigate to Mutations using " + focus.getValue());
    }

    private static void advance(Stage next) {
        stage = next;
        frames = 0;
        deadline = System.nanoTime() + TIMEOUT;
    }

    private static boolean ready(Minecraft mc) {
        return runtime != null && mc.world != null && mc.player != null && mc.currentScreen == null;
    }

    private static void launchWorld(Minecraft mc, boolean withOverride) throws IOException {
        Path saves = Files.createDirectories(mc.mcDataDir.toPath().resolve("saves"));
        Path save = Files.createTempDirectory(saves, withOverride ? "RBMutationJeiWorld-" : "RBMutationJei-");
        WorldSettings settings = new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT);
        if (withOverride) {
            Path pack = Files.createDirectories(save.resolve("datapacks/rb_mutation_probe"));
            Files.write(pack.resolve("pack.mcmeta"),
                    "{\"pack\":{\"description\":\"Mutation JEI smoke\",\"min_format\":101,\"max_format\":101}}"
                            .getBytes(StandardCharsets.UTF_8));
            recipeFile = pack.resolve("data").resolve(coalRecipe.getResourceDomain()).resolve("recipe")
                    .resolve(coalRecipe.getResourcePath() + ".json");
            Files.createDirectories(recipeFile.getParent());
            writeFixture(recipeFile, Fixture.LOGIN);
            require(true, "world-only override of " + coalRecipe + " in " + recipeFile);
            settings.enableCommands();
        }
        advance(withOverride ? Stage.WAIT_LOGIN : Stage.WAIT_BUNDLED);
        mc.launchIntegratedServer(save.getFileName().toString(), withOverride ? "RB Mutation JEI Override" : "RB Mutation JEI", settings);
        server = mc.getIntegratedServer();
        if (server == null) throw new IllegalStateException("Integrated world did not start: " + save);
    }

    private static void reloadWorld(Minecraft mc) {
        UUID ownerId = mc.player.getUniqueID();
        IntegratedServer activeServer = server;
        Path file = recipeFile;
        mc.displayGuiScreen(null);
        advance(Stage.WAIT_RELOAD);
        reload = activeServer.callFromMainThread(() -> {
            EntityPlayerMP owner = activeServer.getPlayerList().getPlayerByUUID(ownerId);
            if (owner == null) throw new IllegalStateException("Integrated server owner disconnected before /reload");
            writeFixture(file, Fixture.RELOAD);
            return activeServer.getCommandManager().executeCommand(owner, "/reload");
        });
    }

    private static void stopWorld(Minecraft mc, Stage next) {
        mc.displayGuiScreen(null);
        advance(next);
        // Stop on the server thread while the owner is still connected. Closing its channel first
        // can race vanilla's IntegratedServer shutdown future against the server's last tick.
        shutdown = server.addScheduledTask(server::initiateShutdown);
    }

    private static boolean backAtMenu(Minecraft mc) throws Exception {
        if (!shutdown.isDone()) return false;
        shutdown.get();
        if (!server.isServerStopped()) return false;
        if (mc.getIntegratedServer() != null || mc.world != null) mc.loadWorld(null);
        if (!(mc.currentScreen instanceof GuiMainMenu)) mc.displayGuiScreen(new GuiMainMenu());
        return BeeTraitRuntime.current(true) == null;
    }

    private static void writeFixture(Path file, Fixture fixture) throws IOException {
        JsonObject recipe = new JsonObject();
        recipe.addProperty("type", "resourcefulbees:mutation");
        recipe.addProperty("pollenBaseColor", "#161616");
        recipe.addProperty("pollenTopColor", "#383838");
        JsonObject rule = new JsonObject();
        rule.add("input", action("entity", "type", fixture.target.id, fixture.inputChance));
        JsonArray outputs = new JsonArray();
        for (Outcome outcome : fixture.outputs) {
            JsonObject output = action("block", "id", outcome.block.getRegistryName(), outcome.chance);
            output.addProperty("weight", outcome.weight);
            outputs.add(output);
        }
        rule.add("outputs", outputs);
        JsonArray rules = new JsonArray();
        rules.add(rule);
        recipe.add("mutations", rules);
        Files.write(file, recipe.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JsonObject action(String type, String key, ResourceLocation id, double chance) {
        JsonObject binding = new JsonObject();
        binding.addProperty(key, id.toString());
        JsonObject action = new JsonObject();
        action.addProperty("type", type);
        action.addProperty("chance", chance);
        action.add(type, binding);
        return action;
    }

    private static boolean pageCaptured(Minecraft mc) {
        if (frames < FRAMES_PER_PAGE) return false;
        require(new File(mc.mcDataDir, screenshot()).length() > 5000, "framebuffer saved for " + pageName());
        return true;
    }

    private static List<MutationRecipe> focused(IFocus.Mode mode, Object ingredient) {
        IRecipeRegistry registry = runtime.getRecipeRegistry();
        return registry.getRecipeWrappers(category, registry.createFocus(mode, ingredient));
    }

    private static List<MutationRecipe> coalRows() { return focused(IFocus.Mode.INPUT, bee("coal")); }

    private static boolean hasCoalTarget(ResourceLocation id) {
        return coalRows().stream().anyMatch(row -> row.row.input.decoded.id.equals(id));
    }

    private static boolean isCoal(MutationRecipe recipe) {
        return recipe.row.bee.equals(PortContent.COAL_BEE) && recipe.row.recipe.equals(coalRecipe);
    }

    private static void showFixture(Minecraft mc, Fixture fixture, Stage page) throws ReflectiveOperationException {
        IRecipeRegistry registry = runtime.getRecipeRegistry();
        IFocus<EntityIngredient> target = registry.createFocus(IFocus.Mode.INPUT, fixture.target);
        List<MutationRecipe> coal = coalRows();
        List<MutationRecipe> focused = registry.getRecipeWrappers(category, target);
        require(coal.size() == 2 && focused.size() == 2 && isMutationFocus(target)
                        && ingredients.getAllIngredients(JEICompat.ENTITY).contains(fixture.target),
                fixture + " Coal replacement indexed under its exact entity input");
        double total = fixture.outputs[0].weight + fixture.outputs[1].weight;
        for (int i = 0; i < fixture.outputs.length; i++) {
            Outcome expected = fixture.outputs[i];
            IFocus<ItemStack> output = registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(expected.block));
            List<MutationRecipe> byOutput = registry.getRecipeWrappers(category, output);
            String label = fixture + " " + expected.block.getRegistryName();
            require(matchesFixture(coal.get(i), fixture, expected, total) && matchesFixture(focused.get(i), fixture, expected, total)
                            && byOutput.size() == 1 && matchesFixture(byOutput.get(0), fixture, expected, total)
                            && isMutationFocus(output),
                    label + ": exact typed input/output focus, state and ordered weight " + expected.weight + " / " + total
                            + ", input chance " + fixture.inputChance + ", output chance " + expected.chance);
            require(focused(IFocus.Mode.INPUT, output.getValue()).isEmpty(), label + " is not a mutation input");
        }
        require(focused(IFocus.Mode.OUTPUT, fixture.target).isEmpty(), fixture + " entity is not a mutation output");
        require(focused(IFocus.Mode.INPUT, new ItemStack(Blocks.STONE)).stream().noneMatch(MutationJeiProbe::isCoal)
                        && focused(IFocus.Mode.OUTPUT, new ItemStack(Blocks.COAL_ORE)).stream().noneMatch(MutationJeiProbe::isCoal)
                        && focused(IFocus.Mode.OUTPUT, new ItemStack(Blocks.COBBLESTONE)).stream().noneMatch(MutationJeiProbe::isCoal),
                fixture + " removed Coal's bundled block focuses");
        if (fixture == Fixture.RELOAD) verifyMissing(Fixture.LOGIN);
        advance(page);
        mc.displayGuiScreen(new GuiInventory(mc.player));
        show(fixture == Fixture.LOGIN ? target
                : registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(fixture.outputs[0].block)));
    }

    private static boolean matchesFixture(MutationRecipe recipe, Fixture fixture, Outcome expected, double total) {
        MutationView.Row row = recipe.row;
        return isCoal(recipe) && row.input.decoded.type == ActionType.ENTITY && fixture.target.equals(row.input.entity)
                && row.input.decoded.id.equals(fixture.target.id) && row.input.decoded.registryId().equals(fixture.target.id)
                && row.input.decoded.chance == fixture.inputChance && matchesOutcome(row, expected, total);
    }

    private static boolean matchesOutcome(MutationView.Row row, Outcome expected, double total) {
        return row.output.decoded.type == ActionType.BLOCK && row.output.decoded.id.equals(expected.block.getRegistryName())
                && row.output.decoded.registryId().equals(expected.block.getRegistryName())
                && expected.block.getDefaultState().equals(row.output.decoded.state) && row.output.decoded.chance == expected.chance
                && row.output.decoded.weight == expected.weight && row.totalWeight == total
                && row.selectionShare() == expected.weight / total && row.afterInput() == expected.weight / total * expected.chance;
    }

    private static boolean isMutationFocus(IFocus<?> focus) {
        return runtime.getRecipeRegistry().getRecipeCategories(focus).stream().anyMatch(c -> MutationCategory.UID.equals(c.getUid()));
    }

    private static void verifyFixtureLayout(Minecraft mc, RecipeLayout layout, Fixture fixture) throws ReflectiveOperationException, IOException {
        Outcome first = fixture.outputs[0];
        IFocus<?> focus = layout.getFocus();
        boolean initial = fixture == Fixture.LOGIN;
        require(initial ? focus.getMode() == IFocus.Mode.INPUT && fixture.target.equals(focus.getValue())
                        : focus.getMode() == IFocus.Mode.OUTPUT && isStack(focus.getValue(), first.block),
                fixture + " visible layout kept the exact " + (initial ? "entity input" : "item output") + " focus");
        int x = layout.getPosX(), y = layout.getPosY();
        require(bee("coal").equals(layout.getIngredientUnderMouse(x + 24, y + 15))
                        && fixture.target.equals(layout.getIngredientUnderMouse(x + 23, y + 60))
                        && isStack(layout.getIngredientUnderMouse(x + 97, y + 55), first.block),
                fixture + " visible slots contain Coal Bee, " + fixture.target + " and " + first.block.getRegistryName());
        // JEI 4 attaches the callback to each individual ingredient only when that slot is hovered
        // during draw. Render each hover before reading the callback, just as for the bundled pages.
        layout.draw(mc, x + 23, y + 60);
        List<String> targetTip = slotTip(layout.getGuiIngredientUnderMouse(x + 23, y + 60), 1);
        capture(mc, "mutation-" + pageName() + "-input-tooltip.png");
        layout.draw(mc, x + 97, y + 55);
        List<String> resultTip = outputTip(layout.getGuiIngredientUnderMouse(x + 97, y + 55));
        capture(mc, "mutation-" + pageName() + "-output-tooltip.png");
        require(contains(targetTip, initial ? "Input roll: 25%" : "Input roll: 62.5%")
                        && contains(resultTip, initial ? "3 / 12 (25%)" : "5 / 8 (62.5%)")
                        && contains(resultTip, initial ? "Chance after selection: 50%" : "Chance after selection: 75%"),
                fixture + " visible target and output tooltips describe the replacement's input roll, selection weight and conditional chance");
    }

    private static boolean isStack(Object value, Block block) {
        return value instanceof ItemStack && ItemStack.areItemStacksEqual((ItemStack) value, new ItemStack(block));
    }

    private static void verifyMissing(Fixture fixture) {
        IRecipeRegistry registry = runtime.getRecipeRegistry();
        IFocus<EntityIngredient> target = registry.createFocus(IFocus.Mode.INPUT, fixture.target);
        require(registry.getRecipeWrappers(category, target).isEmpty() && !isMutationFocus(target)
                        && !ingredients.getAllIngredients(JEICompat.ENTITY).contains(fixture.target),
                stage + ": stale " + fixture.target + " removed from the ingredient list and mutation focus index");
        for (Outcome old : fixture.outputs) {
            IFocus<ItemStack> output = registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(old.block));
            require(registry.getRecipeWrappers(category, output).isEmpty() && !isMutationFocus(output),
                    stage + ": stale output focus removed for " + old.block.getRegistryName());
        }
    }

    private static void verifyRestoration() {
        List<MutationRecipe> coal = coalRows();
        require(coal.size() == 2 && runtime.getRecipeRegistry().getRecipeWrappers(category).size() == 50,
                "disconnect restored the bundled Mutation registry without extra world rows");
        Outcome[] bundled = {new Outcome(Blocks.COAL_ORE, 50, 1), new Outcome(Blocks.COBBLESTONE, 50, 1)};
        for (int i = 0; i < bundled.length; i++) {
            MutationView.Row row = coal.get(i).row;
            Outcome expected = bundled[i];
            require(isCoal(coal.get(i)) && row.input.decoded.type == ActionType.BLOCK && row.input.decoded.chance == .75D
                            && Blocks.STONE.getDefaultState().equals(row.input.decoded.state) && matchesOutcome(row, expected, 100)
                            && focused(IFocus.Mode.INPUT, new ItemStack(Blocks.STONE)).stream()
                                    .anyMatch(r -> isCoal(r) && matchesOutcome(r.row, expected, 100))
                            && focused(IFocus.Mode.OUTPUT, new ItemStack(expected.block)).stream()
                                    .anyMatch(r -> isCoal(r) && matchesOutcome(r.row, expected, 100)),
                    "disconnect restored Coal's Stone -> " + expected.block.getRegistryName() + " and both item focuses (75%, 50 / 100)");
        }
        verifyMissing(Fixture.LOGIN);
        verifyMissing(Fixture.RELOAD);
    }

    private enum Fixture {
        LOGIN("minecraft:sheep", .25D, new Outcome(Blocks.LAPIS_BLOCK, 3, .5D), new Outcome(Blocks.DIAMOND_BLOCK, 9, .25D)),
        RELOAD("minecraft:guardian", .625D, new Outcome(Blocks.REDSTONE_BLOCK, 5, .75D), new Outcome(Blocks.MELON_BLOCK, 3, .5D));

        final EntityIngredient target;
        final double inputChance;
        final Outcome[] outputs;

        Fixture(String entityId, double inputChance, Outcome first, Outcome second) {
            target = entity(entityId);
            this.inputChance = inputChance;
            outputs = new Outcome[]{first, second};
        }
    }

    private static final class Outcome {
        final Block block;
        final double weight, chance;

        Outcome(Block block, double weight, double chance) {
            this.block = block;
            this.weight = weight;
            this.chance = chance;
        }
    }

    private static void verifyRegistry() {
        IRecipeRegistry registry = runtime.getRecipeRegistry();
        require(category != null && category.getTitle().equals("Mutations") && category.getIcon() != null
                        && category.getBackground().getWidth() == 117 && category.getBackground().getHeight() == 75,
                "upstream category ID/title and 117x75 background discovered");
        require(registry.getRecipeCatalysts(category).isEmpty(), "no Mutations catalyst (including Bee Box and nest)");
        List<MutationRecipe> all = registry.getRecipeWrappers(category);
        require(all.size() == 50, "actual indexed Mutation rows: " + all.size());
        require(ingredients.getAllIngredients(JEICompat.ENTITY).contains(entity("minecraft:cow"))
                        && ingredients.getAllIngredients(JEICompat.ENTITY).contains(entity("minecraft:mooshroom")),
                "target and output entity ingredients registered in JEI");

        IFocus<EntityIngredient> coal = registry.createFocus(IFocus.Mode.INPUT, bee("coal"));
        List<MutationRecipe> coalRows = registry.getRecipeWrappers(category, coal);
        require(coalRows.size() == 2, "two pinned Coal Bee outcomes");
        MutationRecipe ore = coalRows.get(0);
        IRecipeLayoutDrawable layout = registry.createRecipeLayoutDrawable(category, ore, coal);
        require(bee("coal").equals(layout.getIngredientUnderMouse(24, 15))
                        && ItemStack.areItemsEqual(new ItemStack(Blocks.STONE), (ItemStack) layout.getIngredientUnderMouse(23, 60))
                        && ItemStack.areItemsEqual(new ItemStack(Blocks.COAL_ORE), (ItemStack) layout.getIngredientUnderMouse(97, 55)),
                "real bee, target and output at the three pinned slot coordinates");
        require(contains(ore.getTooltipStrings(56, 36), "50 / 100 (50%)")
                        && contains(ore.getTooltipStrings(56, 36), "Chance after selection: 100%")
                        && contains(ore.getTooltipStrings(47, 70), "Input roll: 75%")
                        && contains(ore.getTooltipStrings(66, 11), "Requires nectar and a calm bee"),
                "input roll, draw share and conditional success are separate; hive is not a requirement");
        require(registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Blocks.COAL_ORE))).contains(ore),
                "inverse Coal Ore focus finds the exact mutation");

        IFocus<FluidStack> lava = registry.createFocus(IFocus.Mode.INPUT, new FluidStack(FluidRegistry.LAVA, 1000));
        MutationRecipe beeper = registry.getRecipeWrappers(category, lava).stream()
                .filter(row -> row.row.bee.equals(bee("beeper").id)).findFirst().orElseThrow(AssertionError::new);
        FluidStack fluid = (FluidStack) registry.createRecipeLayoutDrawable(category, beeper, lava).getIngredientUnderMouse(23, 60);
        require(fluid.getFluid() == FluidRegistry.LAVA && fluid.amount == 1000, "Beeper uses a native JEI lava source display");
        require(all.stream().anyMatch(row -> row.row.bee.equals(bee("netherite").id)
                        && row.row.input.decoded.state.getBlock() == FFDItems.effectiveBlock(FFDBlocks.BLACKSTONE)),
                "Netherite target binds the actual installed FFD blackstone");

        IFocus<EntityIngredient> cow = registry.createFocus(IFocus.Mode.INPUT, entity("minecraft:cow"));
        MutationRecipe brown = registry.getRecipeWrappers(category, cow).stream()
                .filter(row -> row.row.bee.equals(bee("brown_mushroom").id)).findFirst().orElseThrow(AssertionError::new);
        IFocus<EntityIngredient> mooshroom = registry.createFocus(IFocus.Mode.OUTPUT, entity("minecraft:mooshroom"));
        IRecipeLayoutDrawable entityLayout = registry.createRecipeLayoutDrawable(category, brown, cow);
        require(entity("minecraft:cow").equals(entityLayout.getIngredientUnderMouse(23, 60))
                        && entity("minecraft:mooshroom").equals(entityLayout.getIngredientUnderMouse(97, 55))
                        && registry.getRecipeWrappers(category, mooshroom).contains(brown), "entity use and output focus work without an egg");
        require(all.stream().anyMatch(row -> row.row.output.decoded.entityData() != null
                        && row.row.output.decoded.entityData().getBoolean("IsImmuneToZombification")),
                "one or more bound FFD hoglin outputs retain immunity NBT");

        List<MutationRecipe> chest = registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Blocks.CHEST)));
        require(chest.size() == 1 && chest.get(0).row.output.decoded.lootTable.toString().equals("minecraft:chests/simple_dungeon")
                        && chest.get(0).row.afterInput() == .01D, "Dungeon chest keeps its loot table and 1% draw share");
        List<MutationRecipe> snowball = registry.getRecipeWrappers(category, registry.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.SNOWBALL)));
        require(snowball.size() == 1 && snowball.get(0).row.bee.equals(bee("yeti").id)
                        && snowball.get(0).row.output.itemStack().getCount() == 1, "enabled Yeti really displays one snowball");
    }

    private static Object field(Object object, Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static boolean contains(List<String> text, String expected) {
        return text.stream().map(TextFormatting::getTextWithoutFormattingCodes).anyMatch(line -> line.contains(expected));
    }

    private static EntityIngredient bee(String name) { return new EntityIngredient(PortContent.id(name + "_bee")); }
    private static EntityIngredient entity(String id) { return new EntityIngredient(new ResourceLocation(id)); }
    private static String pageName() {
        if (stage == Stage.LOGIN_PAGE) return "world-login";
        if (stage == Stage.RELOAD_PAGE) return "world-reload";
        return SCENARIOS[scenario];
    }

    private static String screenshot() { return "mutation-" + pageName() + ".png"; }

    private static void require(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
        RESULTS.add("PASS: " + message);
    }

    private static void finish(Minecraft mc, Throwable failure) throws IOException {
        done = true;
        if (failure != null) {
            failure.printStackTrace();
            RESULTS.add("FAIL: [" + stage + "] " + failure);
        } else {
            RESULTS.add("PASS: Mutation GUI and world replacement checks complete");
        }
        Files.write(new File(mc.mcDataDir, "mutation-result.txt").toPath(), RESULTS, StandardCharsets.UTF_8);
        mc.shutdown();
    }
}
