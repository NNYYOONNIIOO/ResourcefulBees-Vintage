package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class BeepediaBookChecks {
    private static final boolean BEE_ROW_INPUT = Boolean.getBoolean("resourcefulbees.smoke.beepediaBeeRowInput");
    // Reuse the localized probe's isolated client/world bootstrap, not the old book matrix.
    static final boolean ZH_CN_ONLY = BEE_ROW_INPUT || Boolean.getBoolean("resourcefulbees.smoke.beepediaZhCn");
    private static final boolean ZH_CN_SHELL = Boolean.getBoolean("resourcefulbees.smoke.beepediaZhCnShell");
    private static final boolean ZH_CN_LORE = Boolean.getBoolean("resourcefulbees.smoke.beepediaZhCnLore");
    private static final boolean ZH_CN_TRAIT_LABELS = Boolean.getBoolean("resourcefulbees.smoke.beepediaZhCnTraitLabels");
    private static final ResourceLocation COAL = PortContent.id("coal_bee");
    private static final ResourceLocation DUNGEON = PortContent.id("dungeon_bee");
    private static final ResourceLocation DRAGON = PortContent.id("dragon_bee"), WITHER = PortContent.id("wither");
    private static final ResourceLocation RAINBOW_BOTTLE = PortContent.id("rainbow_honey_bottle");
    private static final ResourceLocation RAINBOW_BUCKET = PortContent.id("rainbow_honey_bucket");
    private static final ResourceLocation RAINBOW_BLOCK = PortContent.id("rainbow_honey_block");
    private static final ResourceLocation TASTING_BOTTLE = PortContent.id("beepedia_tasting_honey_bottle");
    private static final boolean HONEY_FIXTURE = Boolean.getBoolean("resourcefulbees.smoke.beepediaHoneyFixture");
    private static final boolean TRAIT_FIXTURE = Boolean.getBoolean("resourcefulbees.smoke.beepediaTraitFixture");
    private static final int SORT_BUTTON = 1, BEES_CATEGORY = 10, HONEY_CATEGORY = 11, TRAITS_CATEGORY = 12;
    private static final int ALPHABETICAL_OPTION = 20, IDENTIFIER_OPTION = 21, DISCOVERY_TIME_OPTION = 22;
    private static final int BEE_TRAITS_TAB = 33;
    private static final Predicate<GuiButton> SIDEBAR_ROW = button -> button.id >= 100;
    private static final Predicate<GuiButton> UNDISCOVERED_ROW = sidebarLabel("Undiscovered");
    private static final Predicate<GuiButton> HIDDEN_BEE_ROW = UNDISCOVERED_ROW.and(button -> !button.enabled);
    private static final Field BUTTONS = ReflectionHelper.findField(GuiScreen.class, "buttonList", "field_146292_n");
    private static final Field OVERVIEW = ReflectionHelper.findField(GuiBeepedia.class, "beeOverview");
    private static final Field PRODUCTION = ReflectionHelper.findField(GuiBeepedia.class, "beeProduction");
    private static final Field SEARCH = ReflectionHelper.findField(GuiBeepedia.class, "search");
    private static final Field SELECTED_TRAIT = ReflectionHelper.findField(GuiBeepedia.class, "selectedTrait");
    private static final Method CLICK = ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a", int.class, int.class, int.class);
    private static final Method TYPE = ReflectionHelper.findMethod(GuiScreen.class, "keyTyped", "func_73869_a", char.class, int.class);
    private static final Field DETAIL_VIEWPORT = ReflectionHelper.findField(GuiBeepedia.class, "detailViewport");
    private static final Field VIEWPORT_OFFSET = ReflectionHelper.findField(DETAIL_VIEWPORT.getType(), "offset");
    private static final Field VIEWPORT_CONTENT_HEIGHT = ReflectionHelper.findField(DETAIL_VIEWPORT.getType(), "contentHeight");
    private static final Method PRECISE_SCROLL = ReflectionHelper.findMethod(GuiBeepedia.class, "scrollAt", "scrollAt", int.class, int.class, double.class);
    private static final Method SCROLL_AT = ReflectionHelper.findMethod(GuiBeepedia.class, "scrollAt", "scrollAt", int.class, int.class, int.class);
    private final OverviewChecks overview = Boolean.getBoolean("resourcefulbees.smoke.beepediaOverview")
            ? new OverviewChecks() : null;
    private final BeepediaSidebarChecks beeRowInput = BEE_ROW_INPUT ? new BeepediaSidebarChecks(true) : null;
    private final ProductionLayout production = new ProductionLayout();
    private final ProductionReload productionReload = Boolean.getBoolean("resourcefulbees.smoke.beepediaProductionReload")
            ? new ProductionReload() : null;
    private final BreedingChecks breeding = Boolean.getBoolean("resourcefulbees.smoke.beepediaBreeding")
            ? new BreedingChecks() : null;
    private volatile int step, sent = -1;
    private int beeId, ticks, oldTraitX, oldTraitY;

    boolean verify(WorldServer world, EntityPlayerMP player) {
        if (beeRowInput != null) return beeRowInput.verify(world, player);
        if (ZH_CN_ONLY) {
            if (step == 0) {
                give(player, BeepediaContent.CREATIVE);
                step = 1;
            }
            require(++ticks < 240, "timed out waiting for the client to open and verify the zh_cn book");
            return sent == 1;
        }
        if (overview != null) return overview.verify(world, player);
        if (breeding != null) return breeding.verify(world, player);
        if (step == 0) {
            require(BeepediaDiscovery.get(player).entries().isEmpty(), "commands did not clear the original book");
            give(player, BeepediaContent.SURVIVAL);
            EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(COAL, world);
            require(bee != null, "coal bee is not registered");
            bee.setPosition(player.posX + 2, player.posY + .25, player.posZ);
            bee.setNoAI(true);
            bee.setNoGravity(true);
            require(world.spawnEntity(bee), "could not spawn a book target");
            beeId = bee.getEntityId();
            ++step;
            return false;
        }
        require(++ticks < 240, "timed out at step " + step + " (last action " + sent + ")");
        if (step == 11 && productionReload != null) productionReload.serverTick(world, player);
        if (sent != step || ticks < 3) return false;
        if (step == 6 && !BeepediaDiscovery.get(player).when(COAL).isPresent()) return false;
        if (step == 11) revoke(world, player, COAL);
        if (step == 12) {
            require(BeepediaDiscovery.discover(player, COAL), "could not restore the Coal discovery");
            require(BeepediaDiscovery.discover(player, DRAGON), "could not discover the trait fixture bee");
        }
        if (step == 14) revoke(world, player, DRAGON);
        if (step == 15) give(player, BeepediaContent.CREATIVE);
        if (step == 17) {
            require(BeepediaDiscovery.get(player).entries().size() == 1 && BeepediaDiscovery.get(player).when(COAL).isPresent(),
                    "viewing the creative catalog granted discoveries");
            FMLLog.log.info("[coal smoke] Verified Beepedia trait cards and icon tooltip, localized sidebar rows, direct category clicks, detail and search/sort preservation, bee reselection and discovery gating");
            return true;
        }
        ticks = 0;
        ++step;
        return false;
    }

    void observe(Minecraft client) {
        if (beeRowInput != null) {
            beeRowInput.observe(client);
            return;
        }
        if (ZH_CN_ONLY) {
            if (step == 1 && sent != 1 && client.player != null && BeeTraitRuntime.current(true) != null
                    && open(client, BeepediaContent.CREATIVE)) {
                checkZhCnDetails(client, client.currentScreen);
                sent = 1;
            }
            return;
        }
        if (overview != null) {
            overview.observe(client);
            return;
        }
        if (breeding != null) {
            breeding.observe(client);
            return;
        }
        int phase = step;
        if (phase == 0 || sent == phase || client.player == null) return;
        GuiScreen screen = client.currentScreen;
        Predicate<GuiButton> coalRow = sidebarLabel(beeTypeName(COAL));
        String wither = I18n.format("trait_type.resourcefulbees.wither");
        switch (phase) {
            case 1: if (!open(client, BeepediaContent.SURVIVAL)) return; break;
            case 2:
                if (!(screen instanceof GuiBeepedia)) return;
                require(has(screen, HIDDEN_BEE_ROW) && !has(screen, coalRow), "blank survival book exposed a bee name");
                break;
            case 3: if (!click(screen, control(HONEY_CATEGORY, "Honey"))) return; break;
            case 4:
                if (!(screen instanceof GuiBeepedia)) return;
                search(screen, "rainbow");
                clickSidebar(screen, rainbowName());
                break;
            case 5:
                checkHoneyOverview(client, screen);
                client.displayGuiScreen(null);
                break;
            case 6:
                Entity bee = client.world.getEntityByID(beeId);
                if (!(bee instanceof EntityResourcefulBee) || screen != null) return;
                require(client.playerController.interactWithEntity(client.player, bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                        "interacting with a live bee did not use the book");
                break;
            case 7:
                if (!BeepediaDiscovery.get(client.player).when(COAL).isPresent() || !open(client, BeepediaContent.SURVIVAL)) return;
                break;
            case 8:
                if (!(screen instanceof GuiBeepedia)) return;
                require(!hasOverview(screen) && !has(screen, label("Overview"))
                        && tooltipAt(client, screen, beeX(screen) + 4, beeTop(screen) + 4).isEmpty(),
                        "reopening the book left the old detail or its honey tooltip on Home");
                require(has(screen, coalRow) && has(screen, HIDDEN_BEE_ROW), "survival catalog revealed more than the discovered bee");
                if (!click(screen, coalRow)) return;
                break;
            case 9: if (!click(screen, label("Production"))) return; break;
            case 10:
                if (BeeTraitRuntime.current(true) == null || !production.check(client, screen)) return;
                search(screen, "coal");
                break;
            case 11:
                require(has(screen, coalRow) && !has(screen, UNDISCOVERED_ROW), "search returned undiscovered species");
                if (productionReload != null) {
                    require(screen == production.openPage, "the Production page was reopened before world reload");
                    if (!productionReload.check(client, screen)) return;
                }
                break;
            case 12:
                if (BeepediaDiscovery.get(client.player).when(COAL).isPresent()) return;
                production.checkRevoked(client, screen);
                client.displayGuiScreen(null);
                break;
            case 13:
                if (!BeepediaDiscovery.get(client.player).when(DRAGON).isPresent() || !open(client, BeepediaContent.SURVIVAL)) return;
                break;
            case 14:
                if (!(screen instanceof GuiBeepedia)) return;
                checkTraitLinks(client, screen, wither);
                break;
            case 15:
                if (BeepediaDiscovery.get(client.player).when(DRAGON).isPresent()) return;
                // Try the last location of the removed row, including before a regular screen tick if the packet just landed.
                clickAt(screen, oldTraitX, oldTraitY, 0);
                screen.updateScreen();
                require(selectedTrait(screen) == null && !has(screen, label(wither)) && !has(screen, label("Overview"))
                        && !has(screen, sidebarLabel(beeTypeName(DRAGON))) && !hasOverview(screen), "revoked bee exposed a trait row or live click target");
                require(tooltipAt(client, screen, oldTraitX, oldTraitY).isEmpty(), "revoked bee still had an icon tooltip");
                client.displayGuiScreen(null);
                break;
            case 16: if (!open(client, BeepediaContent.CREATIVE)) return; break;
            case 17:
                if (!(screen instanceof GuiBeepedia)) return;
                require(has(screen, control(BEES_CATEGORY, "Bees")) && searchField(screen).getText().isEmpty()
                        && !has(screen, label("Overview")) && !hasOverview(screen) && selectedTrait(screen) == null,
                        "a new book inherited the old screen state");
                require(buttons(screen).stream().filter(SIDEBAR_ROW).filter(button -> button.enabled).count() > 1
                        && !has(screen, UNDISCOVERED_ROW), "creative book did not expose all catalog entries");
                ProductionLayout.checkNoProduction(client, screen);
                search(screen, "dragon");
                clickSidebar(screen, beeTypeName(DRAGON));
                clickAndUpdate(screen, BEE_TRAITS_TAB, "Traits");
                GuiButton card = traitCardButton(screen, wither);
                clickAt(screen, card.x + 5, card.y + 4, 1);
                require(WITHER.equals(selectedTrait(screen)), "creative book could not navigate the undiscovered bee's trait");
                type(screen, '\u001b', Keyboard.KEY_ESCAPE);
                require(client.currentScreen == null, "Escape did not close the book");
                break;
            default: throw new AssertionError(phase);
        }
        sent = phase;
    }

    private static void revoke(WorldServer world, EntityPlayerMP player, ResourceLocation bee) {
        MinecraftServer server = world.getMinecraftServer();
        require(server.getCommandManager().executeCommand(server, "resourcefulbees beepedia " + player.getName() + " remove " + bee) == 1,
                "could not revoke " + bee);
    }

    private static final class ProductionLayout {
        private static final int PITCH = 29, INPUT = 10, OUTPUT = 85;
        private static final Method SCROLL_FRACTION = ReflectionHelper.findMethod(GuiBeepedia.class,
                "scrollAt", "scrollAt", int.class, int.class, double.class);
        private static final Method DRAG = ReflectionHelper.findMethod(GuiScreen.class, "mouseClickMove", "func_146273_a", int.class, int.class, int.class, long.class);
        private static final Method RELEASE = ReflectionHelper.findMethod(GuiScreen.class, "mouseReleased", "func_146286_b", int.class, int.class, int.class);
        private GuiScreen openPage;
        private int tick, width, height, x, row, right;

        boolean check(Minecraft client, GuiScreen screen) {
            require(screen instanceof GuiBeepedia, "the Production page closed before rendering");
            if (openPage == null) {
                openPage = screen;
                width = screen.width;
                height = screen.height;
                screen.setWorldAndResolution(client, Math.max(400, width), Math.max(248, height));
                x = beeX(screen);
                row = firstRow(client, screen);
                right = secondColumn(screen);
                if (width == 512 && height == 384) {
                    require(x == 162 && beeTop(screen) == 52 && beeRight(screen) == 498 && beeBottom(screen) == 312
                            && right == 334 && row == 136 && namedButton(screen, "Production").y == 97,
                            "production viewport did not match the 512 x 384 reference");
                }
                checkBuiltin(client, screen, x, right, row);
                require(!hasOverview(screen), "the old production summary was not removed");
                require(tooltipAt(client, screen, x + 32, row + 8).isEmpty()
                        && tooltipAt(client, screen, right + 81, row + 8).isEmpty()
                        && tooltipAt(client, screen, x + OUTPUT + 16, row + 4).isEmpty()
                        && tooltipAt(client, screen, x + OUTPUT, row + 20).isEmpty(), "a non-slot area or exclusive slot edge had an item tooltip");
                clickAt(screen, x + INPUT, row + 4, 0);
                clickAt(screen, x + 32, row + 8, 0);
                clickAt(screen, right + OUTPUT, row + 4, 1);
                require(client.currentScreen == openPage && selectedTrait(screen) == null, "a production row navigated on click");
                ItemStack initial = tooltipAt(client, screen, x + OUTPUT, row + 4);
                require(initial.getItem() == PortContent.coalComb(), "the production section changed on click");
                BufferedImage frame = captureFrame(client, screen);
                saveFrame(client, frame, "beepedia-production-coal.png");
                checkSprite(client, frame, "hive", x + 32, row);
                checkSprite(client, frame, "apiary", right + 32, row + 3 * PITCH);
                renderedText(client, frame, "Beehives", x, row - 14, 0xffff00);
                renderedText(client, frame, "Apiaries", right, row - 14, 0xffff00);
                return false;
            }
            require(openPage == screen, "the Production page was replaced during the cycle");
            ++tick;
            if (tick < 19) return false;
            if (tick == 19) {
                itemTooltip(client, screen, x + INPUT, row + 4, PortContent.id("nest/acacia/1"));
                return false;
            }
            itemTooltip(client, screen, x + INPUT, row + 4, PortContent.id("nest/grass/1"));
            itemTooltip(client, screen, right + INPUT, row + 4, PortContent.id("apiary/1"));
            saveFrame(client, screen, "beepedia-production-cycle.png");
            checkCycle(client, screen);
            checkNarrowReference(client, screen);
            checkNarrow(client, screen);
            screen.setWorldAndResolution(client, width, height);
            require(has(screen, label("Production")), "resizing unexpectedly changed the selected view");
            FMLLog.log.info("[coal smoke] Verified Beepedia Production registered tier stacks, original house sprites, 20-tick cycling, inert slots and shared viewport scrolling");
            return true;
        }

        private static void checkBuiltin(Minecraft client, GuiScreen screen, int x, int right, int row) {
            itemTooltip(client, screen, x + INPUT, row + 4, PortContent.id("nest/acacia/1"));
            checkDefinitionOutputs(client, screen, x, right, row);
        }

        private static void checkDefinitionOutputs(Minecraft client, GuiScreen screen, int x, int right, int row) {
            int[] counts = {8, 16, 4, 8};
            for (int tier = 1; tier <= 4; ++tier) {
                int itemY = row + (tier - 1) * PITCH + 4;
                ItemStack nest = tooltipAt(client, screen, x + INPUT, itemY);
                ResourceLocation nestId = nest.getItem().getRegistryName();
                require(!nest.isEmpty() && nestId != null && "resourcefulbees".equals(nestId.getResourceDomain())
                                && nestId.getResourcePath().startsWith("nest/") && nestId.getResourcePath().endsWith("/" + tier),
                        "Expected a cycling nest of tier " + tier + ", got " + nest);
                expectStack(client, screen, x + OUTPUT, itemY, new ItemStack(PortContent.coalComb()));
                itemTooltip(client, screen, right + INPUT, itemY, PortContent.id("apiary/" + tier));
                Item apiaryItem = tier < 3 ? PortContent.coalComb() : Item.getItemFromBlock(PortContent.coalCombBlock());
                expectStack(client, screen, right + OUTPUT, itemY, new ItemStack(apiaryItem, counts[tier - 1]));
            }
        }

        private void checkCycle(Minecraft client, GuiScreen screen) {
            // Advance the open widget through the captured order. The preceding checks use live client ticks.
            String[] materials = {"grass", "jungle", "oak", "red_mushroom", "brown_mushroom", "netherrack", "warped_nylium",
                    "prismarine", "dark_oak", "spruce", "chorus", "warped", "wither", "birch", "crimson", "crimson_nylium", "acacia"};
            for (int i = 0; i < materials.length; i++) {
                if (i > 0) for (int j = 0; j < 20; j++) screen.updateScreen();
                for (int tier = 1; tier <= 4; tier++) {
                    itemTooltip(client, screen, x + INPUT, row + (tier - 1) * PITCH + 4,
                            PortContent.id("nest/" + materials[i] + "/" + tier));
                }
            }
        }

        private static void checkNarrowReference(Minecraft client, GuiScreen screen) {
            screen.setWorldAndResolution(client, 320, 240);
            int tabY = 59;
            require(beeX(screen) == 109 && beeTop(screen) == 14 && beeRight(screen) == 306 && beeBottom(screen) == 206
                    && secondColumn(screen) == 211 && firstRow(client, screen) == 98
                    && namedButton(screen, "Production").y == tabY, "320 x 240 production differs from the reference bounds");
            itemTooltip(client, screen, 119, 102, PortContent.id("nest/acacia/1"));
            itemTooltip(client, screen, 221, 102, PortContent.id("apiary/1"));
            require(tooltipAt(client, screen, 295, 103).isEmpty() && tooltipAt(client, screen, 296, 103).isEmpty()
                    && tooltipAt(client, screen, 307, 103).isEmpty(), "the clipped 320 x 240 apiary output still showed a tooltip");
            invokeScrollMouse(SCROLL_FRACTION, screen, 207, 110, -.05D);
            require(namedButton(screen, "Production").y == tabY, "subpixel wheel motion rounded up");
            invokeScrollMouse(SCROLL_FRACTION, screen, 207, 110, -.15D);
            require(namedButton(screen, "Production").y == tabY - 1, "fractional wheel motion did not truncate to one pixel");
            scrollAt(screen, 202, 34, -1);
            require(namedButton(screen, "Production").y == tabY - 3, "three-pixel cap did not move the header and tabs together");
            itemTooltip(client, screen, 221, 186, PortContent.id("apiary/4"));
            scrollAt(screen, 207, 206, 1);
            require(namedButton(screen, "Production").y == tabY - 3, "bottom boundary allowed the wheel through");
            Object before = ProductionReload.currentProduction(screen);
            clickAndUpdate(screen, "Production");
            require(namedButton(screen, "Production").y == tabY - 3 && ProductionReload.currentProduction(screen) == before,
                    "clicking the already-selected Production tab reset the scroll or hive cycle");
            scrollAt(screen, 202, 34, 1);
            invokeScrollMouse(SCROLL_FRACTION, screen, 295, 110, -.1D);
            require(namedButton(screen, "Production").y == tabY - 1, "visible right content edge did not receive wheel input");
            invokeScrollMouse(SCROLL_FRACTION, screen, 296, 110, -.1D);
            require(namedButton(screen, "Production").y == tabY - 2, "scrollbar gutter did not receive wheel input");
            invokeScrollMouse(SCROLL_FRACTION, screen, 305, 110, -.1D);
            require(namedButton(screen, "Production").y == tabY - 3, "last column of the scrollbar gutter did not receive wheel input");
            invokeScrollMouse(SCROLL_FRACTION, screen, 306, 110, .1D);
            require(namedButton(screen, "Production").y == tabY - 3, "exclusive outer right edge received wheel input");
            saveFrame(client, screen, "beepedia-production-reference-320.png");
            clickAndUpdate(screen, "Overview");
            clickAndUpdate(screen, "Production");
            require(namedButton(screen, "Production").y == tabY, "shorter Overview did not clamp the offset before returning to Production");
        }

        private static void checkNarrow(Minecraft client, GuiScreen screen) {
            screen.setWorldAndResolution(client, 220, 146);
            int x = beeX(screen), right = secondColumn(screen), row = firstRow(client, screen);
            int top = beeTop(screen), bottom = beeBottom(screen), tabY = top + 45;
            int track = beeRight(screen) - 8;
            itemTooltip(client, screen, x + INPUT, bottom - 1, PortContent.id("nest/acacia/1"));
            itemTooltip(client, screen, right + INPUT, bottom - 1, PortContent.id("apiary/1"));
            require(tooltipAt(client, screen, right + OUTPUT, bottom - 1).isEmpty(), "a horizontally clipped output had a tooltip");
            require(tooltipAt(client, screen, x + INPUT, bottom).isEmpty(), "a clipped input had a tooltip below the viewport");
            scrollAt(screen, x + INPUT, bottom, -1);
            scrollAt(screen, x + INPUT, top - 1, -1);
            require(namedButton(screen, "Production").y == tabY, "scrolling outside the viewport moved the tabs");
            scrollAt(screen, x + INPUT, top + 3, -1); // scrolling over the header moves the entire page
            require(namedButton(screen, "Production").y == tabY - 10, "one detent did not move the tabs with the production rows");
            itemTooltip(client, screen, x + INPUT, row + 4 - 10, PortContent.id("nest/acacia/1"));
            itemTooltip(client, screen, right + INPUT, row + 4 - 10, PortContent.id("apiary/1"));
            require(tooltipAt(client, screen, track + 3, row + 4 - 10).isEmpty(), "production registered a tooltip over its scrollbar");
            clickAndUpdate(screen, HONEY_CATEGORY, "Honey");
            clickAndUpdate(screen, BEES_CATEGORY, "Bees");
            search(screen, "coal");
            require(namedButton(screen, "Production").y == tabY - 10, "changing sidebar categories or search scrolled the production page");
            clearSearch(screen);

            BufferedImage frame = captureFrame(client, screen);
            saveFrame(client, frame, "beepedia-production-narrow.png");
            require(pixelAt(client, frame, track + 2, bottom - 3) == 0x58585a,
                    "production scrollbar track was not drawn");
            clickAt(screen, track + 3, bottom - 4, 0);
            require(namedButton(screen, "Production").y == tabY - 10, "scrollbar jumped on press");
            invokeScrollMouse(DRAG, screen, track + 40, bottom + 1, 0, 100L);
            require(namedButton(screen, "Production").y < tabY - 10, "dragging out of the viewport did not scroll");
            invokeScrollMouse(RELEASE, screen, track + 40, bottom + 1, 0);
            int afterDrag = namedButton(screen, "Production").y;
            invokeScrollMouse(DRAG, screen, track + 40, bottom + 9, 0, 150L);
            require(namedButton(screen, "Production").y == afterDrag, "scrollbar kept drag capture after release outside");

            scrollAt(screen, x + INPUT, top + 5, -100);
            require(!has(screen, label("Production")), "tabs scrolled out of view but were still registered for clicks");
            require(tooltipAt(client, screen, x + INPUT, top - 1).isEmpty(), "a clipped input had a tooltip above the viewport");
            itemTooltip(client, screen, x + INPUT, bottom - 8, PortContent.id("nest/acacia/4"));
            itemTooltip(client, screen, right + INPUT, bottom - 8, PortContent.id("apiary/4"));
            saveFrame(client, screen, "beepedia-production-narrow-end.png");
            scrollAt(screen, x + INPUT, top + 5, 100);
            require(namedButton(screen, "Production").y == tabY, "wheel did not return the page to its header");
            itemTooltip(client, screen, x + INPUT, bottom - 1, PortContent.id("nest/acacia/1"));

            scrollAt(screen, x + INPUT, top + 5, -1);
            clickAndUpdate(screen, SORT_BUTTON, "Alphabetical");
            clickAt(screen, x + INPUT, row + 4 - 10, 0); // The popup consumes even clicks over the other viewport.
            screen.updateScreen();
            require(namedButton(screen, "Production").y == tabY, "dismissing the sorting overlay did not reset Production to its header");
            scrollAt(screen, x + INPUT, top + 5, -1);
            search(screen, "coal");
            clickSidebar(screen, beeTypeName(COAL));
            require(hasOverview(screen), "reselecting the same bee did not reopen Overview");
            clickAndUpdate(screen, "Production");
            require(namedButton(screen, "Production").y == tabY - 10, "scroll should survive selection when both pages are still scrollable");
            clearSearch(screen);
        }

        private static int pixelAt(Minecraft client, BufferedImage frame, int x, int y) {
            int scale = new ScaledResolution(client).getScaleFactor();
            return frame.getRGB(x * scale, y * scale) & 0xffffff;
        }

        private static void invokeScrollMouse(Method method, GuiScreen screen, Object... args) {
            try { method.invoke(screen, args); }
            catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }

        void checkRevoked(Minecraft client, GuiScreen screen) {
            require(openPage == screen, "the Production page was not open when its bee was revoked");
            int x = beeX(screen), itemY = beeTop(screen) + 70 + client.fontRenderer.FONT_HEIGHT + 5 + 4;
            clickAt(screen, x + OUTPUT, itemY, 0); // Update through the production GUI input path, not a reopen.
            require(!has(screen, label("Production")) && !hasOverview(screen)
                    && tooltipAt(client, screen, x + OUTPUT, itemY).isEmpty(), "the revoked bee still exposed production");
            saveFrame(client, screen, "beepedia-production-revoked.png");
        }

        static void checkNoProduction(Minecraft client, GuiScreen screen) {
            search(screen, "dungeon");
            clickSidebar(screen, beeTypeName(DUNGEON));
            clickAndUpdate(screen, "Production");
            int x = beeX(screen), itemY = firstRow(client, screen) + 4;
            require(!BeeTraitRuntime.clientHives().stream().anyMatch(row -> DUNGEON.equals(row.bee))
                    && tooltipAt(client, screen, x + INPUT, itemY).isEmpty()
                    && tooltipAt(client, screen, x + OUTPUT, itemY).isEmpty(), "a bee with no comb variation exposed a production stack");
            BufferedImage frame = captureFrame(client, screen);
            String message = "No production data.";
            int center = x + Math.round((beeRight(screen) - x) * .5F);
            renderedText(client, frame, message, center - Math.round(client.fontRenderer.getStringWidth(message) * .5F),
                    beeTop(screen) + 70, 0x555555);
            saveFrame(client, frame, "beepedia-production-no-data.png");
            clearSearch(screen);
        }

        private static int secondColumn(GuiScreen screen) {
            int x = beeX(screen);
            return x + (beeRight(screen) - x - 8) / 2 + 8;
        }

        private static int firstRow(Minecraft client, GuiScreen screen) {
            GuiButton tab = namedButton(screen, "Production");
            return tab.y + tab.height + 5 + client.fontRenderer.FONT_HEIGHT + 5;
        }

        private static void scrollAt(GuiScreen screen, int x, int y, int delta) {
            try { SCROLL_AT.invoke(screen, x, y, delta); }
            catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }

        private static void expectStack(Minecraft client, GuiScreen screen, int x, int y, ItemStack expected) {
            ItemStack got = tooltipAt(client, screen, x, y);
            require(ItemStack.areItemStacksEqual(got, expected), "expected exact production stack " + expected + " at " + x + "," + y + ", got " + got);
        }

        private static void checkSprite(Minecraft client, BufferedImage frame, String sprite, int x, int y) {
            ResourceLocation path = PortContent.id("textures/gui/sprites/beepedia/" + sprite + ".png");
            try (IResource resource = client.getResourceManager().getResource(path)) {
                BufferedImage texture = ImageIO.read(resource.getInputStream());
                require(texture != null && texture.getWidth() == 50 && texture.getHeight() == 25, "bad production sprite " + path);
                int scale = new ScaledResolution(client).getScaleFactor(), center = scale / 2;
                int compared = 0, matches = 0;
                for (int sy = 0; sy < 24; ++sy) for (int sx = 0; sx < 50; ++sx) {
                    int texel = (int) ((sy + (center + 0.5) / scale) * 25 / 24);
                    int expected = texture.getRGB(sx, texel);
                    if ((expected >>> 24) != 255) continue;
                    ++compared;
                    if ((frame.getRGB((x + sx) * scale + center, (y + sy) * scale + center) & 0xffffff) == (expected & 0xffffff)) ++matches;
                }
                require(compared > 100 && matches * 4 >= compared * 3, "the original " + sprite + " pixels were not drawn in the expected 50x24 rectangle (matched " + matches + "/" + compared + ")");
            } catch (IOException ex) { throw new IllegalStateException("Could not compare production sprite " + path, ex); }
        }
    }

    private static final class ProductionReload {
        private static final ResourceLocation PRIMARY = new ResourceLocation("rbtest", "hive/000_beepedia_production");
        private static final ResourceLocation LATER = new ResourceLocation("rbtest", "hive/001_beepedia_production");
        private static final String PREFIX = "{\"type\":\"resourcefulbees:hive\",\"bees\":\"resourcefulbees:coal_bee\"";
        private static final int SPARSE = 1, EMPTY = 2, RESTORED = 3;
        private volatile int requested;
        private int applied; // Server thread only.
        private BeeTraitData previous; // Client thread only.
        private Object openProduction;
        private int width, height;

        void serverTick(WorldServer world, EntityPlayerMP player) {
            int request = requested;
            if (request == applied) return;
            Path path = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/beepedia-production-smoke.zip");
            try {
                if (applied != 0) Files.delete(path);
                if (request != RESTORED) writePack(path, request);
            } catch (IOException ex) { throw new IllegalStateException("Could not set up Beepedia production pack " + path, ex); }
            require(world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload") == 1,
                    "could not reload the world-only production pack (phase " + request + ")");
            EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(COAL, world);
            require(bee != null, "missing registered Coal bee for world recipe check");
            ItemStack hive = HiveRecipes.hiveOutput(HiveTier.TWO, bee), apiary = HiveRecipes.apiaryOutput(ApiaryTier.THREE, bee);
            if (request == SPARSE) {
                require(HiveRecipes.hiveOutput(HiveTier.ONE, bee).isEmpty()
                                && ItemStack.areItemStacksEqual(hive, new ItemStack(Items.DYE, 13, 4))
                                && ItemStack.areItemStacksEqual(apiary, catEgg()), "live first recipe did not replace the default production");
            } else if (request == EMPTY) {
                require(hive.isEmpty() && apiary.isEmpty(), "the empty recipe did not suppress live production outputs");
            } else {
                require(ItemStack.areItemStacksEqual(hive, new ItemStack(PortContent.coalComb()))
                                && ItemStack.areItemStacksEqual(apiary, new ItemStack(PortContent.coalCombBlock(), 4)),
                        "the live production outputs did not recover on removal");
            }
            applied = request;
        }

        private static void writePack(Path path, int request) throws IOException {
            Files.createDirectories(path.getParent());
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path, StandardOpenOption.CREATE_NEW))) {
                write(zip, "pack.mcmeta", "{\"pack\":{\"description\":\"Beepedia Production smoke\",\"min_format\":101,\"max_format\":101}}");
                if (request == SPARSE) {
                    write(zip, recipePath(PRIMARY), PREFIX + ",\"hiveCombs\":{\"resourcefulbees:t2\":{\"id\":\"minecraft:lapis_lazuli\",\"count\":13}},"
                            + "\"apiaryCombs\":{\"resourcefulbees:t3\":{\"id\":\"minecraft:cat_spawn_egg\",\"count\":2}}}");
                    write(zip, recipePath(LATER), PREFIX + ",\"hiveCombs\":{\"resourcefulbees:t1\":\"minecraft:diamond\",\"resourcefulbees:t2\":\"minecraft:emerald\"},"
                            + "\"apiaryCombs\":{\"resourcefulbees:t4\":\"minecraft:gold_ingot\"}}");
                } else {
                    // Replace the generated rule at the same ID, so there are no Coal display rows at all.
                    write(zip, recipePath(PortContent.id("hive/coal_bee_hive_output")), PREFIX + "}");
                }
            }
        }

        private static String recipePath(ResourceLocation id) {
            return "data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json";
        }

        private static void write(ZipOutputStream zip, String path, String content) throws IOException {
            zip.putNextEntry(new ZipEntry(path));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        boolean check(Minecraft client, GuiScreen screen) {
            if (requested == 0) {
                width = screen.width;
                height = screen.height;
                screen.setWorldAndResolution(client, 400, 240);
                openProduction = currentProduction(screen);
                require(openProduction != null, "the fixture did not begin with a Production page");
                requestNext();
                return false;
            }
            if (BeeTraitRuntime.current(true) == previous) return false;
            List<HiveDisplay> coal = BeeTraitRuntime.clientHives().stream().filter(display -> COAL.equals(display.bee)).collect(Collectors.toList());
            String phase;
            if (requested == SPARSE) {
                require(coal.stream().filter(display -> PRIMARY.equals(display.recipe)).count() == 2
                                && coal.stream().anyMatch(display -> LATER.equals(display.recipe))
                                && coal.stream().anyMatch(display -> PRIMARY.equals(display.recipe) && !display.apiary && display.tier == 2
                                        && ItemStack.areItemStacksEqual(display.output(), new ItemStack(Items.DYE, 13, 4)))
                                && coal.stream().anyMatch(display -> PRIMARY.equals(display.recipe) && display.apiary && display.tier == 3
                                        && ItemStack.areItemStacksEqual(display.output(), catEgg())),
                        "the received machine snapshot lacked the exact sparse and later Coal rules");
                phase = "sparse";
            } else if (requested == EMPTY) {
                require(coal.isEmpty(), "the all-empty replacement still published a machine row for Coal");
                phase = "empty";
            } else {
                require(coal.size() == 8 && coal.stream().allMatch(display -> PortContent.id("hive/coal_bee_hive_output").equals(display.recipe)),
                        "removing the pack did not restore the decoded built-in machine rows");
                phase = "restored";
            }
            int x = beeX(screen), right = ProductionLayout.secondColumn(screen), row = ProductionLayout.firstRow(client, screen);
            ProductionLayout.checkDefinitionOutputs(client, screen, x, right, row);
            require(currentProduction(screen) == openProduction, "an unrelated recipe reload rebuilt the production widgets");
            saveFrame(client, screen, "beepedia-production-world-" + phase + ".png");
            if (requested == RESTORED) {
                screen.setWorldAndResolution(client, width, height);
                FMLLog.log.info("[coal smoke] Verified three changed HiveRecipe snapshots and unchanged definition outputs on the same open Beepedia Production page");
                return true;
            }
            requestNext();
            return false;
        }

        private static ItemStack catEgg() {
            ResourceLocation cat = new ResourceLocation("farmers_future_delight", "cat");
            require(ForgeRegistries.ENTITIES.containsKey(cat), "the pinned FFD cat was not registered");
            ItemStack egg = new ItemStack(Items.SPAWN_EGG, 2);
            ItemMonsterPlacer.applyEntityIdToItemStack(egg, cat);
            return egg;
        }

        private static Object currentProduction(GuiScreen screen) {
            try { return PRODUCTION.get(screen); }
            catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }

        private void requestNext() {
            previous = BeeTraitRuntime.current(true);
            ++requested;
        }
    }

    private static void checkZhCnDetails(Minecraft client, GuiScreen screen) {
        String language = client.getLanguageManager().getCurrentLanguage().getLanguageCode();
        require("zh_cn".equals(language) && "zh_cn".equals(client.gameSettings.language), "expected loaded zh_cn, got "
                + language + " (options: " + client.gameSettings.language + ')');
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()) && ffd != null && "1.7.1".equals(ffd.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")), "expected Forge 2859, FFD 1.7.1 and Java 8u202");
        require(client.displayWidth == 1024 && client.displayHeight == 768 && new ScaledResolution(client).getScaleFactor() == 2,
                "expected the 1024x768 client at GUI scale 2");
        BufferedImage home = captureFrame(client, screen); // Let Home paint before selecting a Honey header.
        if (ZH_CN_TRAIT_LABELS) {
            checkZhCnTraitLabels(client, screen);
            FMLLog.log.info("[beepedia zh_cn] Trait labels PASS: language={}, Forge={}, FFD={}, Java={}; 13 dynamic labels",
                    language, ForgeVersion.getVersion(), ffd.getVersion(), System.getProperty("java.version"));
            return;
        }
        if (ZH_CN_LORE) {
            checkZhCnLore(client, screen, "abbee_bee", "\u8e66\u8e66\u5c0f\u5154\u3002", 0xffffff, "absent-");
            checkZhCnLore(client, screen, "kitten_bee", "\u5c0f\u5c0f\u7684\u732b\u54aa\u871c\u8702\uff0c\u771f\u53ef\u7231\u3002", 0xff55ff, "Dawn_Felstar");
            checkZhCnLore(client, screen, "oreo_bee", "\u4e00\u53ea\u7f8e\u5473\u7684\u871c\u8702\u3002", 0x55ffff, "Epic_Oreo");
            checkZhCnLore(client, screen, "starry_bee", "\u53bb\u6458\u661f\u661f\u5427\uff01", 0xffffff, "Lady Lexxie");
            FMLLog.log.info("[beepedia zh_cn] Lore PASS: language={}, Forge={}, FFD={}, Java={}; 4 authored lore rows and credits",
                    language, ForgeVersion.getVersion(), ffd.getVersion(), System.getProperty("java.version"));
            return;
        }
        if (ZH_CN_SHELL) checkZhCnShell(client, screen, home);
        clickAndUpdate(screen, button -> button.id == TRAITS_CATEGORY, "Traits category");
        checkZhCnDetail(client, screen, "courier", "\u4fe1\u4f7f", true); // 信使
        checkZhCnDetail(client, screen, "sculk", "\u5e7d\u533f", true); // 幽匿
        clickAndUpdate(screen, button -> button.id == HONEY_CATEGORY, "Honey category");
        checkZhCnDetail(client, screen, "rainbow", "\u5f69\u8679", false); // 彩虹
        checkZhCnDetail(client, screen, "catnip", "\u732b\u8584\u8377", false); // 猫薄荷
        checkZhCnDetail(client, screen, "starry", "\u661f\u5149", false); // 星光
        FMLLog.log.info("[beepedia zh_cn] PASS: language={}, Forge={}, FFD={}, Java={}; 2 trait titles, 2 ability names, 3 honey titles",
                language, ForgeVersion.getVersion(), ffd.getVersion(), System.getProperty("java.version"));
    }

    private static void checkZhCnTraitLabels(Minecraft client, GuiScreen screen) {
        clickAndUpdate(screen, button -> button.id == TRAITS_CATEGORY, "Traits category");
        checkZhCnTraitRows(client, screen, "blaze",
                new int[]{61, 91, 106, 121, 136, 211}, new boolean[]{true, false, false, false, false, false},
                "\u70b9\u71c3", "\u9ad8\u6e29\u5730\u9762", "\u63a5\u89e6\u706b\u7130", "\u7194\u5ca9", "\u7740\u706b", "\u706b\u7130");
        checkZhCnTraitRows(client, screen, "creeper", new int[]{61}, new boolean[]{true}, "\u7206\u70b8");
        checkZhCnTraitRows(client, screen, "desert", new int[]{61}, new boolean[]{false}, "\u4ed9\u4eba\u638c");
        checkZhCnTraitRows(client, screen, "can_swim", new int[]{61}, new boolean[]{false}, "\u6eba\u6c34");
        checkZhCnTraitRows(client, screen, "wither", new int[]{102}, new boolean[]{false}, "\u51cb\u96f6");
        int teleportLines = client.fontRenderer.listFormattedStringToWidth(traitText("ability.teleport"), beeRight(screen) - beeX(screen)).size();
        checkZhCnTraitRows(client, screen, "ender", new int[]{97 + teleportLines * 9}, new boolean[]{false}, "\u4f20\u9001\u95e8");
        checkZhCnTraitRows(client, screen, "starry", new int[]{61}, new boolean[]{true}, "\u865a\u7a7a\u4f24\u5bb3");
        wheelDetail(screen, beeX(screen) + 4, beeTop(screen), -100);
        int bottom = beeBottom(screen) - 42; // Damaging aura, one 24-pixel row before the final potion aura.
        // The fixed bundled Starry definition has uppercase MAGIC and decodes to the generic source.
        String source = "\u901a\u7528\u4f24\u5bb3 V";
        BufferedImage frame = captureFrame(client, screen);
        saveFrame(client, frame, "beepedia-zh-cn-trait-starry-aura.png");
        renderedText(client, frame, source, beeX(screen), bottom, 0xaaaaaa, true, beeRight(screen) - 10);
        FMLLog.log.info("[beepedia zh_cn] resourcefulbees:starry-aura labels={}", source);
    }

    private static void checkZhCnTraitRows(Minecraft client, GuiScreen screen, String id, int[] rows, boolean[] shadows,
                                          String... labels) {
        openTraitRow(screen, id);
        expectOffset(screen, 0);
        BufferedImage frame = captureFrame(client, screen);
        int x = beeX(screen), top = beeTop(screen), right = beeRight(screen) - 10;
        for (int index = 0; index < labels.length; index++) {
            renderedText(client, frame, labels[index], x, top + rows[index], 0xffffff, shadows[index], right);
        }
        saveFrame(client, frame, "beepedia-zh-cn-trait-" + id + ".png");
        FMLLog.log.info("[beepedia zh_cn] resourcefulbees:{} labels={}", id, String.join("/", labels));
    }

    private static void checkZhCnLore(Minecraft client, GuiScreen screen, String path, String expected, int color, String author) {
        clearSearch(screen);
        search(screen, path);
        require(buttons(screen).stream().filter(SIDEBAR_ROW).count() == 1, "expected one bee row for " + path);
        clickAndUpdate(screen, SIDEBAR_ROW, "bee row for " + path);
        require(hasOverview(screen), "missing bee Overview for " + path);
        BufferedImage frame = captureFrame(client, screen);
        int left = beeX(screen), right = beeRight(screen), y = beeTop(screen) + 70;
        int textX = left + (right - left - client.fontRenderer.getStringWidth(expected)) / 2;
        renderedText(client, frame, expected, textX, y, color, false, right);
        String credit = "\u00a77- \u00a76" + author;
        OverviewChecks.centeredText(client, frame, credit, left, right, y + 14, 0xaaaaaa);
        OverviewChecks.centeredText(client, frame, credit, left, right, y + 14, 0xffaa00);
        saveFrame(client, frame, "beepedia-zh-cn-" + path + ".png");
        FMLLog.log.info("[beepedia zh_cn] resourcefulbees:{} lore={}; credit={}", path, expected, author);
    }

    private static void checkZhCnShell(Minecraft client, GuiScreen screen, BufferedImage home) {
        String bees = "\u871c\u8702", honey = "\u8702\u871c", traits = "\u7279\u8d28";
        String name = "\u6309\u540d\u79f0", id = "\u6309\u6807\u8bc6\u7b26", time = "\u6309\u53d1\u73b0\u65f6\u95f4";
        checkZhCnButton(client, screen, home, BEES_CATEGORY, bees, 0);
        checkZhCnButton(client, screen, home, HONEY_CATEGORY, honey, 0);
        checkZhCnButton(client, screen, home, TRAITS_CATEGORY, traits, 0);
        checkZhCnButton(client, screen, home, SORT_BUTTON, name, 6);

        GuiTextField field = searchField(screen);
        clickAt(screen, field.x + 1, field.y + 1, 0);
        type(screen, '\t', Keyboard.KEY_TAB);
        type(screen, '\r', Keyboard.KEY_RETURN);
        screen.updateScreen();
        BufferedImage dropdown = captureFrame(client, screen);
        checkZhCnButton(client, screen, dropdown, ALPHABETICAL_OPTION, name, 4);
        checkZhCnButton(client, screen, dropdown, IDENTIFIER_OPTION, id, 4);
        checkZhCnButton(client, screen, dropdown, DISCOVERY_TIME_OPTION, time, 4);

        type(screen, '\0', Keyboard.KEY_DOWN);
        type(screen, '\r', Keyboard.KEY_RETURN);
        screen.updateScreen();
        require(has(screen, control(SORT_BUTTON, id)) && has(screen, control(IDENTIFIER_OPTION, id)),
                "keyboard selection did not update the active sort with the menu open");
        type(screen, '\u001b', Keyboard.KEY_ESCAPE);
        screen.updateScreen();
        require(client.currentScreen == screen && has(screen, control(SORT_BUTTON, id))
                        && !has(screen, control(ALPHABETICAL_OPTION, name)), "Escape did not close only the sort menu");
        FMLLog.log.info("[beepedia zh_cn] Shell PASS: tabs={}/{}/{} sort={}/{}/{} keyboard=PASS", bees, honey, traits, name, id, time);
    }

    private static void checkZhCnButton(Minecraft client, GuiScreen screen, BufferedImage frame, int id, String expected, int inset) {
        GuiButton button = namedButton(screen, control(id, expected), expected + " (ID " + id + ")");
        int x = button.x + inset;
        if (inset == 0) {
            x += Math.round(button.getButtonWidth() * .5F) - Math.round(client.fontRenderer.getStringWidth(expected) * .5F);
        }
        renderedText(client, frame, expected, x, button.y + button.height / 2 - client.fontRenderer.FONT_HEIGHT / 2, 0xffffff);
    }

    private static void checkZhCnDetail(Minecraft client, GuiScreen screen, String path, String expected, boolean trait) {
        clearSearch(screen);
        search(screen, path); // Find the stock row by ID, not by looking up the translation under test.
        require(buttons(screen).stream().filter(SIDEBAR_ROW).count() == 1, "expected one catalog result for " + path);
        clickAndUpdate(screen, SIDEBAR_ROW, "catalog result for " + path);
        BufferedImage frame = captureFrame(client, screen);
        saveFrame(client, frame, "beepedia-zh-cn-" + path + ".png");
        int x = beeX(screen), top = beeTop(screen), right = beeRight(screen) - 10;
        String id = PortContent.id(path).toString();
        renderedText(client, frame, id, x + 38, top + 23, 0x808080);
        renderedText(client, frame, expected, x + 38, top + 13, trait ? 0x555555 : 0xffffff, false, right);
        // The bundled Courier and Sculk traits each have one ability and no sections before it.
        if (trait) renderedText(client, frame, expected, x, top + 61, 0xffffff, false, right);
        FMLLog.log.info("[beepedia zh_cn] {} title={}{}", id, expected, trait ? "; ability=" + expected : "");
    }

    private static void checkHoneyOverview(Minecraft client, GuiScreen screen) {
        require(screen instanceof GuiBeepedia, "honey page closed before rendering");
        int width = screen.width, height = screen.height;
        screen.setWorldAndResolution(client, 512, 384);
        try {
            int x = 162, top = 52, right = 498, bottom = 312, forms = 98, viewRight = 488;
            require(x == beeX(screen) && top == beeTop(screen) && right == beeRight(screen) && bottom == beeBottom(screen),
                    "512 x 384 Honey viewport differs from the reference bounds");
            itemTooltip(client, screen, x + 4, top + 4, RAINBOW_BOTTLE);
            itemTooltip(client, screen, viewRight - 1, top + 4, RAINBOW_BOTTLE); // filled header widget, not just the bottle pixels
            require(tooltipAt(client, screen, viewRight, top + 4).isEmpty(), "the clipped header was hoverable over the gutter");
            itemTooltip(client, screen, x + 4, forms + 4, RAINBOW_BOTTLE);
            itemTooltip(client, screen, x + 62, forms, RAINBOW_BUCKET);
            itemTooltip(client, screen, x + 124, forms + 4, RAINBOW_BLOCK);
            require(tooltipAt(client, screen, x + 62 + 16, forms + 4).isEmpty()
                    && tooltipAt(client, screen, x + 62, forms + 23).isEmpty(), "the Bucket caption or right edge had an item tooltip");
            clickAt(screen, x + 62, forms + 4, 0);
            require(client.currentScreen == screen && selectedTrait(screen) == null, "a honey form navigated on click");
            BufferedImage frame = captureFrame(client, screen);
            require(ProductionLayout.pixelAt(client, frame, x + 4, top + 38) == 0x58585a
                    && ProductionLayout.pixelAt(client, frame, x + 4, top + 39) == 0x8c8d90, "missing two-pixel header divider");
            renderedText(client, frame, "Bottle", x, 118, 0xffffff);
            renderedText(client, frame, "Bucket", x + 62, 118, 0xffffff);
            renderedText(client, frame, "Block", x + 124, 118, 0xffffff);
            renderedText(client, frame, "Food", x, 138, 0xffff00);
            require(ProductionLayout.pixelAt(client, frame, x + 2, 156) == ProductionLayout.pixelAt(client, frame, x + 2, 151),
                    "unused hunger slots drew an empty-bar backing");
            require(ProductionLayout.pixelAt(client, frame, x + 75, 156) == 0xd7977a,
                    "original partial-hunger sprite was not rendered at x+72");
            honeyProperty(client, frame, "Nutrition", "3", x, viewRight, 168);
            honeyProperty(client, frame, "Consume Time", "2s", x, viewRight, 213);
            renderedText(client, frame, I18n.format(MobEffects.GLOWING.getName()), x + 24, 244, 0x55ff7f);
            renderedText(client, frame, "02:00", x + 24, 255, 0xaaaaaa);
            require(tooltipAt(client, screen, x + 7, 249).isEmpty(), "effect icon was given a tooltip");
            honeyProperty(client, frame, "Speed Factor", "0.4", x, viewRight, 286);
            saveFrame(client, frame, "beepedia-honey-rainbow-512.png");

            sortByIdentifier(screen);
            ProductionLayout.scrollAt(screen, x + 4, top + 4, -1);
            renderedText(client, captureFrame(client, screen), "Bottle", x, 108, 0xffffff);
            ProductionLayout.invokeScrollMouse(ProductionLayout.SCROLL_FRACTION, screen, x + 4, top + 4, -.05D);
            renderedText(client, captureFrame(client, screen), "Bottle", x, 108, 0xffffff);
            ProductionLayout.invokeScrollMouse(ProductionLayout.SCROLL_FRACTION, screen, x + 4, top + 4, -.25D);
            ProductionLayout.scrollAt(screen, x + 4, bottom, -1);
            ProductionLayout.scrollAt(screen, right, top + 4, -1);
            ProductionLayout.scrollAt(screen, x + 4, top - 1, -1);
            renderedText(client, captureFrame(client, screen), "Bottle", x, 106, 0xffffff);
            ProductionLayout.scrollAt(screen, right - 1, top + 4, -1);
            renderedText(client, captureFrame(client, screen), "Bottle", x, 96, 0xffffff);
            ProductionLayout.scrollAt(screen, x + 4, top + 4, -1000);
            checkRainbowFluid(client, screen, x, viewRight);

            clickAndUpdate(screen, BEES_CATEGORY, "Bees");
            require("rainbow".equals(searchField(screen).getText()) && has(screen, control(SORT_BUTTON, "Identifier")),
                    "switching to Bees changed the honey page's sidebar search or sort");
            clearSearch(screen);
            require(has(screen, HIDDEN_BEE_ROW), "switching to Bees did not show the hidden species");
            search(screen, "dragon");
            require(!has(screen, SIDEBAR_ROW), "search matched an undiscovered bee while viewing honey");
            checkRainbowFluid(client, screen, x, viewRight);
            clearSearch(screen);
            search(screen, "rainbow");
            clickAndUpdate(screen, HONEY_CATEGORY, "Honey");
            clickSidebar(screen, rainbowName());
            checkRainbowFluid(client, screen, x, viewRight);
            clearSearch(screen);
            search(screen, "catnip");
            clickSidebar(screen, I18n.format("honey_type.resourcefulbees.catnip"));
            honeyProperty(client, captureFrame(client, screen), "Fall Distance Modifier", "0.5", x, viewRight, 254);
            ProductionLayout.scrollAt(screen, x + 4, top + 4, -1000);
            honeyProperty(client, captureFrame(client, screen), "Hydrates Farmland", I18n.format("gui.no"), x, viewRight, 303);
            clearSearch(screen);
            search(screen, "rainbow");
            clickSidebar(screen, rainbowName());
            frame = checkRainbowFluid(client, screen, x, viewRight);
            saveFrame(client, frame, "beepedia-honey-rainbow-fluid.png");
            ProductionLayout.scrollAt(screen, x + 4, top + 4, 1000);
            frame = captureFrame(client, screen);
            renderedText(client, frame, rainbowName(), x + 38, top + 13, 0xffffff);
            renderedText(client, frame, "resourcefulbees:rainbow", x + 38, top + 23, 0x808080);
            itemTooltip(client, screen, x + 46, top + 17, RAINBOW_BOTTLE);
            saveFrame(client, frame, "beepedia-honey-rainbow-reselected.png");

            screen.setWorldAndResolution(client, 320, 240);
            require(beeX(screen) == 109 && beeTop(screen) == 14 && beeRight(screen) == 306 && beeBottom(screen) == 206,
                    "320 x 240 Honey viewport differs from the reference bounds");
            itemTooltip(client, screen, 113, 64, RAINBOW_BOTTLE);
            itemTooltip(client, screen, 175, 64, RAINBOW_BUCKET);
            itemTooltip(client, screen, 237, 64, RAINBOW_BLOCK);
            saveFrame(client, screen, "beepedia-honey-rainbow-320.png");
            ProductionLayout.invokeScrollMouse(ProductionLayout.SCROLL_FRACTION, screen, 113, 20, -5.4D);
            require(tooltipAt(client, screen, 237, 13).isEmpty() && tooltipAt(client, screen, 237, 22).isEmpty(),
                    "the scrolled form icon was hoverable outside its visible rectangle");
            itemTooltip(client, screen, 237, 14, RAINBOW_BLOCK);
            clickAt(screen, 301, 24, 0);
            itemTooltip(client, screen, 237, 14, RAINBOW_BLOCK); // pressing the track has no jump
            ProductionLayout.invokeScrollMouse(ProductionLayout.DRAG, screen, 326, 211, 0, 100L);
            ProductionLayout.invokeScrollMouse(ProductionLayout.RELEASE, screen, 326, 211, 0);
            ProductionLayout.invokeScrollMouse(ProductionLayout.DRAG, screen, 326, 20, 0, 150L);
            honeyProperty(client, captureFrame(client, screen), "Hydrates Farmland", I18n.format("gui.no"), 109, 296, 197);

            // At a width that cannot hold the third form, it is clipped, not reflowed onto another row.
            screen.setWorldAndResolution(client, 220, 156);
            int narrowX = beeX(screen), narrowForms = beeTop(screen) + 46;
            itemTooltip(client, screen, narrowX + 64, narrowForms + 4, RAINBOW_BUCKET);
            require(tooltipAt(client, screen, narrowX + 124, narrowForms + 4).isEmpty()
                    && tooltipAt(client, screen, narrowX + 4, narrowForms + 34 + 4).isEmpty(), "the clipped Block slot was hoverable or reflowed");

            if (HONEY_FIXTURE) {
                screen.setWorldAndResolution(client, 320, 240);
                drawFrame(client, screen, -1, -1); // The upstream fixture selection occurs after the right pane has painted.
                checkReferenceHoneyFixtures(client, screen);
                screen.setWorldAndResolution(client, 512, 384);
                checkBottleOnlyHoney(client, screen);
            }
        } finally {
            screen.setWorldAndResolution(client, width, height);
        }
        FMLLog.log.info("[coal smoke] Verified Beepedia Honey: two viewport sizes, registered form tooltips, fixed rows, display values, drag, fractional wheel and selection clamping");
    }

    private static BufferedImage checkRainbowFluid(Minecraft client, GuiScreen screen, int x, int viewRight) {
        BufferedImage frame = captureFrame(client, screen);
        honeyProperty(client, frame, "Motion Scale", "0.014", x, viewRight, 183);
        honeyProperty(client, frame, "Fall Distance Modifier", "0.5", x, viewRight, 198);
        honeyProperty(client, frame, "Hydrates Farmland", I18n.format("gui.no"), x, viewRight, 303);
        return frame;
    }

    private static void checkReferenceHoneyFixtures(Minecraft client, GuiScreen screen) {
        int x = 109, right = 296;
        ProductionLayout.scrollAt(screen, x + 4, 18, -1000);
        clearSearch(screen);
        search(screen, "probe_plain");
        clickSidebar(screen, I18n.format("honey_type.resourcefulbees.probe_plain"));
        honeyProperty(client, captureFrame(client, screen), "Hydrates Farmland", I18n.format("gui.no"), x, right, 197);
        ProductionLayout.scrollAt(screen, x + 4, 18, 1000);
        BufferedImage frame = captureFrame(client, screen);
        renderedText(client, frame, "resourcefulbees:probe_plain", x + 38, 37, 0x808080);
        honeyProperty(client, frame, "Consume Time", "1.25s", x, right, 175);
        renderedText(client, frame, "Block", x, 190, 0xffff00); // no effect rows on the bottle-only reference fixture
        OverviewChecks.textTooltip(client, screen, x + 62, 68, I18n.format("tile.air.name"));
        OverviewChecks.textTooltip(client, screen, x + 124, 68, I18n.format("tile.air.name"));

        clearSearch(screen);
        search(screen, "probe_chance");
        clickSidebar(screen, I18n.format("honey_type.resourcefulbees.probe_chance"));
        ProductionLayout.scrollAt(screen, x + 4, 18, -12);
        frame = captureFrame(client, screen);
        renderedText(client, frame, I18n.format(MobEffects.POISON.getName()) + " II", x + 24, 86, 0xff5555);
        renderedText(client, frame, "00:10  " + NumberFormat.getPercentInstance().format(.375), x + 24, 97, 0xaaaaaa);
        renderedText(client, frame, "01:03", x + 24, 125, 0xaaaaaa);
        ProductionLayout.scrollAt(screen, x + 4, 18, -1000);
        frame = captureFrame(client, screen);
        honeyProperty(client, frame, "Viscosity", "4321", x, right, 32);
        honeyProperty(client, frame, "Motion Scale", "0.027", x, right, 77);
        honeyProperty(client, frame, "Fall Distance Modifier", "0.75", x, right, 92);
        honeyProperty(client, frame, "Hydrates Farmland", I18n.format("gui.yes"), x, right, 197);
        saveFrame(client, frame, "beepedia-honey-configured-fluid.png");
    }

    private static void checkBottleOnlyHoney(Minecraft client, GuiScreen screen) {
        clearSearch(screen);
        search(screen, "beepedia_tasting");
        require(buttons(screen).stream().filter(SIDEBAR_ROW).count() == 1
                && click(screen, SIDEBAR_ROW), "expected the opt-in Beepedia Tasting startup fixture");
        screen.updateScreen();
        int x = 162, right = 488;
        itemTooltip(client, screen, x + 4, 56, TASTING_BOTTLE);
        itemTooltip(client, screen, x + 4, 102, TASTING_BOTTLE);
        OverviewChecks.textTooltip(client, screen, x + 62, 102, I18n.format("tile.air.name"));
        OverviewChecks.textTooltip(client, screen, x + 124, 102, I18n.format("tile.air.name"));
        require(!ForgeRegistries.ITEMS.containsKey(PortContent.id("beepedia_tasting_honey_bucket"))
                && !ForgeRegistries.ITEMS.containsKey(PortContent.id("beepedia_tasting_honey_block")), "default display values registered extra forms");
        ItemStack bottle = new ItemStack(ForgeRegistries.ITEMS.getValue(TASTING_BOTTLE));
        require(bottle.getMaxItemUseDuration() == 27, "showing the source seconds changed consumption ticks");
        BufferedImage frame = captureFrame(client, screen);
        renderedText(client, frame, "Bucket", x + 62, 118, 0xffffff);
        renderedText(client, frame, "Block", x + 124, 118, 0xffffff);
        honeyProperty(client, frame, "Always Edible", "Yes", x, right, 198);
        honeyProperty(client, frame, "Consume Time", "1.37s", x, right, 213);
        saveFrame(client, frame, "beepedia-honey-bottle-only.png");

        ProductionLayout.scrollAt(screen, x + 4, 56, -5);
        frame = captureFrame(client, screen);
        renderedText(client, frame, I18n.format(MobEffects.POISON.getName()) + " II", x + 24, 194, 0xff5555);
        renderedText(client, frame, "01:01  " + NumberFormat.getPercentInstance().format(.25), x + 24, 205, 0xaaaaaa);
        renderedText(client, frame, I18n.format(MobEffects.SPEED.getName()), x + 24, 222, 0x55ff7f);
        renderedText(client, frame, "00:10", x + 24, 233, 0xaaaaaa);
        renderedText(client, frame, "resourcefulbees:beepedia_missing_effect", x + 24, 250, 0xaaaaaa);
        renderedText(client, frame, "Effect not registered", x + 24, 261, 0xaaaaaa);
        honeyProperty(client, frame, "Speed Factor", "0.4", x, right, 292);
        saveFrame(client, frame, "beepedia-honey-bottle-only-effects.png");
        ProductionLayout.scrollAt(screen, x + 4, 56, -1000);
        saveFrame(client, checkRainbowFluid(client, screen, x, right), "beepedia-honey-bottle-only-fluid.png");
        FMLLog.log.info("[coal smoke] Verified Beepedia Honey bottle-only defaults, raw consume seconds and effects");
    }

    private static void honeyProperty(Minecraft client, BufferedImage frame, String label, String value, int x, int right, int y) {
        renderedText(client, frame, label, x, y, 0xffffff);
        renderedText(client, frame, value, right - client.fontRenderer.getStringWidth(value), y, 0x008000);
    }

    private static String rainbowName() { return I18n.format("honey_type.resourcefulbees.rainbow"); }

    private static void itemTooltip(Minecraft client, GuiScreen screen, int x, int y, ResourceLocation id) {
        ItemStack stack = tooltipAt(client, screen, x, y);
        require(!stack.isEmpty() && id.equals(stack.getItem().getRegistryName()), "expected tooltip for " + id + ", got " + stack);
    }

    private static void wheelDetail(GuiScreen screen, int x, int y, double detents) {
        try { PRECISE_SCROLL.invoke(screen, x, y, detents); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static int viewportValue(GuiScreen screen, Field value) {
        try { return value.getInt(DETAIL_VIEWPORT.get(screen)); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static void expectOffset(GuiScreen screen, int offset) {
        int actual = viewportValue(screen, VIEWPORT_OFFSET);
        require(actual == offset, "expected right viewport offset " + offset + ", got " + actual);
    }

    private static void expectHeight(GuiScreen screen, int height) {
        int actual = viewportValue(screen, VIEWPORT_CONTENT_HEIGHT);
        require(actual == height, "expected right content height " + height + ", got " + actual);
    }

    private void checkTraitLinks(Minecraft client, GuiScreen screen, String wither) {
        int width = screen.width, height = screen.height;
        String dragon = beeTypeName(DRAGON), ender = traitName("ender"), nether = traitName("nether");
        clickSidebar(screen, dragon);
        sortByIdentifier(screen);
        search(screen, "dragon");
        clickAndUpdate(screen, BEE_TRAITS_TAB, "Traits");
        try {
            screen.setWorldAndResolution(client, 320, 240);
            int x = beeX(screen), top = beeTop(screen);
            GuiButton first = traitCardButton(screen, ender), second = traitCardButton(screen, nether), third = traitCardButton(screen, wither);
            expectHeight(screen, 144);
            require(first.x == x && first.y == top + 84 && second.x == x + 76 && second.y == first.y
                    && third.x == x && third.y == first.y + 32, "trait grid origins differ from the fixed 70/6/28/4 layout");
            itemTooltip(client, screen, second.x + 6, second.y + 8, new ResourceLocation("minecraft:netherrack"));
            itemTooltip(client, screen, third.x + 6, third.y + 8, new ResourceLocation("farmers_future_delight:wither_rose"));
            require(tooltipAt(client, screen, second.x + 28, second.y + 6).isEmpty(), "trait card text acquired a tooltip");
            BufferedImage cards = captureFrame(client, screen);
            renderedText(client, cards, "Traits", x, top + 70, 0xffff00);
            renderedText(client, cards, nether, second.x + 24, second.y + 4, 0xffffff);
            saveFrame(client, cards, "beepedia-trait-cards-320.png");
            clickAt(screen, second.x + 28, second.y + 6, 1);
            screen.updateScreen();
            require(PortContent.id("ender").equals(selectedTrait(screen)) && has(screen, sidebarLabel(dragon))
                    && "dragon".equals(searchField(screen).getText()), "overlapping upstream card click did not select first card while preserving the Bees sidebar");
            clickSidebar(screen, dragon);
            require(hasOverview(screen), "reselecting the same bee from a trait did not open Overview");
            clickAndUpdate(screen, BEE_TRAITS_TAB, "Traits");
            screen.setWorldAndResolution(client, 320, 148);
            require(has(screen, traitCard(ender)) && has(screen, traitCard(nether)) && !has(screen, traitCard(wither)),
                    "cropping should keep partially visible cards but not register the offscreen row");
            int bottom = beeBottom(screen);
            clickAt(screen, beeX(screen) + 28, bottom, 0);
            require(selectedTrait(screen) == null && tooltipAt(client, screen, beeX(screen) + 5, bottom).isEmpty(),
                    "an offscreen card click or tooltip crossed the viewport edge");
            wheelDetail(screen, beeX(screen) + 16, beeTop(screen), -3);
            expectOffset(screen, 30);
            GuiButton scrolled = traitCardButton(screen, wither);
            clickAt(screen, scrolled.x + 28, scrolled.y + 6, 0);
            require(WITHER.equals(selectedTrait(screen)) && !hasOverview(screen), "visible card title did not open the Wither detail");
        } finally {
            screen.setWorldAndResolution(client, width, height);
        }
        require(has(screen, control(SORT_BUTTON, "Identifier")) && "dragon".equals(searchField(screen).getText())
                && has(screen, sidebarLabel(dragon)), "trait link changed sidebar search, category or sort");
        checkWitherTrait(client, screen);
        clickAndUpdate(screen, TRAITS_CATEGORY, "Traits");
        require(WITHER.equals(selectedTrait(screen)), "switching categories replaced the trait detail");
        openTraitRow(screen, "wither");
        checkTraitSections(client, screen);
        FMLLog.log.info("[coal smoke] Verified Beepedia Trait reference: fixed rows and card grid, whole-header tooltip, wrapping/clip, fractional wheel, and cross-selector offsets at 512x384 and 320x240");

        clickAndUpdate(screen, BEES_CATEGORY, "Bees");
        clearSearch(screen);
        search(screen, "dragon");
        clickSidebar(screen, dragon);
        require(selectedTrait(screen) == null && hasOverview(screen) && !has(screen, traitCard(wither)),
                "reselecting the bee did not return to Overview");
        clickAndUpdate(screen, BEE_TRAITS_TAB, "Traits");
        GuiButton old = traitCardButton(screen, wither);
        oldTraitX = old.x + 5;
        oldTraitY = old.y + 6;
    }

    private static void checkWitherTrait(Minecraft client, GuiScreen screen) {
        int x = beeX(screen), top = beeTop(screen), right = beeRight(screen);
        ResourceLocation rose = new ResourceLocation("farmers_future_delight:wither_rose");
        expectHeight(screen, 152);
        expectOffset(screen, 0);
        itemTooltip(client, screen, x + 2, top + 2, rose);
        itemTooltip(client, screen, right - 1, top + 31, rose);
        require(tooltipAt(client, screen, right, top + 2).isEmpty() && tooltipAt(client, screen, x + 35, top + 32).isEmpty(),
                "trait header tooltip escaped the 32px top row");
        require(tooltipAt(client, screen, x + 6, top + 66).isEmpty() && tooltipAt(client, screen, x + 25, top + 66).isEmpty()
                && tooltipAt(client, screen, x + 4, top + 102).isEmpty() && tooltipAt(client, screen, x + 6, top + 137).isEmpty(),
                "attack effect or immunity incorrectly enabled an item tooltip");
        clickAt(screen, right - 1, top + 9, 0);
        clickAt(screen, x + 3, top + 66, 1);
        require(WITHER.equals(selectedTrait(screen)), "trait header/rows were interactive");
        BufferedImage frame = captureFrame(client, screen);
        renderedText(client, frame, traitName("wither"), x + 38, top + 13, 0x555555);
        renderedText(client, frame, WITHER.toString(), x + 38, top + 23, 0x808080);
        require(ProductionLayout.pixelAt(client, frame, x + 35, top + 38) == 0x58585a
                && ProductionLayout.pixelAt(client, frame, x + 35, top + 39) == 0x8c8d90, "trait divider did not fill two pixels");
        renderedText(client, frame, traitText("attack_effects"), x, top + 46, 0xffff00);
        renderedText(client, frame, I18n.format(MobEffects.WITHER.getName()) + " II", x + 24, top + 66, 0xff5555);
        renderedText(client, frame, traitText("damage_immunities"), x, top + 87, 0xffff00);
        renderedText(client, frame, traitText("effect_immunities"), x, top + 117, 0xffff00);
        renderedText(client, frame, I18n.format(MobEffects.WITHER.getName()), x + 24, top + 137, 0xffffff);
        checkWitherEffectIcon(client, frame, x + 1, top + 62);
        checkWitherEffectIcon(client, frame, x + 1, top + 133);
        saveFrame(client, frame, "beepedia-trait-wither.png");
    }

    private static void checkTraitSections(Minecraft client, GuiScreen screen) {
        int width = screen.width, height = screen.height;
        try {
            for (boolean narrow : new boolean[]{false, true}) {
                screen.setWorldAndResolution(client, narrow ? 320 : 512, narrow ? 240 : 384);
                int x = beeX(screen), right = beeRight(screen), top = beeTop(screen), bottom = beeBottom(screen);
                String suffix = narrow ? "320" : "512";
                openTraitRow(screen, "blaze");
                expectHeight(screen, 220);
                int blazeRight = right - (narrow ? 10 : 0), blazeCap = narrow ? 28 : 0;
                BufferedImage frame = captureFrame(client, screen);
                renderedText(client, frame, traitText("attack_abilities"), x, top + 46, 0xffff00);
                renderedText(client, frame, "Set on fire", x, top + 61, 0xffffff);
                String amplifier = traitText("amplifier", 1);
                renderedText(client, frame, amplifier, blazeRight - client.fontRenderer.getStringWidth(amplifier), top + 61, 0x008000);
                require(tooltipAt(client, screen, blazeRight - 2, top + 64).isEmpty(), "damage property acquired a tooltip");
                renderedText(client, frame, traitText("damage_immunities"), x, top + 76, 0xffff00);
                renderedText(client, frame, "Hot Floor", x, top + 91, 0xffffff);
                renderedText(client, frame, traitText("abilities"), x, top + 151, 0xffff00);
                renderedText(client, frame, I18n.format("trait_ability.resourcefulbees.flammable"), x, top + 166, 0xffffff);
                renderedDescription(client, frame, traitText("ability.flammable"), x, top + 181, right - x, blazeRight - x);
                saveFrame(client, frame, "beepedia-trait-blaze-" + suffix + ".png");
                wheelDetail(screen, x + 4, top, -100);
                expectOffset(screen, blazeCap);
                frame = captureFrame(client, screen);
                renderedText(client, frame, traitText("particles"), x, top + 196 - blazeCap, 0xffff00);
                renderedText(client, frame, "Flame", x, top + 211 - blazeCap, 0xffffff);
                if (narrow) saveFrame(client, frame, "beepedia-trait-blaze-bottom-320.png");

                openTraitRow(screen, "healer");
                expectHeight(screen, 85);
                expectOffset(screen, 0);
                frame = captureFrame(client, screen);
                renderedText(client, frame, traitText("auras"), x, top + 46, 0xffff00);
                renderedText(client, frame, traitText("aura.healing"), x, top + 62, 0x55ff7f);
                renderedText(client, frame, traitText("amount", 2), x, top + 73, 0xaaaaaa);
                require(tooltipAt(client, screen, x + 6, top + 74).isEmpty(), "aura text acquired a tooltip");
                if (narrow) saveFrame(client, frame, "beepedia-trait-healer.png");

                openTraitRow(screen, "ender");
                frame = captureFrame(client, screen);
                renderedText(client, frame, traitText("abilities"), x, top + 46, 0xffff00);
                int lines = renderedDescription(client, frame, traitText("ability.teleport"), x, top + 76, right - x, right - x);
                if (narrow && "en_us".equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode()))
                    require(lines == 2, "the English Teleport description fixture should exercise a wrapped block");
                renderedText(client, frame, traitText("particles"), x, top + 82 + 9 * lines, 0xffff00);
                expectHeight(screen, 106 + 9 * lines);
                if (narrow) saveFrame(client, frame, "beepedia-trait-ender-320.png");

                checkTraitViewport(client, screen, x, right, top, bottom, suffix);
            }
        } finally {
            screen.setWorldAndResolution(client, width, height);
        }
    }

    private static void checkTraitViewport(Minecraft client, GuiScreen screen, int x, int right, int top, int bottom, String suffix) {
        ResourceLocation star = new ResourceLocation("minecraft:nether_star");
        int traitCap = 417 - (bottom - top), honeyCap = 468 - (bottom - top);
        openTraitRow(screen, "starry");
        expectHeight(screen, 417);
        expectOffset(screen, 0);
        wheelDetail(screen, x + 4, top, -.05);
        expectOffset(screen, 0);
        wheelDetail(screen, x + 4, top, -.15);
        expectOffset(screen, 1);
        wheelDetail(screen, x + 4, top, -.20);
        expectOffset(screen, 3);
        wheelDetail(screen, x + 4, top, .10);
        expectOffset(screen, 2);
        wheelDetail(screen, right - 5, top, -.4); // Gutter can scroll but isn't content.
        expectOffset(screen, 6);
        wheelDetail(screen, right, top, -10);
        wheelDetail(screen, x + 4, bottom, -10);
        expectOffset(screen, 6);
        wheelDetail(screen, x + 4, top, -2);
        expectOffset(screen, 26);
        itemTooltip(client, screen, right - 11, top, star);
        itemTooltip(client, screen, x + 1, top + 5, star);
        require(tooltipAt(client, screen, right - 10, top).isEmpty() && tooltipAt(client, screen, x + 1, top - 1).isEmpty()
                && tooltipAt(client, screen, x + 1, top + 6).isEmpty(), "partially clipped trait header had the wrong hitbox");
        saveFrame(client, screen, "beepedia-trait-starry-clipped-" + suffix + ".png");
        clickAndUpdate(screen, HONEY_CATEGORY, "Honey");
        require(PortContent.id("starry").equals(selectedTrait(screen)), "sidebar category changed the selected trait");
        expectOffset(screen, 26);
        clickAndUpdate(screen, TRAITS_CATEGORY, "Traits");
        clearSearch(screen);
        search(screen, "trait_without_results_here");
        expectOffset(screen, 26);
        openTraitRow(screen, "starry");
        expectOffset(screen, 26);
        clickAndUpdate(screen, HONEY_CATEGORY, "Honey");
        clearSearch(screen);
        search(screen, "rainbow");
        clickSidebar(screen, rainbowName());
        expectOffset(screen, 26);
        expectHeight(screen, 468);
        wheelDetail(screen, x + 4, top, -100);
        expectOffset(screen, honeyCap);
        clickAndUpdate(screen, TRAITS_CATEGORY, "Traits");
        openTraitRow(screen, "starry");
        expectOffset(screen, traitCap);
        BufferedImage frame = captureFrame(client, screen);
        int bottomAura = top + 393 - traitCap;
        renderedText(client, frame, traitText("aura.potion"), x + 24, bottomAura + 1, 0xff5555);
        renderedText(client, frame, I18n.format(MobEffects.WITHER.getName()) + " II", x + 24, bottomAura + 12, 0xaaaaaa);
        checkWitherEffectIcon(client, frame, x + 1, bottomAura + 2);
        require(tooltipAt(client, screen, x + 6, bottomAura + 3).isEmpty(), "potion aura acquired an icon tooltip");
        saveFrame(client, frame, "beepedia-trait-starry-bottom-" + suffix + ".png");
        clickAndUpdate(screen, BEES_CATEGORY, "Bees");
        clearSearch(screen);
        search(screen, "coal");
        clickSidebar(screen, beeTypeName(COAL));
        expectHeight(screen, 171);
        expectOffset(screen, 0);
        clickAndUpdate(screen, "Production");
        wheelDetail(screen, x + 4, top, -100);
        int coalCap = Math.max(0, 195 - (bottom - top));
        expectOffset(screen, coalCap);
        clickAndUpdate(screen, TRAITS_CATEGORY, "Traits");
        openTraitRow(screen, "starry");
        expectOffset(screen, coalCap);
        wheelDetail(screen, x + 4, top, -100);
        expectOffset(screen, traitCap);
        if (TRAIT_FIXTURE) {
            openTraitRow(screen, "probe_plain");
            expectHeight(screen, 40);
            expectOffset(screen, 0);
            itemTooltip(client, screen, right - 1, top + 1, new ResourceLocation("minecraft:brick"));
            if ("320".equals(suffix)) saveFrame(client, screen, "beepedia-trait-empty-320.png");
        } else {
            openTraitRow(screen, "wither");
            expectOffset(screen, 0);
        }
    }

    private static int renderedDescription(Minecraft client, BufferedImage frame, String text, int x, int y, int wrapWidth, int viewWidth) {
        List<String> lines = client.fontRenderer.listFormattedStringToWidth(text, wrapWidth);
        int max = lines.stream().mapToInt(client.fontRenderer::getStringWidth).max().orElse(0);
        int left = x + Math.round((viewWidth - max) / 2F);
        for (String line : lines) {
            renderedText(client, frame, line, left, y, 0xffffff);
            y += 9;
        }
        return lines.size();
    }

    private static String traitName(String path) { return I18n.format("trait_type.resourcefulbees." + path); }
    private static String traitText(String path, Object... args) { return I18n.format("gui.resourcefulbees.beepedia.trait_detail." + path, args); }

    private static void openTraitRow(GuiScreen screen, String id) {
        clearSearch(screen);
        search(screen, id);
        clickSidebar(screen, traitName(id));
        require(PortContent.id(id).equals(selectedTrait(screen)), "incorrect trait selection for " + id);
    }

    private static void checkWitherEffectIcon(Minecraft client, BufferedImage frame, int x, int y) {
        try (IResource resource = client.getResourceManager().getResource(GuiContainer.INVENTORY_BACKGROUND)) {
            BufferedImage atlas = ImageIO.read(resource.getInputStream());
            int index = MobEffects.WITHER.getStatusIconIndex();
            int u = index % 8 * 18, v = 198 + index / 8 * 18;
            int scale = new ScaledResolution(client).getScaleFactor(), center = scale / 2;
            int compared = 0, matches = 0;
            for (int sy = 0; sy < 18; sy++) for (int sx = 0; sx < 18; sx++) {
                int expected = atlas.getRGB(u + sx, v + sy);
                if ((expected >>> 24) != 255) continue;
                ++compared;
                if ((frame.getRGB((x + sx) * scale + center, (y + sy) * scale + center) & 0xffffff) == (expected & 0xffffff)) ++matches;
            }
            require(compared > 20 && matches * 4 >= compared * 3, "Wither status icon did not draw from the vanilla atlas (" + matches + "/" + compared + ")");
        } catch (IOException ex) {
            throw new IllegalStateException("Could not compare the Wither status atlas", ex);
        }
    }

    static void give(EntityPlayerMP player, ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        require(item != null && id.equals(item.getRegistryName()) && item.getItemStackLimit() == 1, "missing or wrong book " + id);
        player.inventory.currentItem = 0;
        player.inventory.setInventorySlotContents(0, new ItemStack(item));
    }

    private static boolean open(Minecraft client, ResourceLocation id) {
        if (client.currentScreen != null || !id.equals(client.player.getHeldItemMainhand().getItem().getRegistryName())) return false;
        require(client.playerController.processRightClick(client.player, client.world, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                "right click did not activate " + id);
        return client.currentScreen instanceof GuiBeepedia;
    }

    private static Predicate<GuiButton> label(String text) { return button -> text.equals(button.displayString); }
    private static Predicate<GuiButton> control(int id, String text) { return label(text).and(button -> button.id == id); }
    private static Predicate<GuiButton> sidebarLabel(String text) { return SIDEBAR_ROW.and(label(text)); }
    private static Predicate<GuiButton> traitCard(String text) { return label(text).and(button -> button.id < 0); }
    private static String beeTypeName(ResourceLocation bee) { return I18n.format("bee_type." + PortContent.translationPath(bee)); }
    private static boolean has(GuiScreen screen, Predicate<GuiButton> check) { return buttons(screen).stream().anyMatch(check); }

    @SuppressWarnings("unchecked")
    private static List<GuiButton> buttons(GuiScreen screen) {
        try { return (List<GuiButton>) BUTTONS.get(screen); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static boolean click(GuiScreen screen, Predicate<GuiButton> check) {
        if (!(screen instanceof GuiBeepedia)) return false;
        for (GuiButton button : buttons(screen)) {
            if (!button.enabled || !button.visible || !check.test(button)) continue;
            clickAt(screen, button.x + 5, button.y + 4, 0);
            return true;
        }
        return false;
    }

    private static void clickAt(GuiScreen screen, int x, int y, int button) {
        try { CLICK.invoke(screen, x, y, button); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static void clickAndUpdate(GuiScreen screen, String name) { clickAndUpdate(screen, label(name), name); }

    private static void clickAndUpdate(GuiScreen screen, int id, String name) {
        clickAndUpdate(screen, control(id, name), name + " (ID " + id + ")");
    }

    private static void clickAndUpdate(GuiScreen screen, Predicate<GuiButton> check, String description) {
        require(click(screen, check), "could not click " + description);
        screen.updateScreen();
    }

    private static void clickSidebar(GuiScreen screen, String name) {
        clickAndUpdate(screen, sidebarLabel(name), "sidebar row " + name);
    }

    private static void sortByIdentifier(GuiScreen screen) {
        clickAndUpdate(screen, SORT_BUTTON, "Alphabetical");
        clickAndUpdate(screen, IDENTIFIER_OPTION, "Identifier");
    }

    private static GuiButton namedButton(GuiScreen screen, String name) { return namedButton(screen, label(name), name); }

    private static GuiButton traitCardButton(GuiScreen screen, String name) {
        return namedButton(screen, traitCard(name), "bee trait card " + name);
    }

    private static GuiButton namedButton(GuiScreen screen, Predicate<GuiButton> check, String description) {
        return buttons(screen).stream().filter(check).filter(button -> button.enabled && button.visible).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing Beepedia button " + description));
    }

    private static boolean hasOverview(GuiScreen screen) {
        try { return screen instanceof GuiBeepedia && OVERVIEW.get(screen) != null; }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static int panelWidth(GuiScreen screen) { return Math.min(520, screen.width - 8); }
    private static int panelHeight(GuiScreen screen) { return Math.min(300, screen.height - 8); }
    private static int beeX(GuiScreen screen) { return (screen.width - panelWidth(screen)) / 2 + 18 + Math.min(140, (panelWidth(screen) - 20) * 3 / 10); }
    private static int beeRight(GuiScreen screen) { return (screen.width - panelWidth(screen)) / 2 + panelWidth(screen) - 10; }
    private static int beeTop(GuiScreen screen) { return (screen.height - panelHeight(screen)) / 2 + 10; }
    private static int beeBottom(GuiScreen screen) { return beeTop(screen) + panelHeight(screen) - 40; }

    private static void checkUndiscovered(Minecraft client, GuiScreen screen, BufferedImage frame) {
        String hidden = "zh_cn".equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode())
                ? "\u5c1a\u672a\u53d1\u73b0\u6b64\u871c\u8702" : "This bee has not been discovered";
        int x = (beeX(screen) + beeRight(screen) - client.fontRenderer.getStringWidth(hidden)) / 2;
        renderedText(client, frame, hidden, x, beeTop(screen), 0x555555);
    }

    private static ResourceLocation selectedTrait(GuiScreen screen) {
        try { return (ResourceLocation) SELECTED_TRAIT.get(screen); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static GuiTextField searchField(GuiScreen screen) {
        try { return (GuiTextField) SEARCH.get(screen); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static void search(GuiScreen screen, String query) {
        searchField(screen).setFocused(true);
        for (char c : query.toCharArray()) type(screen, c, Keyboard.getKeyIndex(Character.toString(Character.toUpperCase(c))));
    }

    private static void clearSearch(GuiScreen screen) {
        GuiTextField field = searchField(screen);
        field.setFocused(true);
        field.setCursorPositionEnd();
        field.setSelectionPos(0);
        type(screen, '\b', Keyboard.KEY_BACK);
    }

    private static void type(GuiScreen screen, char ch, int key) {
        try { TYPE.invoke(screen, ch, key); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private static ItemStack tooltipAt(Minecraft client, GuiScreen screen, int x, int y) {
        return captureTooltip(client, screen, x, y).stack;
    }

    private static TooltipCapture captureTooltip(Minecraft client, GuiScreen screen, int x, int y) {
        TooltipCapture capture = new TooltipCapture();
        MinecraftForge.EVENT_BUS.register(capture);
        try { drawFrame(client, screen, x, y); }
        finally { MinecraftForge.EVENT_BUS.unregister(capture); }
        return capture;
    }

    private static void drawFrame(Minecraft client, GuiScreen screen, int x, int y) {
        Framebuffer frame = client.getFramebuffer();
        frame.framebufferClear();
        frame.bindFramebuffer(true);
        try {
            client.entityRenderer.setupOverlayRendering();
            RenderHelper.disableStandardItemLighting(); // A preceding manual item tooltip can leave lighting enabled.
            screen.drawScreen(x, y, 0);
        } finally { frame.unbindFramebuffer(); }
    }

    private static BufferedImage captureFrame(Minecraft client, GuiScreen screen) {
        drawFrame(client, screen, -1, -1);
        return ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
    }

    private static void renderedText(Minecraft client, BufferedImage actual, String text, int x, int y, int color) {
        renderedText(client, actual, text, x, y, color, false);
    }

    private static void renderedText(Minecraft client, BufferedImage actual, String text, int x, int y, int color, boolean shadow) {
        renderedText(client, actual, text, x, y, color, shadow, 0);
    }

    private static void renderedText(Minecraft client, BufferedImage actual, String text, int x, int y, int color, boolean shadow,
                                     int exactRight) {
        // Read the rendered glyph mask, not the page object's strings or inferred recipe data.
        Framebuffer framebuffer = client.getFramebuffer();
        framebuffer.framebufferClear();
        framebuffer.bindFramebuffer(true);
        try {
            client.entityRenderer.setupOverlayRendering();
            RenderHelper.disableStandardItemLighting();
            client.fontRenderer.drawString(text, x, y, color, shadow);
        } finally { framebuffer.unbindFramebuffer(); }
        BufferedImage mask = ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, framebuffer);
        int scale = new ScaledResolution(client).getScaleFactor(), ink = 0, match = 0, shade = 0, extraInk = 0;
        int dark = (color & 0xfcfcfc) >> 2, extra = shadow ? 1 : 0;
        int width = client.fontRenderer.getStringWidth(text) + extra;
        if (exactRight > 0) {
            require(x + width <= exactRight, "text does not fit in the expected detail line: " + text);
            width = exactRight - x; // Reject e.g. a correct Chinese prefix followed by an unexpected suffix.
        }
        for (int dy = 0; dy < (client.fontRenderer.FONT_HEIGHT + extra) * scale; dy++) {
            for (int dx = 0; dx < width * scale; dx++) {
                int px = x * scale + dx, py = y * scale + dy;
                int pixel = mask.getRGB(px, py) & 0xffffff, seen = actual.getRGB(px, py) & 0xffffff;
                if (pixel != color && !(shadow && pixel == dark)) {
                    if (exactRight > 0 && seen == color) ++extraInk;
                    continue;
                }
                if (shadow && pixel == dark) ++shade;
                ++ink;
                if (seen == pixel) ++match;
            }
        }
        require(ink > 0 && match == ink && extraInk == 0 && (!shadow || shade > 0),
                "Text not rendered at " + x + "," + y + ": " + text + " (" + match + "/" + ink + " glyph pixels, "
                        + extraInk + " unexpected)");
    }

    private static void saveFrame(Minecraft client, GuiScreen screen, String name) {
        saveFrame(client, captureFrame(client, screen), name);
    }

    private static void saveFrame(Minecraft client, BufferedImage frame, String name) {
        try {
            require(ImageIO.write(frame, "png", new File(client.mcDataDir, name)), "no PNG writer for the Beepedia smoke capture");
        } catch (IOException ex) {
            throw new IllegalStateException("Could not save " + name, ex);
        }
    }

    /** Drive only the real book and its rendered Food hover target; no access to the page's food list. */
    static final class BreedingFoodPage {
        private final GuiScreen screen;
        private boolean withFamily;

        private BreedingFoodPage(GuiScreen screen) { this.screen = screen; }

        static BreedingFoodPage openCreative(Minecraft client) {
            return open(client, BeepediaContent.CREATIVE) ? new BreedingFoodPage(client.currentScreen) : null;
        }

        void select(ResourceLocation bee, boolean withFamily) {
            clearSearch(screen);
            search(screen, bee.getResourcePath());
            require(buttons(screen).stream().filter(SIDEBAR_ROW).count() == 1, "expected one bee result for " + bee);
            clickAndUpdate(screen, SIDEBAR_ROW, "sidebar result for " + bee);
            clickAndUpdate(screen, "Breeding");
            this.withFamily = withFamily;
        }

        void reenter() {
            clickAndUpdate(screen, "Overview");
            clickAndUpdate(screen, "Breeding");
        }

        void requireOpen(Minecraft client) {
            require(client.currentScreen == screen, "the same Beepedia screen must stay open across /reload");
        }

        ItemStack hoverFood(Minecraft client, String screenshot) {
            requireOpen(client);
            BreedingChecks.Box box = new BreedingChecks.Box(screen);
            int y = withFamily ? box.familyFood() : box.top + 28;
            require(y >= box.viewTop && y < box.bottom, "use a viewport with the Food slot on screen");
            TooltipCapture tooltip = captureTooltip(client, screen, box.slot(), y);
            require(tooltip.stack.isEmpty() == tooltip.lines.isEmpty(), "Food hover did not render an item tooltip");
            if (screenshot != null) {
                saveFrame(client, ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight,
                        client.getFramebuffer()), screenshot);
            }
            return tooltip.stack.copy();
        }
    }

    public static final class TooltipCapture {
        private ItemStack stack = ItemStack.EMPTY;

        private List<String> lines = Collections.emptyList();

        @SubscribeEvent public void tooltip(RenderTooltipEvent.PostText event) {
            stack = event.getStack();
            lines = new ArrayList<>(event.getLines());
        }
    }

    /** Overview fixture exercises the actual book, player packet, framebuffer and optional JEI GUI. */
    private static final class OverviewChecks {
        private static final ResourceLocation ABBEE = PortContent.id("abbee_bee"), LORE = PortContent.id("beepedia_overview_lore_bee");
        private static final long FIRST_SEEN = Instant.parse("2026-11-30T20:34:56Z").getEpochSecond();
        private static final long FUTURE = Instant.parse("2099-01-01T00:00:00Z").getEpochSecond();
        private static final int GREEN = 0x008000, WHITE = 0xffffff, DARK_GRAY = 0x555555;
        private static final String EXACT = "2026-11-30 12:34:56";
        private volatile int phase, seen = -1;
        private int wait;
        private BufferedImage discoveredFrame;

        boolean verify(WorldServer world, EntityPlayerMP player) {
            if (phase != 0 && seen != phase) {
                require(++wait < 300, "timed out checking Overview phase " + phase);
                return false;
            }
            switch (phase) {
                case 0:
                    require(BeepediaDiscovery.get(player).entries().isEmpty(), "Overview needs an empty initial discovery book");
                    give(player, BeepediaContent.SURVIVAL);
                    break;
                case 1:
                    NBTTagCompound book = new NBTTagCompound();
                    book.setLong(ABBEE.toString(), FIRST_SEEN);
                    book.setLong(COAL.toString(), FUTURE);
                    NBTTagCompound saved = player.getEntityData().getCompoundTag(EntityPlayerMP.PERSISTED_NBT_TAG);
                    saved.setTag("resourcefulbees:bee_discovery", book);
                    player.getEntityData().setTag(EntityPlayerMP.PERSISTED_NBT_TAG, saved);
                    PortNetwork.syncDiscoveries(player, book);
                    break;
                case 2:
                    revoke(world, player, ABBEE);
                    revoke(world, player, COAL);
                    break;
                case 3:
                    give(player, BeepediaContent.CREATIVE);
                    break;
                case 4:
                    require(BeepediaDiscovery.get(player).entries().isEmpty(), "creative Overview granted discoveries");
                    FMLLog.log.info("[coal smoke] Verified Beepedia Overview: reference header, centered lore, right-aligned discovery and combat values, exact hover/clipping, localized values, discovery gating and optional JEI");
                    return true;
                default: throw new AssertionError(phase);
            }
            wait = 0;
            ++phase;
            return false;
        }

        void observe(Minecraft client) {
            int current = phase;
            if (current == 0 || current == seen || client.player == null) return;
            GuiScreen screen = client.currentScreen;
            boolean cjk = "zh_cn".equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode());
            switch (current) {
                case 1:
                    if (!open(client, BeepediaContent.SURVIVAL)) return;
                    screen = client.currentScreen;
                    String expectedLanguage = System.getProperty("resourcefulbees.smoke.beepediaOverviewLanguage", "en_us");
                    require(expectedLanguage.equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode()), "wrong Overview language");
                    require(Loader.isModLoaded("jei") == Boolean.getBoolean("resourcefulbees.smoke.beepediaOverviewJei"), "wrong JEI loadout");
                    Predicate<GuiButton> hidden = cjk ? sidebarLabel("\u672a\u53d1\u73b0").and(button -> !button.enabled) : HIDDEN_BEE_ROW;
                    require(has(screen, hidden), "missing hidden entry");
                    search(screen, "abbee");
                    require(!has(screen, SIDEBAR_ROW) && !hasOverview(screen), "search exposed an undiscovered bee");
                    break;
                case 2:
                    if (BeepediaDiscovery.get(client.player).when(ABBEE).orElse(0L) != FIRST_SEEN
                            || BeepediaDiscovery.get(client.player).when(COAL).orElse(0L) != FUTURE) return;
                    require(screen instanceof GuiBeepedia, "normal book closed before discovery packet");
                    screen.updateScreen();
                    clickSidebar(screen, beeTypeName(ABBEE));
                    discoveredFrame = checkAbbee(client, screen, cjk, true);
                    checkDateClipping(client, screen, cjk);
                    clearSearch(screen);
                    search(screen, "coal");
                    clickSidebar(screen, beeTypeName(COAL));
                    String future = cjk ? "\u521a\u521a" : "right now";
                    int dateY = beeTop(screen) + 74, right = beeRight(screen);
                    renderedText(client, captureFrame(client, screen), future, right - client.fontRenderer.getStringWidth(future), dateY, GREEN);
                    clearSearch(screen);
                    search(screen, "abbee");
                    clickSidebar(screen, beeTypeName(ABBEE));
                    break;
                case 3:
                    if (!BeepediaDiscovery.get(client.player).entries().isEmpty()) return;
                    require(screen instanceof GuiBeepedia, "normal book closed before revoking discovery");
                    clickAt(screen, beeRight(screen) - 14, beeTop(screen) + 15, 0);
                    textTooltip(client, screen, beeRight(screen) - 4, beeTop(screen) + 105, null);
                    require(client.currentScreen == screen && !hasOverview(screen) && !has(screen, label(cjk ? "\u6982\u89c8" : "Overview"))
                            && !has(screen, SIDEBAR_ROW), "revoked bee kept a live Overview, button or sidebar result");
                    BufferedImage revoked = captureFrame(client, screen);
                    checkUndiscovered(client, screen, revoked);
                    require(previewDifference(client, screen, discoveredFrame, revoked) > 50, "the discovered bee did not render in its 40px preview area");
                    saveFrame(client, revoked, "beepedia-overview-revoked.png");
                    client.displayGuiScreen(null);
                    break;
                case 4:
                    if (!open(client, BeepediaContent.CREATIVE)) return;
                    screen = client.currentScreen;
                    search(screen, "abbee");
                    clickSidebar(screen, beeTypeName(ABBEE));
                    checkAbbee(client, screen, cjk, false);
                    checkLoreScroll(client, screen, cjk);
                    clearSearch(screen);
                    search(screen, "coal");
                    clickSidebar(screen, beeTypeName(COAL));
                    checkJei(client, screen, cjk);
                    client.displayGuiScreen(null);
                    break;
                default: throw new AssertionError(current);
            }
            seen = current;
        }

        private static BufferedImage checkAbbee(Minecraft client, GuiScreen screen, boolean cjk, boolean discovered) {
            int x = beeX(screen), right = beeRight(screen), y = beeTop(screen);
            require(hasOverview(screen) && namedButton(screen, cjk ? "\u6982\u89c8" : "Overview").y == y + 45, "tabs did not follow the 40px header");
            long entities = client.world.loadedEntityList.stream().filter(EntityResourcefulBee.class::isInstance).count();
            BufferedImage frame = captureFrame(client, screen);
            renderedText(client, frame, cjk ? "AbBee\u871c\u8702" : "AbBee", x + 46, y + 11, WHITE);
            renderedText(client, frame, ABBEE.toString(), x + 46, y + 21, DARK_GRAY);
            centeredText(client, frame, cjk ? "\u8e66\u8e66\u5c0f\u5154\u3002" : "Bunny Bun Bun.", x, right, y + 70, WHITE);
            String credit = "\u00a77- \u00a76absent-";
            centeredText(client, frame, credit, x, right, y + 84, 0xaaaaaa);
            centeredText(client, frame, credit, x, right, y + 84, 0xffaa00);
            int dateY = y + 102;
            long days = (Instant.now().getEpochSecond() - FIRST_SEEN) / 86_400L;
            String unavailable = cjk ? "\u6682\u65e0\u8bb0\u5f55" : "N/A";
            String relative = discovered ? days + (cjk ? "\u5929\u524d" : " day(s) ago") : unavailable;
            int valueX = right - client.fontRenderer.getStringWidth(relative);
            renderedText(client, frame, cjk ? "\u53d1\u73b0\u65f6\u95f4" : "Discovered", x, dateY, WHITE);
            renderedText(client, frame, relative, valueX, dateY, GREEN);
            renderedText(client, frame, cjk ? "\u5e38\u89c4" : "General", x, y + 120, 0xffff00);
            String[] labels = cjk
                    ? new String[]{"\u6700\u957f\u9a7b\u5de2\u65f6\u95f4", "\u6e29\u987a", "\u653b\u51fb\u540e\u5931\u53bb\u6bd2\u523a", "\u653b\u51fb\u9644\u6bd2", "\u514d\u75ab\u4f24\u5bb3"}
                    : new String[]{"Max Time In Hive", "Passive", "Removes Stinger", "Poison", "Invulnerable"};
            String yes = cjk ? "\u662f" : "Yes", no = cjk ? "\u5426" : "No";
            String[] values = {"600", yes, no, no, no};
            for (int i = 0; i < labels.length; i++) {
                int propertyY = y + 134 + i * 14;
                renderedText(client, frame, labels[i], x, propertyY, WHITE);
                renderedText(client, frame, values[i], right - client.fontRenderer.getStringWidth(values[i]), propertyY, GREEN);
            }
            textTooltip(client, screen, x + 2, dateY + 3, null);
            textTooltip(client, screen, valueX - 1, dateY + 3, null);
            textTooltip(client, screen, right, dateY + 3, null);
            textTooltip(client, screen, valueX, dateY + 9, null);
            textTooltip(client, screen, valueX, dateY + 3, discovered ? EXACT : unavailable);
            String file = discovered ? "beepedia-overview-abbee" : "beepedia-overview-creative";
            saveFrame(client, ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer()), file + "-hover.png");
            saveFrame(client, frame, file + ".png");
            require(client.world.loadedEntityList.stream().filter(EntityResourcefulBee.class::isInstance).count() == entities,
                    "opening or drawing a preview spawned a world bee");
            return frame;
        }

        private static void checkDateClipping(Minecraft client, GuiScreen screen, boolean cjk) {
            int w = screen.width, h = screen.height;
            try {
                screen.setWorldAndResolution(client, 300, 150);
                int x = beeRight(screen) - 13, top = beeTop(screen), bottom = beeBottom(screen);
                textTooltip(client, screen, x, bottom, null);
                ProductionLayout.scrollAt(screen, x, bottom, -1);
                expectOffset(screen, 0);
                textTooltip(client, screen, x, bottom - 1, null);
                ProductionLayout.scrollAt(screen, x, bottom - 1, -1);
                expectOffset(screen, 10);
                textTooltip(client, screen, x, top + 95, EXACT);
                ProductionLayout.scrollAt(screen, x, bottom - 1, -4);
                expectOffset(screen, 50);
                drawFrame(client, screen, -1, -1);
                GuiButton clippedTab = namedButton(screen, cjk ? "\u57f9\u80b2" : "Breeding");
                require(clippedTab.y < top && clippedTab.y + clippedTab.height > top, "clipping fixture did not cut through a tab");
                clickAt(screen, clippedTab.x + 4, top - 1, 0);
                require(hasOverview(screen), "a tab was clickable outside the scissor");
                clickAt(screen, clippedTab.x + 4, top, 0);
                screen.updateScreen();
                require(!hasOverview(screen), "the visible portion of the tab was not clickable");
                clickAndUpdate(screen, cjk ? "\u6982\u89c8" : "Overview");
                textTooltip(client, screen, x, bottom, null);
            } finally {
                screen.setWorldAndResolution(client, w, h);
            }
        }

        private static void checkLoreScroll(Minecraft client, GuiScreen screen, boolean cjk) {
            int w = screen.width, h = screen.height;
            try {
                screen.setWorldAndResolution(client, 260, 161);
                clearSearch(screen);
                search(screen, "beepedia_overview_lore");
                require(click(screen, SIDEBAR_ROW), "missing the long-lore bee definition for the smoke probe");
                screen.updateScreen();
                int x = beeX(screen), right = beeRight(screen), top = beeTop(screen), bottom = beeBottom(screen);
                BufferedImage frame = captureFrame(client, screen);
                String paragraph = "LONG LORE START. This paragraph is deliberately longer than the narrow Beepedia column. It must wrap using the real client font while preserving enough text to scroll the header out of view.";
                List<String> lines = client.fontRenderer.listFormattedStringToWidth(paragraph, right - x);
                require(lines.size() >= 3, "fixture did not exercise wrapped lore");
                centeredText(client, frame, lines.get(0), x, right - 10, top + 70, WHITE);
                centeredText(client, frame, lines.get(1), x, right - 10, top + 79, WHITE);
                saveFrame(client, frame, "beepedia-overview-lore-top.png");
                ProductionLayout.scrollAt(screen, x + 3, bottom - 1, -100);
                frame = captureFrame(client, screen);
                require(!has(screen, label(cjk ? "\u6982\u89c8" : "Overview")), "scrolled tab remained clickable past the top edge");
                renderedText(client, frame, cjk ? "\u514d\u75ab\u4f24\u5bb3" : "Invulnerable", x, bottom - 9, WHITE);
                String no = cjk ? "\u5426" : "No";
                renderedText(client, frame, no, right - 10 - client.fontRenderer.getStringWidth(no), bottom - 9, GREEN);
                saveFrame(client, frame, "beepedia-overview-lore-bottom.png");
                ProductionLayout.scrollAt(screen, x + 3, bottom - 1, 100);
                require(namedButtonAfterFrame(client, screen, cjk).y == top + 45, "the header did not return after scrolling up");
            } finally {
                screen.setWorldAndResolution(client, w, h);
            }
        }

        private static GuiButton namedButtonAfterFrame(Minecraft client, GuiScreen screen, boolean cjk) {
            drawFrame(client, screen, -1, -1);
            return namedButton(screen, cjk ? "\u6982\u89c8" : "Overview");
        }

        private static void checkJei(Minecraft client, GuiScreen screen, boolean cjk) {
            int x = beeRight(screen) - 20, y = beeTop(screen) + 10;
            boolean jei = Loader.isModLoaded("jei");
            textTooltip(client, screen, x - 1, y + 3, null);
            textTooltip(client, screen, x + 3, y - 1, null);
            textTooltip(client, screen, x + 3, y + 20, null);
            textTooltip(client, screen, x + 3, y + 3, jei ? (cjk ? "\u6253\u5f00 JEI" : "Open JEI") : null);
            clickAt(screen, x + 3, y + 3, 1);
            require(client.currentScreen == screen, "right click opened JEI");
            clickAt(screen, x + 3, y + 3, 0);
            if (!jei) {
                require(client.currentScreen == screen, "the JEI area was active without JEI");
                return;
            }
            GuiScreen recipes = client.currentScreen;
            require(recipes != null && recipes.getClass().getName().equals("mezz.jei.gui.recipes.RecipesGui"), "header did not open the JEI recipe GUI");
            try {
                Object logic = readField(recipes, "logic");
                Object state = readField(logic, "state");
                mezz.jei.api.recipe.IFocus<?> focus = (mezz.jei.api.recipe.IFocus<?>) state.getClass().getMethod("getFocus").invoke(state);
                require(focus.getMode() == mezz.jei.api.recipe.IFocus.Mode.INPUT && COAL.toString().equals(focus.getValue().toString())
                        && focus.getValue().getClass().getSimpleName().equals("EntityIngredient"), "JEI did not focus the selected bee's entity uses");
                saveFrame(client, recipes, "beepedia-overview-jei-uses.png");
                type(recipes, '\u001b', Keyboard.KEY_ESCAPE);
                require(client.currentScreen == screen, "closing JEI did not return to the same book");
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("Could not read the JEI input focus", ex);
            }
        }

        private static Object readField(Object instance, String name) throws ReflectiveOperationException {
            Field field = instance.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        }

        private static int previewDifference(Minecraft client, GuiScreen screen, BufferedImage a, BufferedImage b) {
            int scale = new ScaledResolution(client).getScaleFactor(), changed = 0;
            for (int y = (beeTop(screen) + 9) * scale; y < (beeTop(screen) + 40) * scale; y++) {
                for (int x = beeX(screen) * scale; x < (beeX(screen) + 40) * scale; x++) {
                    if (a.getRGB(x, y) != b.getRGB(x, y)) ++changed;
                }
            }
            return changed;
        }

        private static void centeredText(Minecraft client, BufferedImage frame, String text, int left, int right, int y, int color) {
            renderedText(client, frame, text, (left + right - client.fontRenderer.getStringWidth(text)) / 2, y, color);
        }

        private static void textTooltip(Minecraft client, GuiScreen screen, int x, int y, String expected) {
            TooltipCapture capture = captureTooltip(client, screen, x, y);
            List<String> lines = expected == null ? Collections.emptyList() : Collections.singletonList(expected);
            require(capture.stack.isEmpty() && lines.equals(capture.lines), "expected tooltip " + lines + " at " + x + "," + y + ", got " + capture.lines);
        }
    }

    /** Independent client stage: don't rerun the Honey, Trait or Production book checks. */
    private static final class BreedingChecks {
        private static final ResourceLocation ENDER_BEE = PortContent.id("ender_bee"), WITHER_BEE = PortContent.id("wither_bee");
        private static final ResourceLocation NO_PARENTS = PortContent.id("brown_mushroom_bee");
        private static final ResourceLocation INVALID = PortContent.id("beepedia_invalid_family_bee");
        private static final ResourceLocation ZERO = PortContent.id("beepedia_zero_weight_bee");
        private static final ResourceLocation MULTI = PortContent.id("beepedia_multi_family_bee");
        private static final ResourceLocation ABSENT = PortContent.id("beepedia_absent_breeding_bee");
        private static final ResourceLocation EMPTY = PortContent.id("beepedia_empty_breeding_bee");
        private static final ResourceLocation RETURN = PortContent.id("beepedia_feed_return_bee");
        private static final ResourceLocation SKELETON = PortContent.id("skeleton_bee");
        private static final int WHITE = 0xffffff, YELLOW = 0xffff00, GREEN = 0x008000, DARK_GRAY = 0x555555;
        private volatile int phase, seen;
        private int wait, cycleTick;
        private ItemStack firstFood = ItemStack.EMPTY;

        boolean verify(WorldServer world, EntityPlayerMP player) {
            require(++wait < 300, "Breeding timed out in phase " + phase + " (client saw " + seen + ")");
            if (phase != seen) return false;
            switch (phase) {
                case 0:
                    require(BeeContent.isDefined(INVALID) && BeeContent.isDefined(ZERO) && BeeContent.isDefined(MULTI),
                            "preload all opt-in Breeding fixtures");
                    require(BeeContent.isDefined(ABSENT) && BeeContent.isDefined(EMPTY), "preload both Breeding default variants");
                    require(BeeContent.isDefined(RETURN), "preload the Breeding return template fixture");
                    verifyGeneratedReturn(world.getMinecraftServer());
                    require(BeepediaDiscovery.get(player).entries().isEmpty(), "Breeding survival book started with discoveries");
                    give(player, BeepediaContent.SURVIVAL);
                    break;
                case 1:
                    require(BeepediaDiscovery.discover(player, DRAGON), "could not discover the child for Breeding");
                    break;
                case 2:
                    require(BeepediaDiscovery.get(player).entries().size() == 1, "reading a family granted parent discoveries");
                    revoke(world, player, DRAGON);
                    break;
                case 3:
                    give(player, BeepediaContent.CREATIVE);
                    break;
                case 4:
                    require(BeepediaDiscovery.get(player).entries().isEmpty(), "creative Breeding page granted discoveries");
                    FMLLog.log.info("[coal smoke] Verified Beepedia Breeding: fixed family slots and display names, no parents vs invalid parents, resolved feeding and signed timing, 20-tick food cycle, whole-pane clip and scroll inheritance, discovery gating");
                    return true;
                default: throw new AssertionError(phase);
            }
            wait = 0;
            ++phase;
            return false;
        }

        void observe(Minecraft client) {
            int target = phase;
            if (target == seen || client.player == null) return;
            GuiScreen screen = client.currentScreen;
            switch (target) {
                case 1:
                    if (!open(client, BeepediaContent.SURVIVAL)) return;
                    screen = client.currentScreen;
                    FMLLog.log.info("[coal smoke] Breeding viewport {}x{}, language {}", screen.width, screen.height,
                            client.getLanguageManager().getCurrentLanguage().getLanguageCode());
                    require(has(screen, HIDDEN_BEE_ROW), "missing hidden bees");
                    search(screen, DRAGON.getResourcePath());
                    require(!has(screen, SIDEBAR_ROW) && !has(screen, label("Breeding")), "undiscovered search exposed Breeding");
                    break;
                case 2:
                    if (!BeepediaDiscovery.get(client.player).when(DRAGON).isPresent()) return;
                    require(screen instanceof GuiBeepedia, "survival book closed before discovery");
                    screen.updateScreen();
                    checkDiscovered(client, screen);
                    break;
                case 3:
                    if (BeepediaDiscovery.get(client.player).when(DRAGON).isPresent()) return;
                    require(screen instanceof GuiBeepedia, "survival book closed before revocation");
                    Box hidden = new Box(screen);
                    clickAt(screen, hidden.first, hidden.family + 2, 0); // No intermediate updateScreen after the packet.
                    nameTooltip(client, screen, hidden.first, hidden.family + 2, null);
                    require(!has(screen, label("Breeding")) && !has(screen, SIDEBAR_ROW), "revocation kept a tab or result");
                    BufferedImage revoked = captureFrame(client, screen);
                    checkUndiscovered(client, screen, revoked);
                    saveFrame(client, revoked, "beepedia-breeding-revoked.png");
                    client.displayGuiScreen(null);
                    break;
                case 4:
                    if (firstFood.isEmpty()) {
                        if (!open(client, BeepediaContent.CREATIVE)) return;
                        screen = client.currentScreen;
                        checkCreative(client, screen);
                        selectBee(screen, SKELETON);
                        // Click without updateScreen: subsequent real client ticks advance the widget.
                        require(click(screen, label("Breeding")), "missing Skeleton Breeding tab");
                        Box skeleton = new Box(screen);
                        firstFood = tooltipAt(client, screen, skeleton.slot(), skeleton.familyFood());
                        require(ItemStack.areItemStacksEqual(new ItemStack(Blocks.YELLOW_FLOWER), firstFood),
                                "#minecraft:flowers must start with dandelion");
                        return;
                    }
                    require(screen instanceof GuiBeepedia, "creative book closed during food cycling");
                    if (++cycleTick < 19) return;
                    Box cycle = new Box(screen);
                    ItemStack food = tooltipAt(client, screen, cycle.slot(), cycle.familyFood());
                    if (cycleTick == 19) {
                        require(ItemStack.areItemStacksEqual(firstFood, food), "tag food changed before tick 20");
                        require(click(screen, label("Breeding")), "could not reactivate the selected Breeding tab");
                        return;
                    }
                    if (cycleTick < 40) {
                        require(ItemStack.areItemStacksEqual(new ItemStack(Blocks.RED_FLOWER, 1, 0), food),
                                "tag food must show poppy throughout ticks 20–39, skipping unavailable open eyeblossom");
                        return;
                    }
                    require(ItemStack.areItemStacksEqual(new ItemStack(Blocks.RED_FLOWER, 1, 1), food)
                            && LegacyBeeIngredients.isFeed(BeeContent.definition(SKELETON).feedItems(), food),
                            "tag food did not switch to blue orchid at tick 40");
                    saveFrame(client, screen, "beepedia-breeding-tag-food.png");
                    break;
                default: throw new AssertionError(target);
            }
            seen = target;
        }

        private static void checkDiscovered(Minecraft client, GuiScreen screen) {
            long before = client.world.loadedEntityList.stream().filter(EntityResourcefulBee.class::isInstance).count();
            clickSidebar(screen, beeTypeName(DRAGON));
            clickAndUpdate(screen, "Breeding");
            Box row = new Box(screen);
            expectHeight(screen, 223);
            expectOffset(screen, 0);
            if (screen.width == 512 && screen.height == 384) require(row.x == 162 && row.right == 498 && row.family == 136,
                    "Dragon's wide content bounds diverged from 26.3");
            if (screen.width == 320 && screen.height == 240) require(row.x == 109 && row.right == 296 && row.family == 98,
                    "Dragon's narrow content bounds diverged from 26.3");
            require(!hasOverview(screen), "Breeding still emitted the old summary");
            nameTooltip(client, screen, row.first, row.family + 2, beeTypeName(WITHER_BEE));
            nameTooltip(client, screen, row.second, row.family + 2, beeTypeName(ENDER_BEE));
            nameTooltip(client, screen, row.child, row.family + 2, beeTypeName(DRAGON));
            nameTooltip(client, screen, row.first - 14, row.family, beeTypeName(WITHER_BEE));
            nameTooltip(client, screen, row.first - 15, row.family + 2, null);
            nameTooltip(client, screen, row.child + 13, row.family + 27, beeTypeName(DRAGON));
            nameTooltip(client, screen, row.child + 14, row.family + 2, null);
            nameTooltip(client, screen, row.child, row.family + 28, null);
            nameTooltip(client, screen, row.child, row.family + 30, null);
            nameTooltip(client, screen, (row.first + row.second) / 2, row.family + 10, null);
            expectFood(client, screen, row.slot(), row.familyFood(), new ItemStack(Blocks.RED_FLOWER));
            require(tooltipAt(client, screen, row.x, row.familyFood() + 3).isEmpty(), "Food label is an item hover target");
            clickAt(screen, row.first, row.family + 2, 0);
            clickAt(screen, row.child, row.family + 2, 1);
            clickAt(screen, row.slot(), row.familyFood(), 0);
            nameTooltip(client, screen, row.child, row.family + 2, beeTypeName(DRAGON));
            BufferedImage dragon = captureFrame(client, screen);
            renderedText(client, dragon, "Families", row.x, row.top, YELLOW, true);
            centered(client, dragon, "+", (row.first + row.second) / 2, row.family + 10);
            centered(client, dragon, "\u2192", (row.second + row.child) / 2, row.family + 10);
            centered(client, dragon, "25%", row.child, row.family + 30);
            renderedText(client, dragon, "Feeding", row.x, row.family + 53, YELLOW, true);
            renderedText(client, dragon, "Food", row.x, row.familyFood() + 4, WHITE, true);
            saveFrame(client, dragon, "beepedia-breeding-dragon.png");
            drawFrame(client, screen, row.first, row.family + 2);
            saveFrame(client, ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer()),
                    "beepedia-breeding-parent-hover.png");
            require(client.world.loadedEntityList.stream().filter(EntityResourcefulBee.class::isInstance).count() == before,
                    "family previews were added to the world");

            clickAndUpdate(screen, HONEY_CATEGORY, "Honey");
            require(DRAGON.getResourcePath().equals(searchField(screen).getText()), "category change lost the search");
            nameTooltip(client, screen, row.child, row.family + 2, beeTypeName(DRAGON));
            clickAndUpdate(screen, BEES_CATEGORY, "Bees");
            clearSearch(screen);
            search(screen, WITHER_BEE.getResourcePath());
            require(!has(screen, SIDEBAR_ROW), "viewing a family made a parent searchable");
            selectBee(screen, DRAGON);
            require(hasOverview(screen), "reselecting a bee did not reset to Overview");
            nameTooltip(client, screen, row.child, row.family + 2, null);
            clickAndUpdate(screen, "Breeding");
            checkDragonScroll(client, screen);
        }

        private static void checkDragonScroll(Minecraft client, GuiScreen screen) {
            Box box = new Box(screen);
            int tabY = namedButton(screen, "Breeding").y;
            int focusMovement = box.bottom == box.viewTop + 192 ? 3 : 0;
            clickAt(screen, box.second, box.bottom, 0);
            expectOffset(screen, 0);
            clickAt(screen, box.second, box.bottom - 1, 0);
            expectOffset(screen, focusMovement); // Bounds of the clipped Timing title, not just its glyphs.
            wheelDetail(screen, box.first, box.bottom, -1);
            expectOffset(screen, focusMovement);
            wheelDetail(screen, box.first, box.viewTop, -1);
            int cap = box.scrollCap(223), step = Math.min(focusMovement + 10, cap);
            expectOffset(screen, step);
            require(namedButton(screen, "Breeding").y == tabY - step, "the tab did not scroll with the breeding body");
            clickAndUpdate(screen, "Production");
            int clamped = Math.min(step, box.scrollCap(viewportValue(screen, VIEWPORT_CONTENT_HEIGHT)));
            expectOffset(screen, clamped);
            clickAndUpdate(screen, "Breeding");
            expectOffset(screen, clamped);
            wheelDetail(screen, box.first, box.viewTop + 1, -100);
            expectOffset(screen, cap);
            Box end = new Box(screen);
            BufferedImage image = captureFrame(client, screen);
            renderedText(client, image, "Child Growth Delay", end.x, end.top + 144, WHITE, true);
            value(client, image, "-24000", end, end.top + 144);
            expectFood(client, screen, end.slot(), end.familyFood(), new ItemStack(Blocks.RED_FLOWER));
            saveFrame(client, image, "beepedia-breeding-scroll-end.png");
            wheelDetail(screen, end.first, end.viewTop + 1, 100);
            expectOffset(screen, 0);
            nameTooltip(client, screen, box.first, box.family + 2, beeTypeName(WITHER_BEE));
        }

        private static void checkCreative(Minecraft client, GuiScreen screen) {
            selectBee(screen, DRAGON);
            clickAndUpdate(screen, "Breeding");
            Box row = new Box(screen);
            nameTooltip(client, screen, row.child, row.family + 2, beeTypeName(DRAGON));

            selectBee(screen, NO_PARENTS);
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 170);
            row = new Box(screen);
            require(has(screen, label("Overview")) && has(screen, label("Production")) && has(screen, control(BEE_TRAITS_TAB, "Traits")),
                    "a bee without parents did not get all tabs");
            BufferedImage noParents = captureFrame(client, screen);
            emptyMessage(client, noParents, "Bee has no parents.", row, row.top);
            renderedText(client, noParents, "Feeding", row.x, row.top + 14, YELLOW, true);
            renderedText(client, noParents, "Food", row.x, row.top + 32, WHITE, true);
            expectFood(client, screen, row.slot(), row.top + 28, new ItemStack(Blocks.BROWN_MUSHROOM));
            expectFood(client, screen, row.right - 16, row.top + 43, new ItemStack(Blocks.BROWN_MUSHROOM));
            nameTooltip(client, screen, row.right - 17, row.top + 28, null);
            nameTooltip(client, screen, row.right, row.top + 28, null);
            nameTooltip(client, screen, row.right - 16, row.top + 44, null);
            value(client, noParents, "4", row, row.top + 49);
            renderedText(client, noParents, "Timing", row.x, row.top + 63, YELLOW, true);
            saveFrame(client, noParents, "beepedia-breeding-no-parents.png");

            selectBee(screen, INVALID);
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 163);
            row = new Box(screen);
            BufferedImage invalid = captureFrame(client, screen);
            renderedText(client, invalid, "Families", row.x, row.top, YELLOW, true);
            emptyMessage(client, invalid, "No valid breeding recipes.", row, row.top + 14);
            renderedText(client, invalid, "Feeding", row.x, row.top + 28, YELLOW, true);
            renderedText(client, invalid, "Feed Amount", row.x, row.top + 42, WHITE, true);
            value(client, invalid, "7", row, row.top + 42);
            renderedText(client, invalid, "Timing", row.x, row.top + 56, YELLOW, true);
            renderedText(client, invalid, "Breed Delay", row.x, row.top + 70, WHITE, true);
            value(client, invalid, "321", row, row.top + 70);
            value(client, invalid, "-42", row, row.top + 84);
            require(tooltipAt(client, screen, row.slot(), row.top + 42).isEmpty()
                    && tooltipAt(client, screen, row.slot(), row.top + 56).isEmpty(), "unbound Food or Returns drew a placeholder");
            nameTooltip(client, screen, row.first, row.family + 2, null);
            saveFrame(client, invalid, "beepedia-breeding-invalid-families.png");

            require(BeeContent.families().canBreed(COAL, DRAGON) && !BeeContent.families().choose(COAL, DRAGON).isPresent(),
                    "The zero-weight family should be declared but have no selectable child");
            selectBee(screen, ZERO);
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 223);
            row = new Box(screen);
            nameTooltip(client, screen, row.first, row.family + 2, beeTypeName(DRAGON));
            nameTooltip(client, screen, row.second, row.family + 2, beeTypeName(COAL));
            BufferedImage zero = captureFrame(client, screen);
            centered(client, zero, "38%", row.child, row.family + 30);
            renderedText(client, zero, "Feeding", row.x, row.family + 53, YELLOW, true);
            saveFrame(client, zero, "beepedia-breeding-zero-weight.png");

            selectBee(screen, PortContent.id("diamond_bee"));
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 244);
            row = new Box(screen);
            int returnTop = row.familyFood() + 35;
            expectFood(client, screen, row.slot(), row.familyFood(), new ItemStack(Items.LAVA_BUCKET));
            expectFood(client, screen, row.slot(), returnTop, new ItemStack(Items.BUCKET));
            if (returnTop < row.bottom && returnTop + 16 > row.bottom) {
                expectFood(client, screen, row.slot(), row.bottom - 1, new ItemStack(Items.BUCKET));
                nameTooltip(client, screen, row.slot(), row.bottom, null);
                saveFrame(client, screen, "beepedia-breeding-clipped-return.png");
            }
            wheelDetail(screen, row.slot(), row.viewTop, -100);
            expectOffset(screen, row.scrollCap(244));
            Box end = new Box(screen);
            expectFood(client, screen, end.slot(), end.familyFood() + 49, new ItemStack(Items.BUCKET));
            nameTooltip(client, screen, end.x, end.familyFood() + 39, null);
            saveFrame(client, screen, "beepedia-breeding-returns.png");
            selectBee(screen, RETURN);
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 244);
            Box template = new Box(screen);
            wheelDetail(screen, template.slot(), template.viewTop, -100);
            expectOffset(screen, template.scrollCap(244));
            template = new Box(screen);
            expectFood(client, screen, template.slot(), template.familyFood() + 49, returnStack(7));
            saveFrame(client, screen, "beepedia-breeding-component-return.png");
            checkDefaultPage(client, screen, ABSENT, "0", "0", "0", "absent");
            checkDefaultPage(client, screen, EMPTY, "1", "6000", "-24000", "empty");
            checkMultiFamilyScroll(client, screen);
        }

        private static void checkDefaultPage(Minecraft client, GuiScreen screen, ResourceLocation bee, String amount,
                                             String cooldown, String growth, String name) {
            selectBee(screen, bee);
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 170);
            expectOffset(screen, 0);
            Box row = new Box(screen);
            BufferedImage image = captureFrame(client, screen);
            emptyMessage(client, image, "Bee has no parents.", row, row.top);
            expectFood(client, screen, row.slot(), row.top + 28, new ItemStack(Blocks.RED_FLOWER));
            value(client, image, amount, row, row.top + 49);
            value(client, image, cooldown, row, row.top + 77);
            value(client, image, growth, row, row.top + 91);
            saveFrame(client, image, "beepedia-breeding-default-" + name + ".png");
        }

        private static void checkMultiFamilyScroll(Minecraft client, GuiScreen screen) {
            selectBee(screen, MULTI);
            expectOffset(screen, 0);
            clickAndUpdate(screen, "Breeding");
            expectHeight(screen, 382);
            Box top = new Box(screen);
            require(top.scrollCap(382) >= 90, "a supported wide or narrow view must let the family cross the top edge");
            BufferedImage multi = captureFrame(client, screen);
            String[] chances = {"25%", "38%", "100%", "10%"}; // Authored order; the upstream Set does not guarantee an order.
            for (int i = 0; i < chances.length; ++i) {
                int y = top.family + i * 53 + 30;
                if (y + 10 <= top.bottom) centered(client, multi, chances[i], top.child, y);
            }
            saveFrame(client, multi, "beepedia-breeding-multi.png");
            wheelDetail(screen, top.x, top.viewTop, -.3);
            expectOffset(screen, 3);
            wheelDetail(screen, top.outerRight - 5, top.viewTop + 10, -1);
            expectOffset(screen, 13);
            wheelDetail(screen, top.x, top.viewTop, -7.75);
            expectOffset(screen, 90);
            Box clip = new Box(screen);
            require(clip.family == clip.viewTop - 6 && !has(screen, label("Breeding")), "the header or tabs remained pinned");
            nameTooltip(client, screen, clip.first, clip.viewTop - 1, null);
            nameTooltip(client, screen, clip.first, clip.viewTop, beeTypeName(WITHER_BEE));
            nameTooltip(client, screen, clip.first, clip.family + 27, beeTypeName(WITHER_BEE));
            nameTooltip(client, screen, clip.first, clip.family + 28, null);
            nameTooltip(client, screen, clip.right, clip.viewTop + 4, null);
            clickAt(screen, clip.first, clip.viewTop + 4, 0);
            expectOffset(screen, 90); // A clipped bee preview does not focus or reveal its row.
            saveFrame(client, screen, "beepedia-breeding-clipped.png");
            int sx = top.outerRight - 5, sy = top.viewTop + 6;
            clickAt(screen, sx, sy, 0);
            ProductionLayout.invokeScrollMouse(ProductionLayout.DRAG, screen, sx, top.bottom - 1, 0, 100L);
            ProductionLayout.invokeScrollMouse(ProductionLayout.RELEASE, screen, sx, top.bottom - 1, 0);
            int cap = top.scrollCap(382);
            expectOffset(screen, cap);
            Box end = new Box(screen);
            BufferedImage bottom = captureFrame(client, screen);
            centered(client, bottom, "10%", end.child, end.family + 3 * 53 + 30);
            value(client, bottom, "-24000", end, end.bottom - 9);
            saveFrame(client, bottom, "beepedia-breeding-multi-end.png");
            clearSearch(screen);
            search(screen, "nonexistent_breeding_filter");
            expectOffset(screen, cap);
            value(client, captureFrame(client, screen), "-24000", end, end.bottom - 9);

            clickAndUpdate(screen, HONEY_CATEGORY, "Honey");
            clearSearch(screen);
            search(screen, "rainbow");
            clickSidebar(screen, rainbowName());
            expectHeight(screen, 468);
            expectOffset(screen, cap);
            wheelDetail(screen, top.x, top.viewTop, -100);
            expectOffset(screen, top.scrollCap(468));
            clickAndUpdate(screen, BEES_CATEGORY, "Bees");
            selectBee(screen, NO_PARENTS);
            expectOffset(screen, 0);
            clickAndUpdate(screen, "Breeding");
            expectOffset(screen, 0);
            expectHeight(screen, 170);
        }

        private static void selectBee(GuiScreen screen, ResourceLocation bee) {
            clearSearch(screen);
            search(screen, bee.getResourcePath());
            if (INVALID.equals(bee) || ZERO.equals(bee) || MULTI.equals(bee) || ABSENT.equals(bee)
                    || EMPTY.equals(bee) || RETURN.equals(bee)) {
                // These startup-only fixture species have no bee_type language entries.
                require(buttons(screen).stream().filter(SIDEBAR_ROW).count() == 1, "expected one result for fixture " + bee);
                clickAndUpdate(screen, SIDEBAR_ROW, "sidebar result for " + bee);
            } else {
                clickSidebar(screen, beeTypeName(bee));
            }
        }

        private static void verifyGeneratedReturn(MinecraftServer server) {
            require(server.getCommandManager().executeCommand(server, "resourcefulbees generate recipe breeder") == 1,
                    "breeder recipe export failed in the isolated fixture client");
            String name = "coal_bee_beepedia_feed_return_bee_beepedia_feed_return_bee";
            Path recipe = Loader.instance().getConfigDir().toPath()
                    .resolve("resourcefulbees/resources/data/resourcefulbees/recipe/breeder/" + name + ".json");
            ResourceLocation id = PortContent.id("breeder/" + name);
            try (Reader in = Files.newBufferedReader(recipe, StandardCharsets.UTF_8)) {
                JsonObject json = new JsonParser().parse(in).getAsJsonObject();
                JsonObject parent = json.getAsJsonObject("parent2");
                require(RETURN.toString().equals(parent.get("displayEntity").getAsString())
                        && parent.get("feedAmount").getAsInt() == 2
                        && parent.getAsJsonObject("returnItem").get("count").getAsInt() == 7,
                        "export lost the distinct feed amount or template count");
                BreederDisplay display = BreederRecipes.prepare(Collections.singletonMap(id, json)).displays().stream()
                        .filter(row -> id.equals(row.recipe)).findFirst()
                        .orElseThrow(() -> new IllegalStateException("export did not decode into a breeder display"));
                require(RETURN.equals(display.second.displayEntity) && display.second.feed.amount == 2
                        && ItemStack.areItemStacksEqual(returnStack(2), display.second.returnItem()),
                        "imported breeder recipe did not project the two-component return at the consumed count");
                FMLLog.log.info("[coal smoke] Verified breeding return template export and machine decode (7 declared, 2 returned)");
            } catch (IOException failure) {
                throw new IllegalStateException("Could not read and decode the generated breeder recipe", failure);
            }
        }

        private static ItemStack returnStack(int count) {
            ItemStack expected = new ItemStack(Items.DYE, count, 15);
            expected.setRepairCost(5);
            NBTTagCompound custom = new NBTTagCompound();
            custom.setString("fixture", "feed_return");
            custom.setByte("Damage", (byte) 23);
            expected.setTagInfo("minecraft:custom_data", custom);
            return expected;
        }

        private static void nameTooltip(Minecraft client, GuiScreen screen, int x, int y, String name) {
            TooltipCapture tooltip = captureTooltip(client, screen, x, y);
            List<String> expected = name == null ? Collections.emptyList() : Collections.singletonList(name);
            require(tooltip.stack.isEmpty() && tooltip.lines.equals(expected), "expected preview tooltip " + expected + ", got " + tooltip.lines);
        }

        private static void expectFood(Minecraft client, GuiScreen screen, int x, int y, ItemStack expected) {
            ItemStack actual = tooltipAt(client, screen, x, y);
            require(ItemStack.areItemStacksEqual(expected, actual), "expected Breeding stack " + expected + ", got " + actual);
        }

        private static void value(Minecraft client, BufferedImage actual, String text, Box box, int y) {
            renderedText(client, actual, text, box.right - client.fontRenderer.getStringWidth(text), y, GREEN);
        }

        private static void centered(Minecraft client, BufferedImage actual, String text, int center, int y) {
            renderedText(client, actual, text, center - client.fontRenderer.getStringWidth(text) / 2, y, WHITE, true);
        }

        private static void emptyMessage(Minecraft client, BufferedImage image, String text, Box row, int y) {
            int x = row.x + Math.round((row.right - row.x) * .5F) - Math.round(client.fontRenderer.getStringWidth(text) * .5F);
            renderedText(client, image, text, x, y, DARK_GRAY);
        }

        private static final class Box {
            final int x, right, outerRight, viewTop, top, bottom, family, first, second, child;

            Box(GuiScreen screen) {
                x = beeX(screen);
                outerRight = beeRight(screen);
                viewTop = beeTop(screen);
                bottom = beeBottom(screen);
                right = outerRight - (scrollCap(viewportValue(screen, VIEWPORT_CONTENT_HEIGHT)) > 0 ? 10 : 0);
                top = viewTop + 70 - viewportValue(screen, VIEWPORT_OFFSET);
                family = top + 14; // Font height 9 plus upstream's 5px gap.
                first = x + (right - x) / 6;
                second = x + (right - x) / 2;
                child = x + (right - x) * 5 / 6;
            }

            int slot() { return right - 15; }
            int familyFood() { return family + 67; }
            int scrollCap(int contentHeight) { return Math.max(0, contentHeight - (bottom - viewTop)); }
        }
    }

    private static void require(boolean state, String message) { CoalSmokeMod.require(state, "Beepedia book: " + message); }
}
