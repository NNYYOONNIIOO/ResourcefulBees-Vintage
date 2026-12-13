package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.client.jei.centrifuge.CentrifugeCategory;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.DefaultFlowerDomainChecks;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.proxy.ClientProxy;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.input.IClickedIngredient;
import net.minecraft.block.BlockFlower;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbjeiworldprobe", name = "RB World JEI Smoke", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:jei", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = "rbjeiworldprobe", value = Side.CLIENT)
public final class JeiWorldProbe {
    private static final int FRAMES_PER_PAGE = 3;
    private static final String WORLD = "RBJeiWorldProbe";
    private static final Path PACK = Paths.get("saves", WORLD, "datapacks", "rbjei");
    private static final Path RESULT = Paths.get("jei-world-result.txt");
    private static final EntityIngredient COAL = new EntityIngredient(PortContent.COAL_BEE);
    private static final EntityIngredient QUARTZ = new EntityIngredient(PortContent.id("nether_quartz_bee"));
    private static final EntityIngredient FFD_BEE = new EntityIngredient(FFDEntities.BEE_ID);
    private static final EntityIngredient ENTITY_BEE = new EntityIngredient(PortContent.id("jei_entity_flower_bee"));
    private static final ResourceLocation PIG = new ResourceLocation("minecraft", "pig");
    private static final ResourceLocation COW = new ResourceLocation("minecraft", "cow");
    private static final String CENTRIFUGE_UID = "resourcefulbees:centrifuge";
    private static final ResourceLocation CENTRIFUGE_LOGIN = new ResourceLocation("rbjei", "centrifuge_login");
    private static final ResourceLocation CENTRIFUGE_RELOAD = new ResourceLocation("rbjei", "centrifuge_reloaded");
    private static final ResourceLocation COAL_CENTRIFUGE = PortContent.id("centrifuge/honeycombs/coal_comb_centrifuge");
    private static final int CENTRIFUGE_WIDTH = 134;
    private static final ResourceLocation BREEDING_LOGIN = new ResourceLocation("rbjei", "breeding_login");
    private static final ResourceLocation BREEDING_RELOAD = new ResourceLocation("rbjei", "breeding_reloaded");
    private static final ResourceLocation BUNDLED_NETHERITE = PortContent.id("breeder/wither_bee_diamond_bee_netherite_bee");
    private static final ResourceLocation BUNDLED_DRAGON = PortContent.id("breeder/wither_bee_ender_bee_dragon_bee");
    private static final int BREEDING_WIDTH = 150;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static final boolean REMAINING = Boolean.getBoolean("resourcefulbees.smoke.remainingBeePreviewsV1");
    private enum Stage {
        REMAINING_LOGIN, REMAINING_PREVIEWS, REMAINING_STOP,
        MENU, WAIT_LOGIN, BEE_PREVIEWS, RESOURCE_HOVER, BED_LOGIN, CENTRIFUGE_LOGIN, BREEDING_LOGIN, FLOW_HIVE, WAIT_RELOAD,
        BED_RELOAD, CENTRIFUGE_RELOAD, BREEDING_RELOAD, HIVE, ENTITY_FLOWER, SOLIDIFICATION, HONEY_GENERATOR, WAIT_STOP, WAIT_CLEAR
    }
    private static IJeiRuntime runtime;
    private static BeePreviewChecks beePreviews;
    private static RemainingBeePreviewChecks remaining;
    private static long remainingLoginReady;
    private static Stage stage = Stage.MENU;
    private static int frames;
    private static boolean stopping;
    private static List<String> breedingFeedTooltip = Collections.emptyList();
    private static volatile Throwable serverError;

    @JEIPlugin public static final class Observer implements IModPlugin {
        @Override public void onRuntimeAvailable(IJeiRuntime jei) { runtime = jei; }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END || stopping) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (serverError != null) throw new IllegalStateException("Could not change server fixture", serverError);
            if (System.nanoTime() - DEADLINE >= 0) throw new IllegalStateException("Timed out at JEI world stage " + stage);
            if (REMAINING) {
                tickRemaining(client);
                return;
            }
            if (stage == Stage.MENU && client.currentScreen instanceof GuiMainMenu) {
                require(ForgeRegistries.ENTITIES.containsKey(ENTITY_BEE.id), "Fixture bee did not register: " + ENTITY_BEE.id);
                ScreenshotResourceChecks.verifyFlowerModels(client, DefaultFlowerDomainChecks.verify());
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 3;
                write(PACK.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"JEI smoke\",\"min_format\":101,\"max_format\":101}}");
                worldView(431, "poppy");
                stage = Stage.WAIT_LOGIN;
                client.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
            } else if (stage == Stage.WAIT_LOGIN && client.world != null && client.player != null && client.currentScreen == null && runtime != null) {
                if (!matches(431, BlockFlower.EnumFlowerType.POPPY)) return;
                PollinationChecks.verifyClient(runtime.getRecipeRegistry(), true, BlockFlower.EnumFlowerType.POPPY);
                if (Boolean.getBoolean("resourcefulbees.smoke.beePreviews")) {
                    stage = Stage.BEE_PREVIEWS;
                    beePreviews = new BeePreviewChecks(client, runtime);
                    beePreviews.tick();
                } else showResourceChecks(client);
            } else if (stage == Stage.BEE_PREVIEWS) {
                beePreviews.tick();
                if (beePreviews.finished()) {
                    beePreviews = null;
                    showResourceChecks(client);
                }
            } else if (stage == Stage.RESOURCE_HOVER && client.currentScreen instanceof ScreenshotResourceChecks
                    && ((ScreenshotResourceChecks) client.currentScreen).finished()) {
                showBedPage(client, Stage.BED_LOGIN);
            } else if (stage == Stage.BED_LOGIN && frames >= FRAMES_PER_PAGE) {
                capturePollination(client, "pollination-beds-default");
                stage = Stage.CENTRIFUGE_LOGIN;
                showCentrifuge(client, true);
            } else if (stage == Stage.CENTRIFUGE_LOGIN && frames >= FRAMES_PER_PAGE) {
                stage = Stage.BREEDING_LOGIN;
                FMLLog.log.info("[JEI world smoke] Login Centrifuge row rendered; opening Bee Breeding");
                showBreeding(client, true);
            } else if (stage == Stage.BREEDING_LOGIN && frames >= FRAMES_PER_PAGE) {
                stage = Stage.FLOW_HIVE;
                FMLLog.log.info("[JEI world smoke] Zero-cost Bee Breeding row rendered from the jar output focus with 1 charcoal and a no-consumption tooltip; opening Flow Hive");
                // Water now has Centrifuge results as well. The Flow Hive fluid focus is checked separately.
                showCategory(client, FlowHiveCategory.UID);
            } else if (stage == Stage.FLOW_HIVE && frames >= FRAMES_PER_PAGE) {
                stage = Stage.WAIT_RELOAD;
                FMLLog.log.info("[JEI world smoke] Flow Hive rendered; verifying server tag matching and live reload");
                client.displayGuiScreen(null);
                client.getIntegratedServer().addScheduledTask(() -> {
                    try {
                        WorldServer world = client.getIntegratedServer().getWorld(0);
                        EntityPlayerMP owner = world.getMinecraftServer().getPlayerList().getPlayers().get(0);
                        verifyServerEntityFlowers(world, owner);
                    } catch (Throwable error) { serverError = error; }
                });
            } else if (stage == Stage.WAIT_RELOAD && matches(723, BlockFlower.EnumFlowerType.BLUE_ORCHID)) {
                PollinationChecks.verifyClient(runtime.getRecipeRegistry(), false, BlockFlower.EnumFlowerType.BLUE_ORCHID);
                showBedPage(client, Stage.BED_RELOAD);
            } else if (stage == Stage.BED_RELOAD && frames >= FRAMES_PER_PAGE) {
                capturePollination(client, "pollination-beds-reloaded");
                stage = Stage.CENTRIFUGE_RELOAD;
                showCentrifuge(client, false);
            } else if (stage == Stage.CENTRIFUGE_RELOAD && frames >= FRAMES_PER_PAGE) {
                stage = Stage.BREEDING_RELOAD;
                FMLLog.log.info("[JEI world smoke] Reloaded Centrifuge row rendered; opening Bee Breeding");
                showBreeding(client, false);
            } else if (stage == Stage.BREEDING_RELOAD && frames >= FRAMES_PER_PAGE) {
                stage = Stage.HIVE;
                FMLLog.log.info("[JEI world smoke] Reloaded Bee Breeding row rendered from the child entity output focus; opening Hive");
                showCategory(client, HiveCategory.UID);
            } else if (stage == Stage.HIVE && frames >= FRAMES_PER_PAGE) {
                stage = Stage.ENTITY_FLOWER;
                frames = 0;
                client.displayGuiScreen(new GuiInventory(client.player));
                runtime.getRecipesGui().show(runtime.getRecipeRegistry().createFocus(IFocus.Mode.INPUT, ENTITY_BEE));
            } else if (stage == Stage.ENTITY_FLOWER && frames >= FRAMES_PER_PAGE) {
                stage = Stage.SOLIDIFICATION;
                showCategory(client, SolidificationCategory.UID);
            } else if (stage == Stage.SOLIDIFICATION && frames >= FRAMES_PER_PAGE) {
                stage = Stage.HONEY_GENERATOR;
                showCategory(client, HoneyGenCategory.UID);
            } else if (stage == Stage.HONEY_GENERATOR && frames >= FRAMES_PER_PAGE) {
                stage = Stage.WAIT_STOP;
                client.displayGuiScreen(null);
                FMLLog.log.info("[JEI world smoke] Eleven live recipe pages rendered across login and reload");
                // Schedule shutdown while the channel is still open. Closing the owner first races vanilla's
                // IntegratedServer.initiateShutdown future against the server stopping on owner disconnect.
                net.minecraft.server.MinecraftServer server = client.getIntegratedServer();
                server.addScheduledTask(server::initiateShutdown);
            } else if (stage == Stage.WAIT_STOP && client.getIntegratedServer() != null && client.getIntegratedServer().isServerStopped()) {
                stage = Stage.WAIT_CLEAR;
                if (client.world != null) client.loadWorld(null);
                client.displayGuiScreen(new GuiMainMenu());
            } else if ((stage == Stage.WAIT_STOP || stage == Stage.WAIT_CLEAR)
                    && client.world == null && BeeTraitRuntime.current(true) == null) {
                IRecipeRegistry recipes = runtime.getRecipeRegistry();
                IRecipeCategory<FlowHiveRecipe> flow = category(recipes, FlowHiveCategory.UID);
                List<FlowHiveRecipe> coal = recipes.getRecipeWrappers(flow, recipes.createFocus(IFocus.Mode.INPUT, COAL));
                if (coal.size() != 1 || coal.get(0).output().getFluid() == FluidRegistry.WATER) return;
                require(coal.get(0).output().amount == 250, "Bundled coal honey not restored");
                IRecipeCategory<FlowersRecipe> flower = category(recipes, FlowersCategory.UID);
                require(recipes.getRecipeWrappers(flower, recipes.createFocus(IFocus.Mode.INPUT, ENTITY_BEE)).isEmpty(),
                        "Previous world entity flower leaked into the menu");
                List<FlowHiveRecipe> nativeBee = recipes.getRecipeWrappers(flow, recipes.createFocus(IFocus.Mode.INPUT, FFD_BEE));
                require(nativeBee.size() == 1 && nativeBee.get(0).output().amount == 250
                        && nativeBee.get(0).output().getFluid() == coal.get(0).output().getFluid(),
                        "FFD bee did not return to its original bundled honey row");
                IRecipeCategory<HiveRecipe> hive = category(recipes, HiveCategory.UID);
                require(recipes.getRecipeWrappers(hive, recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.DYE, 1, 4))).isEmpty()
                                && recipes.getRecipeWrappers(hive, recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.PAPER))).isEmpty(),
                        "Previous world Hive rows leaked into the menu");
                require(recipes.getRecipeWrappers(hive, recipes.createFocus(IFocus.Mode.INPUT, COAL)).size() == 8,
                        "Bundled Coal Bee hive and apiary rows not restored");
                assertNoMachineOverrides(recipes);
                assertBundledCentrifuge(recipes);
                assertBundledBreeding(recipes);
                PollinationChecks.verifyClient(recipes, true, null);
                FMLLog.log.info("[JEI world smoke] PASS: original slots, typed focus, Centrifuge pools, Bee Breeding independent visual declarations, weights and chances, machine rates, server entity matching, login, reload and disconnect");
                finish(client, "PASS");
            }
        } catch (Throwable failure) {
            if (REMAINING) failRemaining(client, failure);
            else {
                FMLLog.log.error("[JEI world smoke] stage " + stage, failure);
                finish(client, "FAIL: " + failure);
            }
        }
    }

    private static void tickRemaining(Minecraft client) throws ReflectiveOperationException, IOException {
        if (stage == Stage.MENU && client.currentScreen instanceof GuiMainMenu) {
            require(!Boolean.getBoolean("resourcefulbees.smoke.beePreviews") && !Boolean.getBoolean("resourcefulbees.smoke.zhNames"),
                    "Remaining-bee mode must not run the five-bee/zh-name checks");
            client.gameSettings.pauseOnLostFocus = false;
            client.gameSettings.renderDistanceChunks = 3;
            stage = Stage.REMAINING_LOGIN;
            String world = "RBJeiRemainingBees";
            client.launchIntegratedServer(world, world,
                    new WorldSettings(9983436L, GameType.CREATIVE, false, false, WorldType.FLAT));
        } else if (stage == Stage.REMAINING_LOGIN && client.world != null && client.player != null && client.currentScreen == null
                && runtime != null && BeeTraitRuntime.current(true) != null
                && !ClientProxy.awaitingWorldResourceView()) {
            // Wait for the authoritative Mutation/Hive rows before taking any GUI observations.
            IRecipeRegistry registry = runtime.getRecipeRegistry();
            IFocus<EntityIngredient> gold = registry.createFocus(IFocus.Mode.INPUT, new EntityIngredient(PortContent.id("gold_bee")));
            if (registry.getRecipeCategories(gold).stream().noneMatch(c -> MutationCategory.UID.equals(c.getUid()))) {
                if (remainingLoginReady == 0L) remainingLoginReady = System.nanoTime();
                require(System.nanoTime() - remainingLoginReady < TimeUnit.SECONDS.toNanos(8),
                        "World view arrived, but the live JEI registry never exposed the bundled Gold Mutation input");
                return;
            }
            remaining = new RemainingBeePreviewChecks(client, runtime);
            stage = Stage.REMAINING_PREVIEWS;
        } else if (stage == Stage.REMAINING_PREVIEWS) {
            remaining.tick();
            if (remaining.finished()) {
                stage = Stage.REMAINING_STOP;
                client.displayGuiScreen(null);
                MinecraftServer server = client.getIntegratedServer();
                server.addScheduledTask(server::initiateShutdown);
            }
        } else if (stage == Stage.REMAINING_STOP
                && (client.getIntegratedServer() == null || client.getIntegratedServer().isServerStopped())) {
            if (client.world != null) client.loadWorld(null);
            finish(client, "PASS");
        }
    }

    private static void failRemaining(Minecraft client, Throwable failure) throws IOException {
        String context = stage + (remaining == null ? "" : " / " + remaining.context());
        if (remaining != null) {
            try { remaining.clearTap(); }
            catch (IllegalAccessException ex) { failure.addSuppressed(ex); }
        }
        FMLLog.log.error("[JEI remaining] " + context, failure);
        finish(client, "FAIL: " + context + ": " + failure);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (REMAINING) {
            if (!stopping && stage == Stage.REMAINING_PREVIEWS) {
                try { remaining.capture(event); }
                catch (Throwable failure) {
                    try { failRemaining(Minecraft.getMinecraft(), failure); }
                    catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                }
            }
            return;
        }
        if (beePreviews != null && !stopping) {
            try {
                beePreviews.capture(event);
            } catch (Throwable failure) {
                FMLLog.log.error("[JEI world smoke] Live bee preview failed", failure);
                try {
                    finish(Minecraft.getMinecraft(), "FAIL: " + failure);
                } catch (IOException ex) {
                    throw new java.io.UncheckedIOException(ex);
                }
            }
        }
        if (runtime == null || event.getGui() != runtime.getRecipesGui()) return;
        switch (stage) {
            case CENTRIFUGE_LOGIN: case CENTRIFUGE_RELOAD:
                if (centrifugePageShown((RecipesGui) event.getGui(), stage == Stage.CENTRIFUGE_LOGIN)) frames++;
                break;
            case BREEDING_LOGIN: case BREEDING_RELOAD:
                if (breedingPageShown((RecipesGui) event.getGui(), stage == Stage.BREEDING_LOGIN)) frames++;
                break;
            case BED_LOGIN: case BED_RELOAD:
                if (visibleLayouts((RecipesGui) event.getGui()).stream().anyMatch(PollinationChecks::isBedPage)) frames++;
                break;
            case FLOW_HIVE: case HIVE: case ENTITY_FLOWER: case SOLIDIFICATION: case HONEY_GENERATOR:
                frames++;
                break;
            default: break;
        }
    }

    @SubscribeEvent public static void tooltip(RenderTooltipEvent.PostText event) {
        if (REMAINING) {
            if (!stopping && stage == Stage.REMAINING_PREVIEWS) remaining.tooltip(event);
            return;
        }
        if (beePreviews != null) beePreviews.tooltip(event);
        if ((stage == Stage.BREEDING_LOGIN || stage == Stage.BREEDING_RELOAD)
                && itemMatches(event.getStack(), breedingFeed(stage == Stage.BREEDING_LOGIN))) {
            breedingFeedTooltip = event.getLines();
        }
    }

    private static void showResourceChecks(Minecraft client) throws ReflectiveOperationException {
        if (Boolean.getBoolean("resourcefulbees.smoke.screenshotResources")) {
            stage = Stage.RESOURCE_HOVER;
            client.displayGuiScreen(new ScreenshotResourceChecks(client));
        } else showBedPage(client, Stage.BED_LOGIN);
    }

    private static void showBreeding(Minecraft client, boolean login) throws ReflectiveOperationException {
        IRecipeRegistry recipes = runtime.getRecipeRegistry();
        IFocus<?> focus = login ? recipes.createFocus(IFocus.Mode.OUTPUT, breedingJar(true))
                : recipes.createFocus(IFocus.Mode.OUTPUT, breedingChildDisplay(false));
        showFocusedCategory(client, focus, BreedingCategory.UID);
    }

    static void showFocusedCategory(Minecraft client, IFocus<?> focus, String uid) throws ReflectiveOperationException {
        frames = 0;
        client.displayGuiScreen(new GuiInventory(client.player));
        runtime.getRecipesGui().show(focus);
        require(client.currentScreen == runtime.getRecipesGui(), "Focus did not open JEI: " + focus.getValue());
        // The item can have multiple categories. Advance the category without dropping the focus.
        RecipesGui page = (RecipesGui) runtime.getRecipesGui();
        Field next = RecipesGui.class.getDeclaredField("nextRecipeCategory");
        next.setAccessible(true);
        Method click = ReflectionHelper.findMethod(GuiScreen.class, "actionPerformed", "func_146284_a", GuiButton.class);
        for (int i = 0; i < runtime.getRecipeRegistry().getRecipeCategories(focus).size(); i++) {
            if (visibleLayouts(page).stream().anyMatch(layout -> uid.equals(layout.getRecipeCategory().getUid()))) return;
            click.invoke(page, next.get(page));
        }
        throw new AssertionError("The focused JEI page has no " + uid + " layout: " + focus.getValue());
    }

    private static void showBedPage(Minecraft client, Stage phase) throws ReflectiveOperationException {
        stage = phase;
        showFocusedCategory(client, PollinationChecks.bedFocus(runtime.getRecipeRegistry()), FlowersCategory.UID);
    }

    private static void capturePollination(Minecraft client, String frame) {
        ScreenShotHelper.saveScreenshot(client.mcDataDir, frame + ".png", client.displayWidth, client.displayHeight, client.getFramebuffer());
    }

    private static boolean breedingPageShown(RecipesGui page, boolean login) {
        ItemStack feed = breedingFeed(login), jar = breedingJar(login);
        EntityIngredient child = breedingChildDisplay(login);
        // Check the actual live page's ingredient groups after drawing. The standalone focused
        // layout in matchesBreeding separately checks exact on-panel coordinates.
        for (RecipeLayout layout : visibleLayouts(page)) {
            if (!isBreedingLayout(layout)) continue;
            if (itemMatches(layout.getItemStacks().getGuiIngredients().get(1).getDisplayedIngredient(), feed)
                    && itemMatches(layout.getItemStacks().getGuiIngredients().get(5).getDisplayedIngredient(), jar)
                    && child.equals(layout.getIngredientsGroup(JEICompat.ENTITY).getGuiIngredients().get(2).getDisplayedIngredient())) {
                if (frames == 0) {
                    // Render the live JEI hover without moving the system mouse on the private desktop.
                    breedingFeedTooltip = Collections.emptyList();
                    Minecraft client = Minecraft.getMinecraft();
                    int x = layout.getPosX() + 9, y = layout.getPosY() + 36;
                    require(itemMatches(layout.getIngredientUnderMouse(x, y), feed), "Wrong item at the live feed slot");
                    // JEI 4 sets callbacks on hovered ingredients during drawRecipe, before drawOverlays.
                    layout.draw(client, x, y);
                    String tooltip = TextFormatting.getTextWithoutFormattingCodes(String.join(" ", breedingFeedTooltip));
                    require(login ? tooltip.contains("Requires a matching item; none consumed.")
                                    : tooltip.contains("Consumes 5 on success.") && tooltip.contains("Returns 5 × "),
                            "Unexpected breeder feed hover: " + tooltip);
                    if (login) {
                        ScreenShotHelper.saveScreenshot(client.mcDataDir, "breeder-zero-feed.png", client.displayWidth,
                                client.displayHeight, client.getFramebuffer());
                    }
                }
                return true;
            }
        }
        return false;
    }

    private static boolean isBreedingLayout(RecipeLayout layout) {
        return BreedingCategory.UID.equals(layout.getRecipeCategory().getUid());
    }

    @SuppressWarnings("unchecked") static List<RecipeLayout> visibleLayouts(RecipesGui page) {
        try {
            Field layouts = RecipesGui.class.getDeclaredField("recipeLayouts");
            layouts.setAccessible(true);
            return (List<RecipeLayout>) layouts.get(page);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Cannot inspect the rendered JEI 4 page", failure);
        }
    }

    private static void showCentrifuge(Minecraft client, boolean initial) {
        frames = 0;
        client.displayGuiScreen(new GuiInventory(client.player));
        IRecipeRegistry recipes = runtime.getRecipeRegistry();
        runtime.getRecipesGui().show(recipes.createFocus(IFocus.Mode.OUTPUT, centrifugeItem(initial, true)));
        require(client.currentScreen == runtime.getRecipesGui(), "Centrifuge output focus did not open JEI");
    }

    private static boolean centrifugePageShown(RecipesGui page, boolean initial) {
        // Check the active layout, not just that JEI drew a frame. Y depends on GUI scale and rows per page.
        int x = page.getGuiLeft() + (page.getXSize() - CENTRIFUGE_WIDTH) / 2;
        ItemStack input = centrifugeInput(initial), output = centrifugeItem(initial, true);
        for (int y = page.getGuiTop() + 25; y < page.getGuiTop() + page.getYSize(); y += 4) {
            if (itemMatches(hovered(page, x + 17, y), input)
                    && itemMatches(hovered(page, x + 80, y - 18), output)
                    && fluidMatches(hovered(page, x + 116, y - 18), centrifugeFluid(initial), centrifugeMb(initial))) return true;
        }
        return false;
    }

    private static Object hovered(RecipesGui page, int x, int y) {
        IClickedIngredient<?> ingredient = page.getIngredientUnderMouse(x, y);
        return ingredient == null ? null : ingredient.getValue();
    }

    private static void showCategory(Minecraft client, String uid) {
        frames = 0;
        client.displayGuiScreen(new GuiInventory(client.player));
        runtime.getRecipesGui().showCategories(Collections.singletonList(uid));
    }

    private static boolean matches(int amount, BlockFlower.EnumFlowerType flower) {
        if (BeeTraitRuntime.current(true) == null) return false;
        IRecipeRegistry recipes = runtime.getRecipeRegistry();
        IRecipeCategory<FlowHiveRecipe> flow = category(recipes, FlowHiveCategory.UID);
        IFocus<EntityIngredient> input = recipes.createFocus(IFocus.Mode.INPUT, COAL);
        List<FlowHiveRecipe> rows = recipes.getRecipeWrappers(flow, input);
        if (rows.size() != 1 || rows.get(0).output().amount != amount) return false; // JEI tick may follow the packet's tick.
        require(rows.get(0).output().getFluid() == FluidRegistry.WATER, "Wrong server fluid");
        IRecipeLayoutDrawable layout = recipes.createRecipeLayoutDrawable(flow, rows.get(0), input);
        require(flow.getBackground().getWidth() == 160 && flow.getBackground().getHeight() == 26, "Original Flow Hive panel dimensions");
        require(COAL.equals(layout.getIngredientUnderMouse(18, 10)), "Original entity slot");
        require(layout.getIngredientUnderMouse(69, 12) instanceof ItemStack
                        && ItemStack.areItemsEqual((ItemStack) layout.getIngredientUnderMouse(69, 12), FlowHiveCategory.hive()), "Original hive slot");
        Object fluid = layout.getIngredientUnderMouse(145, 12);
        require(fluid instanceof FluidStack && ((FluidStack) fluid).amount == amount, "Original real fluid slot and exact mB");
        require(recipes.getRecipeWrappers(flow, recipes.createFocus(IFocus.Mode.INPUT, FFD_BEE)).size() == 1, "Native FFD bee focus was not registered at runtime");
        IFocus<FluidStack> output = recipes.createFocus(IFocus.Mode.OUTPUT, new FluidStack(FluidRegistry.WATER, 1));
        require(recipes.getRecipeCategories(output).stream().anyMatch(category -> FlowHiveCategory.UID.equals(category.getUid()))
                        && recipes.getRecipeWrappers(flow, output).size() == 2,
                "JEI fluid output focus must find both occupied rows");
        require(recipes.getRecipeCatalysts(flow).stream().anyMatch(stack -> stack instanceof ItemStack
                && ItemStack.areItemsEqual((ItemStack) stack, FlowHiveCategory.hive())), "Original Flow Hive catalyst");
        IRecipeCategory<FlowersRecipe> flowers = category(recipes, FlowersCategory.UID);
        ItemStack exact = new ItemStack(Blocks.RED_FLOWER, 1, flower.getMeta());
        List<FlowersRecipe> flowerRows = recipes.getRecipeWrappers(flowers, recipes.createFocus(IFocus.Mode.INPUT, exact));
        require(flowerRows.stream().anyMatch(row -> {
            WorldJeiRecipes.Slots slots = new WorldJeiRecipes.Slots();
            row.getIngredients(slots);
            return slots.getInputs(JEICompat.ENTITY).stream().anyMatch(slot -> slot.contains(QUARTZ));
        }), "Exact flattened flower reverse lookup did not include the Quartz Bee");
        ResourceLocation type = amount == 431 ? PIG : COW;
        List<FlowersRecipe> entityRows = recipes.getRecipeWrappers(flowers, recipes.createFocus(IFocus.Mode.INPUT, ENTITY_BEE));
        if (entityRows.size() != 1) return false;
        WorldJeiRecipes.Slots entitySlots = new WorldJeiRecipes.Slots();
        entityRows.get(0).getIngredients(entitySlots);
        List<List<EntityIngredient>> inputs = entitySlots.getInputs(JEICompat.ENTITY);
        require(inputs.size() == 2 && inputs.get(0).equals(Collections.singletonList(ENTITY_BEE))
                        && new HashSet<>(inputs.get(1)).equals(new HashSet<>(Arrays.asList(new EntityIngredient(type), FFD_BEE))),
                "Entity flower JEI preview did not switch tag members or use the native FFD bee alias");
        EntityIngredient living = new EntityIngredient(type);
        IFocus<EntityIngredient> livingFocus = recipes.createFocus(IFocus.Mode.INPUT, living);
        require(recipes.getRecipeWrappers(flowers, livingFocus).contains(entityRows.get(0)), "Cannot find the bee from its live entity flower");
        IRecipeLayoutDrawable flowerLayout = recipes.createRecipeLayoutDrawable(flowers, entityRows.get(0), livingFocus);
        require(ENTITY_BEE.equals(flowerLayout.getIngredientUnderMouse(46, 15))
                        && living.equals(flowerLayout.getIngredientUnderMouse(46, 60)),
                "Entity flower GUI does not use the original bee and animal slots");
        ResourceLocation stale = type.equals(PIG) ? COW : PIG;
        require(recipes.getRecipeWrappers(flowers, recipes.createFocus(IFocus.Mode.INPUT, new EntityIngredient(stale))).stream().noneMatch(entityRows::contains),
                "Stale tag member still has a recipe focus match");
        return matchesHive(recipes, amount == 431 ? 5 : 7) && matchesMachines(recipes, amount)
                && matchesCentrifuge(recipes, amount == 431) && matchesBreeding(recipes, amount == 431);
    }

    private static boolean matchesBreeding(IRecipeRegistry recipes, boolean login) {
        IRecipeCategory<BreedingRecipe> category = category(recipes, BreedingCategory.UID);
        require(category instanceof BreedingCategory, "Missing Bee Breeding JEI category");
        ResourceLocation id = login ? BREEDING_LOGIN : BREEDING_RELOAD;
        ResourceLocation stale = login ? BREEDING_RELOAD : BREEDING_LOGIN;
        List<BreedingRecipe> rows = recipes.getRecipeWrappers(category);
        long count = rows.stream().filter(row -> id.equals(row.row.recipe)).count();
        if (count == 0) return false; // The registry plugin advances to the new packet on its client tick.
        require(count == 2 && rows.stream().noneMatch(row -> stale.equals(row.row.recipe)
                        || BUNDLED_NETHERITE.equals(row.row.recipe) || BUNDLED_DRAGON.equals(row.row.recipe)),
                "Bee Breeding needs two new child rows, no old row, and no masked bundled rows: " + id);
        require(category.getBackground().getWidth() == BREEDING_WIDTH && category.getBackground().getHeight() == 118
                        && hasItem(recipes.getRecipeCatalysts(category), new ItemStack(BreederContent.BREEDER)),
                "Original Bee Breeding panel or catalyst missing");
        IFocus<ItemStack> itemFocus = recipes.createFocus(IFocus.Mode.OUTPUT, breedingJar(login));
        IFocus<EntityIngredient> entityFocus = recipes.createFocus(IFocus.Mode.OUTPUT, breedingChildDisplay(login));
        BreedingRecipe primary = focusedBreeding(recipes, category, itemFocus, id);
        BreedingRecipe entity = focusedBreeding(recipes, category, entityFocus, id);
        IFocus<ItemStack> otherFocus = recipes.createFocus(IFocus.Mode.OUTPUT, breedingOther(login));
        BreedingRecipe other = focusedBreeding(recipes, category, otherFocus, id);
        require(breedingChild(login).id.equals(primary.row.childBee) && breedingChild(login).id.equals(entity.row.childBee)
                        && breedingChildDisplay(login).id.equals(primary.row.childDisplayEntity)
                        && previewJar(primary.row.child, breedingChild(login).id)
                        && itemMatches(primary.row.child, breedingJar(login))
                        && other.row.childBee == null && itemMatches(other.row.child, breedingOther(login)),
                "Declared Bee Breeding entity and actual child item were conflated");
        require(primary.row.weight == (login ? 1 : 5) && primary.row.totalWeight == (login ? 4 : 8)
                        && primary.row.selectionShare() == (login ? 0.25 : 0.625) && primary.row.chance == (login ? 0.5 : 0.125)
                        && other.row.weight == 3 && other.row.totalWeight == primary.row.totalWeight
                        && other.row.selectionShare() == (login ? 0.75 : 0.375) && other.row.chance == (login ? 0.625 : 0.75),
                "Bee Breeding lost the distinction between selection share and the configured second roll");
        ItemStack feed = breedingFeed(login);
        require(primary.row.first.amount == (login ? 0 : feed.getCount()) && primary.row.second.amount == 2
                        && (login ? primary.row.first.returnItem.isEmpty()
                                : itemMatches(primary.row.first.returnItem, new ItemStack(Items.GLASS_BOTTLE, feed.getCount())))
                        && primary.row.second.returnItem.isEmpty(),
                "Bee Breeding did not expose the actual consumption and return counts");
        require(findBreedingRecipe(recipes, category, recipes.createFocus(IFocus.Mode.INPUT, feed), id)
                        && (!login || !findBreedingRecipe(recipes, category,
                                recipes.createFocus(IFocus.Mode.INPUT, new ItemStack(Items.COAL)), id)),
                "Layered feed must be findable by its actual item and metadata (charcoal, not coal)");
        verifyBreedingSlots(recipes.createRecipeLayoutDrawable(category, primary, itemFocus), login);
        verifyBreedingSlots(recipes.createRecipeLayoutDrawable(category, entity, entityFocus), login);
        IRecipeLayoutDrawable otherLayout = recipes.createRecipeLayoutDrawable(category, other, otherFocus);
        require(otherLayout.getIngredientUnderMouse(132, 41) == null
                        && itemMatches(otherLayout.getIngredientUnderMouse(132, 63), breedingOther(login)),
                "A child without an entity declaration must still show its item and no model");
        EntityIngredient visibleParent = login ? QUARTZ : new EntityIngredient(breedingSecondDisplay());
        require(findBreedingRecipe(recipes, category, recipes.createFocus(IFocus.Mode.INPUT, visibleParent), id)
                        && !findBreedingRecipe(recipes, category, recipes.createFocus(IFocus.Mode.INPUT, COAL), id)
                        && !findBreedingRecipe(recipes, category, recipes.createFocus(IFocus.Mode.INPUT, FFD_BEE), id)
                        && noBreedingFocus(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, breedingChild(login))),
                "JEI used actual capture or output species as a model focus instead of the explicit declarations");
        require(noBreedingFocus(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, breedingJar(!login)))
                        && noBreedingFocus(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, breedingChildDisplay(!login)))
                        && noBreedingFocus(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, breedingOther(!login))),
                "Inactive Bee Breeding item or entity focus leaked: " + stale);
        return true;
    }

    private static void verifyBreedingSlots(IRecipeLayoutDrawable layout, boolean login) {
        List<ItemStack> feed = layout.getItemStacks().getGuiIngredients().get(1).getAllIngredients();
        require(feed.size() == 1 && itemMatches(feed.get(0), breedingFeed(login))
                        && itemMatches(layout.getIngredientUnderMouse(9, 36), breedingFeed(login))
                        && itemMatches(layout.getIngredientUnderMouse(9, 108), new ItemStack(Items.STICK, 2))
                        && itemMatches(layout.getIngredientUnderMouse(71, 63), new ItemStack(BeeContainers.jar())),
                "Bee Breeding slots lost the layered feed (including metadata), exact counts or extra jar");
        ResourceLocation parent = login ? QUARTZ.id : breedingSecondDisplay();
        Object jar = layout.getIngredientUnderMouse(9, login ? 18 : 90);
        require(new EntityIngredient(parent).equals(layout.getIngredientUnderMouse(30, login ? 28 : 100))
                        && previewJar(jar, parent)
                        && itemMatches(jar, BeeContainers.jar().displayJar(parent, BeeContent.definition(parent).jarColor()))
                        && layout.getIngredientUnderMouse(9, login ? 90 : 18) == null
                        && layout.getIngredientUnderMouse(30, login ? 100 : 28) == null,
                "A known parent declaration must show its jar color and entity; an absent or unknown declaration must leave both empty");
        require(breedingChildDisplay(login).equals(layout.getIngredientUnderMouse(132, 41))
                        && itemMatches(layout.getIngredientUnderMouse(132, 63), breedingJar(login)),
                "Bee Breeding child entity and jar are not in the original output slots");
    }

    private static BreedingRecipe focusedBreeding(IRecipeRegistry recipes, IRecipeCategory<BreedingRecipe> category,
                                                   IFocus<?> focus, ResourceLocation id) {
        List<BreedingRecipe> matches = recipes.getRecipeWrappers(category, focus);
        require(recipes.getRecipeCategories(focus).stream().anyMatch(value -> BreedingCategory.UID.equals(value.getUid()))
                        && matches.size() == 1 && id.equals(matches.get(0).row.recipe),
                "Expected only Bee Breeding recipe " + id + " for " + focus.getValue());
        return matches.get(0);
    }

    private static boolean findBreedingRecipe(IRecipeRegistry recipes, IRecipeCategory<BreedingRecipe> category,
                                              IFocus<?> focus, ResourceLocation id) {
        return recipes.getRecipeWrappers(category, focus).stream().anyMatch(row -> id.equals(row.row.recipe));
    }

    private static boolean noBreedingFocus(IRecipeRegistry recipes, IRecipeCategory<BreedingRecipe> category, IFocus<?> focus) {
        return recipes.getRecipeCategories(focus).stream().noneMatch(value -> BreedingCategory.UID.equals(value.getUid()))
                && recipes.getRecipeWrappers(category, focus).isEmpty();
    }

    private static void assertBundledBreeding(IRecipeRegistry recipes) {
        IRecipeCategory<BreedingRecipe> category = category(recipes, BreedingCategory.UID);
        require(recipes.getRecipeWrappers(category).stream().noneMatch(row -> BREEDING_LOGIN.equals(row.row.recipe)
                        || BREEDING_RELOAD.equals(row.row.recipe)), "World Bee Breeding rows leaked after disconnect");
        for (boolean netherite : new boolean[]{true, false}) {
            ResourceLocation id = netherite ? BUNDLED_NETHERITE : BUNDLED_DRAGON;
            BreedingRecipe row = focusedBreeding(recipes, category,
                    recipes.createFocus(IFocus.Mode.OUTPUT, breedingChild(netherite)), id);
            focusedBreeding(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, breedingJar(netherite)), id);
            require(previewJar(row.row.child, breedingChild(netherite).id) && row.row.first.amount == 12
                            && row.row.weight == 10 && row.row.totalWeight == 10 && row.row.chance == (netherite ? 1 : 0.25),
                    "Masked bundled Bee Breeding row did not regain its original feed and odds: " + id);
            require(noBreedingFocus(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, breedingOther(netherite))),
                    "World-only ordinary child still has a Bee Breeding focus after disconnect");
        }
    }

    private static boolean previewJar(Object value, ResourceLocation species) {
        if (!(value instanceof ItemStack)) return false;
        ItemStack stack = (ItemStack) value;
        return ForgeRegistries.ENTITIES.containsKey(species) && stack.getItem() == BeeContainers.jar() && stack.getCount() == 1
                && species.equals(ItemBeeJar.species(stack)) && !ItemBeeJar.hasCapturedBee(stack);
    }

    private static EntityIngredient breedingChild(boolean login) {
        return new EntityIngredient(PortContent.id(login ? "netherite_bee" : "dragon_bee"));
    }

    private static EntityIngredient breedingChildDisplay(boolean login) {
        return new EntityIngredient(PortContent.id(login ? "courier_bee" : "red_mushroom_bee"));
    }

    private static ResourceLocation breedingSecondDisplay() { return PortContent.id("diamond_bee"); }

    private static ItemStack breedingJar(boolean login) {
        return BeeContainers.jar().displayJar(breedingChild(login).id, LegacyColor.solid(login ? -10139840 : -14540254));
    }

    private static ItemStack breedingOther(boolean login) { return new ItemStack(login ? Items.CLOCK : Items.COMPASS); }

    private static ItemStack breedingFeed(boolean login) {
        return login ? new ItemStack(Items.COAL, 1, 1) : new ItemStack(Blocks.RED_FLOWER, 5, BlockFlower.EnumFlowerType.BLUE_ORCHID.getMeta());
    }

    private static boolean matchesMachines(IRecipeRegistry recipes, int amount) {
        boolean initial = amount == 431;
        Fluid fluid = initial ? FluidRegistry.WATER : FluidRegistry.LAVA;
        Fluid stale = initial ? FluidRegistry.LAVA : FluidRegistry.WATER;
        int count = initial ? 2 : 3, energy = initial ? 43 : 79, drain = initial ? 5 : 13;
        IRecipeCategory<SolidificationCategory.Recipe> solid = category(recipes, SolidificationCategory.UID);
        IFocus<ItemStack> emerald = recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.EMERALD));
        List<SolidificationCategory.Recipe> rows = recipes.getRecipeWrappers(solid, emerald);
        if (rows.size() != 1) return false;
        IRecipeLayoutDrawable surface = recipes.createRecipeLayoutDrawable(solid, rows.get(0), emerald);
        Object output = surface.getIngredientUnderMouse(34, 49);
        require(solid.getBackground().getWidth() == 46 && solid.getBackground().getHeight() == 61
                        && fluidMatches(surface.getIngredientUnderMouse(5, 5), fluid, amount) && output instanceof ItemStack
                        && ItemStack.areItemStacksEqual((ItemStack) output, new ItemStack(Items.EMERALD, count)),
                "Solidification did not show exact volume and output in the original slots");
        require(hasItem(recipes.getRecipeCatalysts(solid), SolidificationCategory.catalyst()), "Original solidification catalyst");
        IRecipeCategory<HoneyGenCategory.Recipe> generator = category(recipes, HoneyGenCategory.UID);
        IFocus<FluidStack> focus = recipes.createFocus(IFocus.Mode.INPUT, new FluidStack(fluid, 1));
        List<HoneyGenCategory.Recipe> fuels = recipes.getRecipeWrappers(generator, focus);
        require(fuels.size() == 2 && recipes.getRecipeWrappers(generator,
                recipes.createFocus(IFocus.Mode.INPUT, new FluidStack(stale, 1))).isEmpty(),
                "Generator dropped an overlapping fuel rule or retained the old tagged fluid");
        HoneyGenCategory.Recipe fuel = fuels.stream().filter(row -> row.energyPerBucket().orElse(-1) == (1000L / drain) * energy)
                .findFirst().orElseThrow(() -> new AssertionError("Missing resolved generator energy and drain rates"));
        IRecipeLayoutDrawable panel = recipes.createRecipeLayoutDrawable(generator, fuel, focus);
        require(generator.getBackground().getWidth() == 120 && generator.getBackground().getHeight() == 60
                        && fluidMatches(panel.getIngredientUnderMouse(25, 20), fluid, drain)
                        && fuel.getTooltipStrings(85, 11).contains(I18n.format("gui.resourcefulbees.jei.category.generator.fill_rate", energy))
                        && fuels.stream().anyMatch(row -> !row.energyPerBucket().isPresent()),
                "Original generator fluid, energy frame tooltip or zero-drain recipe is missing");
        require(hasItem(recipes.getRecipeCatalysts(generator), HoneyGenCategory.catalyst()), "Original generator catalyst");
        return true;
    }

    private static boolean matchesCentrifuge(IRecipeRegistry recipes, boolean initial) {
        IRecipeCategory<CentrifugeCategory.Recipe> category = category(recipes, CENTRIFUGE_UID);
        require(category instanceof CentrifugeCategory, "Missing original Centrifuge JEI category " + CENTRIFUGE_UID);
        ResourceLocation id = initial ? CENTRIFUGE_LOGIN : CENTRIFUGE_RELOAD;
        List<CentrifugeCategory.Recipe> rows = recipes.getRecipeWrappers(category);
        long matching = rows.stream().filter(row -> id.equals(row.id())).count();
        if (matching == 0) return false; // Allow the world recipe index to catch up to the wire packet.
        require(matching == 1 && rows.stream().noneMatch(row -> COAL_CENTRIFUGE.equals(row.id())),
                "World JEI should show the server row exactly once and mask the bundled Coal Comb row");
        require(category.getBackground().getWidth() == CENTRIFUGE_WIDTH && category.getBackground().getHeight() == 66,
                "Original Centrifuge panel dimensions");
        List<?> catalysts = recipes.getRecipeCatalysts(category);
        require(catalysts.size() == 2 && hasItem(catalysts, new ItemStack(CentrifugeContent.CENTRIFUGE))
                        && hasItem(catalysts, new ItemStack(CentrifugeContent.CRANK)), "Original Centrifuge and Crank catalysts");
        CentrifugeCategory.Recipe input = focusedCentrifuge(recipes, category,
                recipes.createFocus(IFocus.Mode.INPUT, new ItemStack(Items.BLAZE_ROD)), id);
        Fluid fluid = centrifugeFluid(initial);
        int mb = centrifugeMb(initial);
        focusedCentrifuge(recipes, category, recipes.createFocus(IFocus.Mode.OUTPUT, new FluidStack(fluid, 1)), id);

        WorldJeiRecipes.Slots slots = new WorldJeiRecipes.Slots();
        input.getIngredients(slots);
        List<List<ItemStack>> items = slots.getOutputs(VanillaTypes.ITEM);
        require(items.size() == 1 && items.get(0).size() == 2,
                "Both weighted alternatives must be in one Centrifuge output slot");
        for (boolean second : new boolean[]{false, true}) {
            ItemStack output = centrifugeItem(initial, second);
            IFocus<ItemStack> focus = recipes.createFocus(IFocus.Mode.OUTPUT, output);
            CentrifugeCategory.Recipe row = focusedCentrifuge(recipes, category, focus, id);
            IRecipeLayoutDrawable panel = recipes.createRecipeLayoutDrawable(category, row, focus);
            require(itemMatches(panel.getIngredientUnderMouse(17, 32), centrifugeInput(initial))
                            && itemMatches(panel.getIngredientUnderMouse(80, 14), output)
                            && fluidMatches(panel.getIngredientUnderMouse(116, 14), fluid, mb),
                    "Centrifuge layout lost the exact input count, focused output, or fluid amount: " + id + " / " + output);
            double weight = initial ? (second ? 0.75 : 0.25) : (second ? 0.4 : 0.6);
            require(hasPercent(row.getTooltipStrings(64, 10), weight)
                            && hasPercent(row.getTooltipStrings(64, 19), initial ? 0.4 : 0.7)
                            && hasPercent(row.getTooltipStrings(100, 10), 1)
                            && hasPercent(row.getTooltipStrings(100, 19), initial ? 0.65 : 0.35),
                    "Centrifuge badges must report conditional weight separately from independent pool chance: " + id + " / " + output);
        }
        assertCentrifugeAbsent(recipes, category, !initial);
        require(recipes.getRecipeWrappers(category,
                        recipes.createFocus(IFocus.Mode.OUTPUT, new FluidStack(centrifugeFluid(!initial), 1)))
                        .stream().noneMatch(row -> id.equals(row.id())), "Centrifuge row matched the wrong phase's fluid output focus");
        return true;
    }

    private static <T> CentrifugeCategory.Recipe focusedCentrifuge(IRecipeRegistry recipes,
            IRecipeCategory<CentrifugeCategory.Recipe> category, IFocus<T> focus, ResourceLocation id) {
        require(hasCentrifugeFocus(recipes, focus),
                "Centrifuge category missing from focus " + focus.getMode() + ": " + focus.getValue());
        List<CentrifugeCategory.Recipe> rows = recipes.getRecipeWrappers(category, focus);
        return rows.stream().filter(row -> id.equals(row.id())).findFirst()
                .orElseThrow(() -> new AssertionError("Missing Centrifuge row " + id + " for focus " + focus.getValue()));
    }

    private static boolean hasCentrifugeFocus(IRecipeRegistry recipes, IFocus<?> focus) {
        return recipes.getRecipeCategories(focus).stream().anyMatch(value -> CENTRIFUGE_UID.equals(value.getUid()));
    }

    private static void assertCentrifugeAbsent(IRecipeRegistry recipes, IRecipeCategory<CentrifugeCategory.Recipe> category,
            boolean initial) {
        ResourceLocation gone = initial ? CENTRIFUGE_LOGIN : CENTRIFUGE_RELOAD;
        require(recipes.getRecipeWrappers(category).stream().noneMatch(row -> gone.equals(row.id()))
                        && recipes.getRecipeWrappers(category,
                                recipes.createFocus(IFocus.Mode.OUTPUT, new FluidStack(centrifugeFluid(initial), 1)))
                                .stream().noneMatch(row -> gone.equals(row.id())),
                "Stale world Centrifuge row leaked: " + gone);
        for (boolean second : new boolean[]{false, true}) {
            IFocus<ItemStack> focus = recipes.createFocus(IFocus.Mode.OUTPUT, centrifugeItem(initial, second));
            require(!hasCentrifugeFocus(recipes, focus) && recipes.getRecipeWrappers(category, focus).isEmpty(),
                    "Stale Centrifuge item focus leaked: " + focus.getValue());
        }
    }

    private static void assertBundledCentrifuge(IRecipeRegistry recipes) {
        IRecipeCategory<CentrifugeCategory.Recipe> category = category(recipes, CENTRIFUGE_UID);
        require(category instanceof CentrifugeCategory, "Bundled Centrifuge category did not restore");
        assertCentrifugeAbsent(recipes, category, true);
        assertCentrifugeAbsent(recipes, category, false);
        IFocus<ItemStack> staleInput = recipes.createFocus(IFocus.Mode.INPUT, new ItemStack(Items.BLAZE_ROD));
        require(!hasCentrifugeFocus(recipes, staleInput) && recipes.getRecipeWrappers(category, staleInput).isEmpty(),
                "Server-only Centrifuge input focus leaked after disconnect");
        ItemStack coalComb = LegacyItemIds.requireItem(PortContent.id("coal_honeycomb"));
        CentrifugeCategory.Recipe coal = focusedCentrifuge(recipes, category,
                recipes.createFocus(IFocus.Mode.INPUT, coalComb), COAL_CENTRIFUGE);
        WorldJeiRecipes.Slots slots = new WorldJeiRecipes.Slots();
        coal.getIngredients(slots);
        List<List<ItemStack>> items = slots.getOutputs(VanillaTypes.ITEM);
        List<List<FluidStack>> fluids = slots.getOutputs(VanillaTypes.FLUID);
        List<List<ItemStack>> inputs = slots.getInputs(VanillaTypes.ITEM);
        require(inputs.size() == 1 && inputs.get(0).size() == 1 && itemMatches(inputs.get(0).get(0), coalComb)
                        && items.size() == 2 && items.get(0).stream().anyMatch(stack -> itemMatches(stack, new ItemStack(Items.COAL, 4)))
                        && fluids.size() == 1 && fluids.get(0).size() == 1
                        && fluidMatches(fluids.get(0).get(0), LegacyFluidIds.resolve(PortContent.id("honey_fluid_source")), 100),
                "Previously masked bundled Coal Comb did not restore its original outputs");
    }

    private static boolean hasPercent(List<String> tooltip, double fraction) {
        String percent = NumberFormat.getPercentInstance().format(fraction);
        return tooltip.stream().anyMatch(line -> line.contains(percent));
    }

    private static ItemStack centrifugeInput(boolean initial) { return new ItemStack(Items.BLAZE_ROD, initial ? 3 : 7); }

    private static ItemStack centrifugeItem(boolean initial, boolean second) {
        return initial ? (second ? new ItemStack(Items.GHAST_TEAR, 4) : new ItemStack(Items.CLAY_BALL, 2))
                : (second ? new ItemStack(Items.SPIDER_EYE, 6) : new ItemStack(Items.FEATHER, 5));
    }

    private static Fluid centrifugeFluid(boolean initial) { return initial ? FluidRegistry.WATER : FluidRegistry.LAVA; }

    private static int centrifugeMb(boolean initial) { return initial ? 617 : 349; }

    private static boolean itemMatches(Object value, ItemStack stack) {
        return value instanceof ItemStack && ItemStack.areItemStacksEqual((ItemStack) value, stack);
    }

    private static boolean fluidMatches(Object value, Fluid fluid, int amount) {
        return value instanceof FluidStack && ((FluidStack) value).getFluid() == fluid && ((FluidStack) value).amount == amount;
    }

    private static void assertNoMachineOverrides(IRecipeRegistry recipes) {
        IRecipeCategory<SolidificationCategory.Recipe> solid = category(recipes, SolidificationCategory.UID);
        IRecipeCategory<HoneyGenCategory.Recipe> generator = category(recipes, HoneyGenCategory.UID);
        require(recipes.getRecipeWrappers(solid, recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.EMERALD))).isEmpty()
                        && recipes.getRecipeWrappers(generator, recipes.createFocus(IFocus.Mode.INPUT, new FluidStack(FluidRegistry.LAVA, 1))).isEmpty()
                        && !recipes.getRecipeWrappers(solid).isEmpty() && !recipes.getRecipeWrappers(generator).isEmpty(),
                "Machine JEI categories did not drop world recipes and restore bundled rows");
    }

    private static boolean matchesHive(IRecipeRegistry recipes, int amount) {
        IRecipeCategory<HiveRecipe> hive = category(recipes, HiveCategory.UID);
        IFocus<ItemStack> lapis = recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.DYE, 1, 4));
        List<HiveRecipe> rows = recipes.getRecipeWrappers(hive, lapis);
        if (rows.size() != 1 || rows.get(0).row.output.getCount() != amount) return false;
        require(recipes.getRecipeCategories(lapis).stream().anyMatch(category -> HiveCategory.UID.equals(category.getUid())),
                "Exact legacy lapis metadata focus must include the Hive category");
        require(recipes.getRecipeWrappers(hive, recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.DYE, 1, 1))).isEmpty(),
                "Hive output focus treated another dye metadata as lapis");
        require(hive.getBackground().getWidth() == 160 && hive.getBackground().getHeight() == 26, "Original Hive panel dimensions");
        HiveRecipe row = rows.get(0);
        require(row.row.apiary, "Tier three apiary preview lost its background type");
        IRecipeLayoutDrawable layout = recipes.createRecipeLayoutDrawable(hive, row, lapis);
        require(COAL.equals(layout.getIngredientUnderMouse(18, 10)), "Original Hive entity slot");
        Object machine = layout.getIngredientUnderMouse(69, 12);
        ItemStack t3 = new ItemStack(ApiaryContent.apiary(ApiaryTier.THREE));
        require(machine instanceof ItemStack && ItemStack.areItemsEqual((ItemStack) machine, t3), "Original Hive T3 Apiary input slot");
        Object output = layout.getIngredientUnderMouse(145, 12);
        require(output instanceof ItemStack && ItemStack.areItemStacksEqual((ItemStack) output, new ItemStack(Items.DYE, amount, 4)),
                "Original Hive output slot lost the exact amount or metadata");
        IFocus<ItemStack> paper = recipes.createFocus(IFocus.Mode.OUTPUT, new ItemStack(Items.PAPER));
        List<HiveRecipe> later = recipes.getRecipeWrappers(hive, paper);
        require(later.size() == 1 && !later.get(0).row.apiary && later.get(0).row.stations.size() == NestMaterial.values().length
                        && later.get(0).row.output.getCount() == 3,
                "Later non-production rules must still display the actual tier and all nest materials");
        require(recipes.getRecipeWrappers(hive, recipes.createFocus(IFocus.Mode.INPUT, FFD_BEE)).stream().filter(entry -> entry.row.apiary).count() == 4,
                "Missing the four original native bee apiary previews");
        List<?> catalysts = recipes.getRecipeCatalysts(hive);
        require(catalysts.size() == NestMaterial.values().length + ApiaryTier.values().length && hasItem(catalysts, t3)
                        && hasItem(catalysts, new ItemStack(PortContent.nest(NestMaterial.OAK, HiveTier.ONE)))
                        && !hasItem(catalysts, new ItemStack(PortContent.nest(NestMaterial.OAK, HiveTier.TWO))),
                "Original Hive catalysts must be all tier-one nests and all apiaries only");
        return true;
    }

    private static boolean hasItem(List<?> values, ItemStack item) {
        return values.stream().anyMatch(value -> value instanceof ItemStack && ItemStack.areItemsEqual((ItemStack) value, item));
    }

    @SuppressWarnings("unchecked")
    private static <R extends mezz.jei.api.recipe.IRecipeWrapper> IRecipeCategory<R> category(IRecipeRegistry registry, String uid) {
        return (IRecipeCategory<R>) registry.getRecipeCategory(uid);
    }

    private static void verifyServerEntityFlowers(WorldServer world, EntityPlayerMP owner) throws IOException {
        EntityResourcefulBee bee = (EntityResourcefulBee) spawn(world, owner, ENTITY_BEE.id, 2);
        Entity pig = spawn(world, owner, PIG, 3);
        Entity cow = spawn(world, owner, COW, 4);
        try {
            require(bee.trySetDipperEntityFlower(pig) && !bee.trySetDipperEntityFlower(cow), "Server did not use the tag at login");
            PollinationChecks.verifyServer(world, owner.getPosition(), true);
            worldView(723, "blue_orchid");
            require(world.getMinecraftServer().getCommandManager().executeCommand(owner, "/reload") == 1, "Server data reload failed");
            require(!bee.trySetDipperEntityFlower(pig) && bee.trySetDipperEntityFlower(cow), "Server did not retarget after tag reload");
            PollinationChecks.verifyServer(world, owner.getPosition(), false);
        } finally {
            bee.setDead();
            pig.setDead();
            cow.setDead();
        }
    }

    private static Entity spawn(WorldServer world, EntityPlayerMP owner, ResourceLocation type, int x) {
        Entity entity = EntityList.createEntityByIDFromName(type, world);
        require(entity != null, "Registered fixture entity missing: " + type);
        entity.setPosition(owner.posX + x, owner.posY + 1, owner.posZ);
        require(world.spawnEntity(entity), "Failed to spawn fixture entity: " + type);
        return entity;
    }

    private static void worldView(int amount, String flower) throws IOException {
        boolean initial = amount == 431;
        if (!initial) {
            write(PACK.resolve("data/minecraft/tags/block/beds.json"), "{\"replace\":true,\"values\":[\"#rbjei:local_bed\"]}");
            write(PACK.resolve("data/rbjei/tags/block/local_bed.json"), "{\"values\":[\"minecraft:light_gray_bed\"]}");
            write(PACK.resolve("data/minecraft/tags/block/crops.json"), "{\"replace\":true,\"values\":[\"minecraft:nether_wart\"]}");
            write(PACK.resolve("data/c/tags/block/mushrooms.json"), "{\"replace\":true,\"values\":[\"minecraft:red_mushroom\"]}");
            write(PACK.resolve("data/minecraft/tags/block/mushroom_grow_block.json"), "{\"replace\":true,\"values\":[\"minecraft:podzol\"]}");
        }
        write(PACK.resolve("data/rbjei/tags/fluid/machines.json"), "{\"values\":[\"minecraft:" + (initial ? "water" : "lava") + "\"]}");
        write(PACK.resolve("data/rbjei/recipe/solid.json"), "{\"type\":\"resourcefulbees:solidification\","
                + "\"fluid\":{\"ingredient\":\"#rbjei:machines\",\"amount\":" + amount + "},\"result\":{\"id\":\"minecraft:emerald\",\"count\":"
                + (initial ? 2 : 3) + "}}");
        String fuel = "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":\"#rbjei:machines\",\"energyFillRate\":";
        write(PACK.resolve("data/rbjei/recipe/fuel.json"), fuel + (initial ? 43 : 79) + ",\"honeyDrainRate\":" + (initial ? 5 : 13) + "}");
        write(PACK.resolve("data/rbjei/recipe/zero_drain_fuel.json"), fuel + "11,\"honeyDrainRate\":0}");
        write(PACK.resolve("data/rbjei/tags/entity_type/local_flower.json"), "{\"values\":[\"minecraft:"
                + (amount == 431 ? "pig" : "cow") + "\"]}");
        write(PACK.resolve("data/rbjei/tags/entity_type/flowers.json"), "{\"values\":[\"#rbjei:local_flower\",\"minecraft:bee\"]}");
        write(PACK.resolve("data/resourcefulbees/recipe/flowhive/honey.json"),
                "{\"type\":\"resourcefulbees:flow_hive\",\"bees\":[\"resourcefulbees:coal_bee\",\"minecraft:bee\"],"
                        + "\"fluid\":{\"id\":\"minecraft:water\",\"amount\":" + amount + "}}");
        write(PACK.resolve("data/c/tags/block/storage_blocks/quartz.json"),
                "{\"replace\":" + !initial + ",\"values\":[\"minecraft:" + flower + "\"]}");
        String hive = "{\"type\":\"resourcefulbees:hive\",\"bees\":\"resourcefulbees:coal_bee\",";
        write(PACK.resolve("data/rbjei/recipe/000_hive.json"), hive
                + "\"apiaryCombs\":{\"resourcefulbees:t3\":{\"id\":\"minecraft:lapis_lazuli\",\"count\":"
                + (amount == 431 ? 5 : 7) + "}}}");
        write(PACK.resolve("data/rbjei/recipe/zzz_hive.json"), hive
                + "\"hiveCombs\":{\"resourcefulbees:t2\":{\"id\":\"minecraft:paper\",\"count\":3}}}");
        writeCentrifugeFixture(initial);
        writeBreedingFixture(initial);
    }

    private static void writeBreedingFixture(boolean login) throws IOException {
        String type = "{\"type\":\"resourcefulbees:breeder\",";
        String tags = "data/rbjei/tags/item/";
        if (login) {
            Path base = PACK.resolveSibling("00_breeding_feed"); // Lexically before the world override.
            write(base.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Breeding feed defaults\",\"min_format\":101,\"max_format\":101}}");
            write(base.resolve(tags + "breeding_feed.json"), "{\"values\":[\"#rbjei:breeding_members\"]}");
            write(base.resolve(tags + "breeding_members.json"), "{\"values\":[\"minecraft:coal\",\"minecraft:charcoal\"]}");
            String mask = type + "\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}";
            write(recipeFile(BUNDLED_NETHERITE), mask);
            write(recipeFile(BUNDLED_DRAGON), mask);
        } else Files.delete(recipeFile(BREEDING_LOGIN));
        write(PACK.resolve(tags + "breeding_members.json"), login ? "{\"remove\":[\"minecraft:coal\"],\"values\":[]}"
                : "{\"replace\":true,\"values\":[\"minecraft:blue_orchid\"]}");
        String child = breedingChild(login).id.toString();
        write(recipeFile(login ? BREEDING_LOGIN : BREEDING_RELOAD), type
                + "\"parent1\":{" + breedingParent(COAL.id, login ? QUARTZ.id : new ResourceLocation("rbjei", "unknown_bee"))
                + ",\"feedItems\":\"#rbjei:breeding_feed\",\"feedAmount\":" + (login ? 0 : 5)
                + (login ? "" : ",\"returnItem\":{\"id\":\"minecraft:glass_bottle\",\"count\":12}") + "},"
                + "\"parent2\":{" + breedingParent(FFD_BEE.id, login ? null : breedingSecondDisplay())
                + ",\"feedItems\":\"minecraft:stick\",\"feedAmount\":2},"
                + "\"outputs\":[{\"child\":{\"id\":\"resourcefulbees:bee_jar\",\"count\":7,\"components\":{\"resourcefulbees:jar_bee\":{"
                + "\"entity_type\":\"" + child + "\",\"insertion_game_time\":0,\"display_name\":{\"translate\":\"entity_type.resourcefulbees."
                + (login ? "netherite_bee" : "dragon_bee") + "\"},\"color\":" + (login ? -10139840 : -14540254) + "}}},"
                + "\"entity\":\"" + breedingChildDisplay(login).id + "\",\"weight\":" + (login ? 1 : 5) + ",\"chance\":" + (login ? 0.5 : 0.125)
                + "},{\"child\":{\"id\":\"minecraft:" + (login ? "clock" : "compass") + "\"},\"weight\":3,\"chance\":" + (login ? 0.625 : 0.75) + "}]}");
    }

    private static String breedingParent(ResourceLocation species, ResourceLocation display) {
        return "\"parent\":{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\",\"id\":\"" + species
                + "\"}" + (display == null ? "" : ",\"displayEntity\":\"" + display + "\"");
    }

    private static void writeCentrifugeFixture(boolean initial) throws IOException {
        String type = "{\"type\":\"resourcefulbees:centrifuge\",";
        if (initial) {
            // Hide a known bundled row for this whole connection, so restoring it is observable.
            write(recipeFile(COAL_CENTRIFUGE), type + "\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}");
            write(PACK.resolve("data/rbjei/tags/item/centrifuge_inputs.json"), "{\"values\":[\"minecraft:blaze_rod\"]}");
        } else Files.delete(recipeFile(CENTRIFUGE_LOGIN));
        String alternatives = initial
                ? "{\"item\":{\"id\":\"minecraft:clay_ball\",\"count\":2},\"weight\":2},"
                    + "{\"item\":{\"id\":\"minecraft:ghast_tear\",\"count\":4},\"weight\":6}"
                : "{\"item\":{\"id\":\"minecraft:feather\",\"count\":5},\"weight\":6},"
                    + "{\"item\":{\"id\":\"minecraft:spider_eye\",\"count\":6},\"weight\":4}";
        write(recipeFile(initial ? CENTRIFUGE_LOGIN : CENTRIFUGE_RELOAD), type
                + "\"ingredient\":\"#rbjei:centrifuge_inputs\",\"inputAmount\":" + (initial ? 3 : 7)
                + ",\"itemOutputs\":[{\"chance\":" + (initial ? 0.4 : 0.7) + ",\"pool\":[" + alternatives + "]}],"
                + "\"fluidOutputs\":[{\"chance\":" + (initial ? 0.65 : 0.35) + ",\"pool\":[{\"fluid\":{\"id\":\"minecraft:"
                + (initial ? "water" : "lava") + "\",\"amount\":" + (initial ? 617 : 349)
                + "},\"weight\":" + (initial ? 5 : 9) + "}]}]}");
    }

    private static Path recipeFile(ResourceLocation id) {
        return PACK.resolve("data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json");
    }

    private static void finish(Minecraft client, String text) throws IOException {
        stopping = true;
        write(RESULT, text + "\n");
        client.shutdown();
    }

    private static void write(Path file, String text) throws IOException {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void require(boolean condition, String error) { if (!condition) throw new AssertionError(error); }
}
