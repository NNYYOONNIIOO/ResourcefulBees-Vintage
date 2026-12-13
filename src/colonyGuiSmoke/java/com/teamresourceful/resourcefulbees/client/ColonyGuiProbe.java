package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.DipperLogistics;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.input.Keyboard;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** A separate stock-Forge mod: operate the actual controller GUI, then assert integrated server state and client snapshots. */
@Mod(modid = ColonyGuiProbe.ID, name = "Colony Controller GUI Probe", version = "1.1", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = ColonyGuiProbe.ID, value = Side.CLIENT)
public final class ColonyGuiProbe {
    static final String ID = "rb_colony_gui_probe";
    private static final String WORLD = "colony-gui-probe";
    private static final UUID A = new UUID(0xC0L, 7), B = new UUID(0xC0L, 6), BEE = new UUID(0xBEEL, 1);
    private static final UUID FIRST = new UUID(0xC0L, 1), DISABLED = new UUID(0xC0L, 2);
    private static final boolean COMPACT = Boolean.getBoolean("resourcefulbees.smoke.colonyGuiCompact");
    private static final String ENABLED = "resourcefulbees.smoke.colonyGui";
    private static final boolean REOPENED_ONLY = Boolean.getBoolean("resourcefulbees.smoke.colonyGuiReopenedOnly");
    private static final boolean CONTINUATION = Boolean.getBoolean("resourcefulbees.smoke.colonyGuiContinuation");
    private static final boolean OFFHAND_ONLY = Boolean.getBoolean("resourcefulbees.smoke.colonyGuiOffhandSwap");
    private static final boolean OFFHAND_OVERFLOW = Boolean.getBoolean("resourcefulbees.smoke.colonyGuiOffhandOverflow");
    private static final boolean OFFHAND_SCOPE = OFFHAND_ONLY || OFFHAND_OVERFLOW;
    private static final boolean TAB_FOCUS = Boolean.getBoolean("resourcefulbees.smoke.colonyGuiTabFocus");
    private static final String TAB_FOCUS_SCHEMA = "rb-colony-controller-tab-focus-v1";
    private static final String TAB_FOCUS_VERDICT = " tab focus only; arrows kept the page; Enter switched; rebound inventory closed both menus";
    private static final String OVERFLOW_SCHEMA = "rb-colony-controller-offhand-overflow-v1";
    private static final String OVERFLOW_VERDICT = " offhand overflow only; locked and vetoed swaps untouched; one tagged native drop";
    private static final String OVERFLOW_TAG = "RBOffhandOverflow";
    private static final String OFFHAND_ACTION_SCHEMA = "rb-colony-controller-offhand-actions-v1";
    private static final String OFFHAND_VERDICT = " offhand swap only; hidden tab refused; install and recovery synced; locked tier intact";
    private static final String ACTION_SCHEMA = "rb-colony-controller-actions-v1";
    private static final String CONTINUATION_VERDICT = " 06-10,12-13 only; live controller actions and synchronized reopen witnessed";
    private static final StringBuilder actions = new StringBuilder(TAB_FOCUS ? TAB_FOCUS_SCHEMA : OFFHAND_OVERFLOW ? OVERFLOW_SCHEMA
            : OFFHAND_ONLY ? OFFHAND_ACTION_SCHEMA : ACTION_SCHEMA).append('\n');
    private static final String LANGUAGE = System.getProperty("resourcefulbees.smoke.colonyGuiLanguage", "en_us");
    private static final boolean ZH = "zh_cn".equals(LANGUAGE);
    private static final String GUI_KEYS = "gui.resourcefulbees.colony_controller.";
    private static final String DIPPER_KEYS = "items.resourcefulbees.honey_dipper.";
    private static final List<ITextComponent> editFeedback = new ArrayList<>();
    private static final String FORGE = "14.23.5.2859", FFD = "1.7.1";
    private static final long STARTED = System.nanoTime();
    private static int step, frames, autoObservedAt = -1, reopenedObservedAt = -1;
    private static boolean finished, loggedToastPolicy;
    private static boolean offhandKeyPending;
    private static long offhandDeadline, offhandSettlesAt, overflowSetupDeadline;
    private static long tabFocusDeadline;
    private static int tabFocusWindow;
    // World and veto counters are accessed only by this fixture's logical server.
    private static WorldServer overflowWorld;
    private static EntityPlayerMP overflowPlayer;
    private static boolean vetoOverflowJoin, triedOverflowReentry;
    private static int overflowJoinAttempts;
    private static UUID witnessedOverflow;
    private static BlockPos position;
    private static int synchronizedFrame = -1;
    private static UUID editedRoute;
    private static long editFeedbackDeadline;
    private static GuiCourierType chooser;
    private static List<GuiButton> chooserButtons = Collections.emptyList();

    @SubscribeEvent public static void chat(ClientChatReceivedEvent event) {
        if ((step == 23 || step == 24) && event.getType() == ChatType.SYSTEM) editFeedback.add(event.getMessage());
    }

    @SubscribeEvent public static void chooserOpened(GuiScreenEvent.InitGuiEvent.Post event) {
        if (ZH && step == 28 && event.getGui() instanceof GuiCourierType) {
            chooser = (GuiCourierType) event.getGui();
            chooserButtons = new ArrayList<>(event.getButtonList());
        }
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        if (finished || !Boolean.getBoolean(ENABLED)) return;
        if (event.phase == TickEvent.Phase.END) {
            ++frames;
            return;
        }
        if (TAB_FOCUS) return;
        Minecraft client = Minecraft.getMinecraft();
        IntegratedServer server = client.getIntegratedServer();
        if (server != null && WORLD.equals(server.getFolderName()) && client.currentScreen instanceof GuiColonyController) {
            // Vanilla renders toasts AFTER the screen. Clear only on the private fixture's controller renders.
            client.getToastGui().clear();
            if (!loggedToastPolicy) {
                loggedToastPolicy = true;
                FMLLog.log.info("[colony GUI] fixture-only: clearing the toast queue before controller frames");
            }
        }
    }

    @SubscribeEvent public static void overflowJoin(EntityJoinWorldEvent event) {
        if (!OFFHAND_OVERFLOW || event.getWorld() != overflowWorld || !(event.getEntity() instanceof EntityItem)
                || !ItemStack.areItemStacksEqual(((EntityItem) event.getEntity()).getItem(), overflowStack(2, "displaced"))) return;
        ++overflowJoinAttempts;
        if (vetoOverflowJoin) {
            event.setCanceled(true);
        } else if (!triedOverflowReentry) {
            // Test a synchronous Forge callback attempting a second transaction, not another input packet.
            triedOverflowReentry = true;
            overflowPlayer.openContainer.slotClick(0, ContainerColonyController.OFFHAND_SWAP_SLOT, ClickType.SWAP, overflowPlayer);
        }
    }

    @SubscribeEvent public static void offhandKeyFrame(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!OFFHAND_SCOPE || !offhandKeyPending || finished || !Boolean.getBoolean(ENABLED)
                || !(event.getGui() instanceof GuiColonyController)) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            require(client.getIntegratedServer() != null && WORLD.equals(client.getIntegratedServer().getFolderName()),
                    "offhand witness must use the private fixture world");
            GuiColonyController gui = (GuiColonyController) event.getGui();
            ContainerColonyController menu = (ContainerColonyController) gui.inventorySlots;
            int x = gui.getGuiLeft() + 70, y = gui.getGuiTop() + 190 + (COMPACT ? -64 : 0);
            require(x >= 0 && x < gui.width && y >= 0 && y < gui.height, "radius hover is outside the viewport");
            // Use the actual container render to establish the hovered slot, not reflection or a direct slot/packet call.
            gui.drawScreen(x, y, event.getRenderPartialTicks());
            require(gui.getSlotUnderMouse() == (menu.upgradesVisible() ? menu.getSlot(0) : null), "radius slot hover gate");
            int key = client.gameSettings.keyBindSwapHands.getKeyCode();
            require(key != Keyboard.KEY_NONE, "Swap Hands is not bound");
            ItemStack localHand = OFFHAND_OVERFLOW ? client.player.getHeldItemOffhand().copy() : ItemStack.EMPTY;
            ItemStack localUpgrade = OFFHAND_OVERFLOW ? menu.getSlot(0).getStack().copy() : ItemStack.EMPTY;
            List<EntityItem> localDrops = OFFHAND_OVERFLOW ? overflowDrops(client.world) : Collections.emptyList();
            gui.keyTyped('\0', key);
            if (OFFHAND_OVERFLOW) {
                require(ItemStack.areItemStacksEqual(localHand, client.player.getHeldItemOffhand())
                                && ItemStack.areItemStacksEqual(localUpgrade, menu.getSlot(0).getStack())
                                && overflowDrops(client.world).equals(localDrops),
                        "Swap Hands predicted an inventory change or local drop on the client");
            }
            offhandSettlesAt = server(client, () -> serverPlayer(client).world.getTotalWorldTime() + 6);
            offhandKeyPending = false;
        } catch (Throwable error) {
            FMLLog.log.error("[colony GUI] offhand key failed at step " + step, error);
            finish(client, "FAIL step=" + step + " " + error);
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || !Boolean.getBoolean(ENABLED)) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - STARTED < TimeUnit.SECONDS.toNanos(150), "timed out at step " + step);
            run(client);
        } catch (Throwable error) {
            FMLLog.log.error("[colony GUI] failed at step " + step, error);
            finish(client, "FAIL step=" + step + " " + error);
        }
    }

    private static void run(Minecraft client) throws Exception {
        if (step == 0 && client.currentScreen instanceof GuiMainMenu) {
            require(FORGE.equals(ForgeVersion.getVersion()), "expected Forge " + FORGE);
            require((REOPENED_ONLY ? 1 : 0) + (CONTINUATION ? 1 : 0) + (OFFHAND_ONLY ? 1 : 0) + (OFFHAND_OVERFLOW ? 1 : 0)
                    + (TAB_FOCUS ? 1 : 0) <= 1, "select one capture scope");
            require(!(REOPENED_ONLY || CONTINUATION || OFFHAND_SCOPE || TAB_FOCUS) || "en_us".equals(LANGUAGE), "scoped captures use en_us");
            require(LANGUAGE.equals(client.gameSettings.language)
                    && LANGUAGE.equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode()),
                    "expected loaded locale " + LANGUAGE);
            ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
            require(ffd != null && FFD.equals(ffd.getVersion()), "expected loaded FFD " + FFD);
            require(!new File(client.mcDataDir, "saves/" + WORLD).exists(), "use a fresh game directory");
            client.gameSettings.pauseOnLostFocus = false;
            client.gameSettings.renderDistanceChunks = 3;
            next();
            client.launchIntegratedServer(WORLD, WORLD,
                    new WorldSettings(9963505L, OFFHAND_SCOPE ? GameType.SURVIVAL : GameType.CREATIVE,
                            false, false, WorldType.FLAT).enableCommands());
        } else if (step == 1 && client.player != null && client.world != null && client.currentScreen == null) {
            position = server(client, () -> {
                EntityPlayerMP player = serverPlayer(client);
                BlockPos pos = player.getPosition().east(2);
                player.world.setBlockState(pos, ColonyContent.CONTROLLER.getDefaultState());
                if (OFFHAND_OVERFLOW) {
                    // Opening the real block requires an empty main hand. Fill the inventory only after it opens.
                    require(player.getHeldItemMainhand().isEmpty() && player.getHeldItemOffhand().isEmpty(),
                            "overflow fixture must start with empty hands");
                    player.world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
                } else if (OFFHAND_ONLY) {
                    player.setHeldItem(EnumHand.OFF_HAND, offhandRadiusStack());
                    player.inventoryContainer.detectAndSendChanges();
                } else if (!TAB_FOCUS) {
                    player.inventory.setInventorySlotContents(1, new ItemStack(ColonyContent.upgrade(TileColonyController.RADIUS_SLOT)));
                    player.inventory.offHandInventory.set(0, new ItemStack(HoneyPotContent.DIPPER));
                }
                return pos;
            });
            if (OFFHAND_OVERFLOW) startOverflowSetupWait();
            next();
        } else if (step == 24 && client.currentScreen == null) {
            if (editFeedbackDeadline == 0) {
                editedRoute = server(client, () -> verifyEndpointEdit(client));
                editFeedbackDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            }
            if (editFeedback.size() < 3) {
                require(System.nanoTime() - editFeedbackDeadline < 0, "missing endpoint edit system chat: " + editFeedback);
                return;
            }
            require(editFeedback.size() == 3, "unexpected extra endpoint edit system chat: " + editFeedback);
            verifyEditMessage(0, "edit_source_selected");
            verifyEditMessage(1, "edit_endpoint_rejected");
            verifyEditMessage(2, "edit_endpoint_queued");
            action("arm_source_edit_dipper", "route=" + editedRoute + "; offhand source selection; duplicate endpoint=FAIL, "
                    + "replacement=SUCCESS, pending=true; selected/rejected/queued system chat; not a completed retarget");
            next();
        } else if ((step == 2 || step == 25) && client.currentScreen == null
                && client.world.getBlockState(position).getBlock() == ColonyContent.CONTROLLER
                && (!(OFFHAND_OVERFLOW || TAB_FOCUS) || client.world.getTileEntity(position) instanceof TileColonyController)) {
            if (OFFHAND_OVERFLOW) require(client.player.getHeldItemMainhand().isEmpty() && !client.player.isSneaking(),
                    "overflow fixture must open with an empty main hand, not sneaking");
            EnumActionResult use = client.playerController.processRightClickBlock(client.player, client.world, position, EnumFacing.UP,
                    new Vec3d(position.getX() + 0.5, position.getY() + 1, position.getZ() + 0.5), EnumHand.MAIN_HAND);
            if (OFFHAND_OVERFLOW) {
                FMLLog.log.info("[colony GUI overflow] right click {}: {}; {}", position, use, overflowClientState(client));
                require(use == EnumActionResult.SUCCESS, "client did not accept the empty-hand Controller activation: " + use);
                startOverflowSetupWait();
            }
            if (TAB_FOCUS) {
                require(use == EnumActionResult.SUCCESS, "client did not accept Controller activation: " + use);
                startTabFocusWait();
            }
            next();
        }
        if (TAB_FOCUS && step >= 3) {
            tabFocusScope(client);
            return;
        }
        if (OFFHAND_OVERFLOW && step == 2) {
            awaitOverflowSetup(client, false, "client did not see the Controller block and tile before opening");
            return;
        }
        if (step == 27 && client.currentScreen == null) {
            next();
            // Exercise the stock S2C prompt and real screen with all types; do not submit a synthetic route.
            server(client, () -> { ColonyNetwork.chooseType(serverPlayer(client), EnumHand.OFF_HAND, BEE, 0b111); return true; });
            return;
        }
        if (step == 28 && chooser != null && client.currentScreen == chooser && frames >= 2) {
            verifyChooser(client);
            pass(client);
            return;
        }
        if (!(client.currentScreen instanceof GuiColonyController) || frames < 2) {
            if (OFFHAND_OVERFLOW && (step == 3 || step == 4)) {
                awaitOverflowSetup(client, false, "Controller window did not open/render or was closed before seeding finished");
            }
            return;
        }
        GuiColonyController gui = (GuiColonyController) client.currentScreen;
        ContainerColonyController menu = (ContainerColonyController) gui.inventorySlots;
        // Independent expected coordinates: do not obtain probe targets from the controller's layout helper.
        int compact = COMPACT ? -64 : 0;
        if (OFFHAND_OVERFLOW) {
            offhandOverflowScope(client, gui, menu, compact);
            return;
        }
        if (OFFHAND_ONLY) {
            offhandScope(client, gui, menu, compact);
            return;
        }
        int routeScroll = COMPACT ? 67 : 29;
        int confirmScroll = routeScroll + 35;
        switch (step) {
            case 3:
                require(client.displayWidth == (COMPACT ? 854 : 1024) && client.displayHeight == (COMPACT ? 480 : 768)
                        && gui.width == (COMPACT ? 427 : 512) && gui.height == (COMPACT ? 240 : 384)
                        && gui.getGuiLeft() == (COMPACT ? 85 : 128) && gui.getGuiTop() == (COMPACT ? 2 : 42),
                        "wrong display, GUI scale or canvas origin");
                verifySlots(client, menu, ContainerColonyController.OVERVIEW, compact);
                if (REOPENED_ONLY) {
                    server(client, () -> { seedReopenedState(client); return true; });
                    click(gui, 211, 35); // Real Upgrades tab and inventory interaction; no 01–11 screenshots.
                    enterStep(21);
                    break;
                }
                BufferedImage overview = CONTINUATION ? frame(client) : capture(client, "01-overview-empty");
                pixel(overview, gui, 4, 4, 0x20242c);
                pixel(overview, gui, 61, 182 + compact, 0x20242c);
                pixel(overview, gui, 46, 273 + compact, 0x20242c);
                if (ZH) {
                    String[] pages = {"overview", "routes", "couriers", "upgrades"};
                    for (int i = 0; i < pages.length; i++) {
                        visibleLabel(client, overview, gui.getGuiLeft() + 16 + 56 * i, gui.getGuiTop() + 31,
                                54, 0x555555, locale(GUI_KEYS + "tab." + pages[i]));
                    }
                    visibleLabel(client, overview, gui.getGuiLeft() + 16, gui.getGuiTop() + 50, 224, 0x555555,
                            locale(GUI_KEYS + "operating_radius", menu.view().radius));
                }
                require(!wheel(gui, 100, 135, -120), "Overview should not claim wheel input");
                click(gui, 71, 35);
                require(menu.tab() == ContainerColonyController.OVERVIEW, "radio gap switched tabs");
                click(gui, 72, 35, 1); // Olympus buttons accept secondary clicks; left edge is inclusive.
                next();
                break;
            case 4:
                verifySlots(client, menu, ContainerColonyController.ROUTES, compact);
                require(menu.view().routes.isEmpty(), "expected empty route snapshot");
                require(!wheel(gui, 100, 135, -120), "empty Routes should not claim wheel input");
                click(gui, 73, 281 + compact);
                require(client.player.inventory.getItemStack().isEmpty()
                        && server(client, () -> serverPlayer(client).inventory.getItemStack().isEmpty()
                                && serverPlayer(client).inventory.getStackInSlot(1).getItem() == ColonyContent.upgrade(TileColonyController.RADIUS_SLOT)),
                        "hidden hotbar picked up an item");
                action("tab_slot_gate_hidden", "39 slots disabled on Routes on client/server; hidden hotbar item remained in place");
                if (!CONTINUATION) capture(client, "02-routes-empty");
                click(gui, 155, 35);
                next();
                break;
            case 5:
                verifySlots(client, menu, ContainerColonyController.COURIERS, compact);
                require(menu.view().couriers.isEmpty(), "expected empty courier snapshot");
                if (!CONTINUATION) capture(client, "03-couriers-empty");
                server(client, () -> { seed(client); return true; });
                next();
                break;
            case 6:
                if (menu.view().couriers.size() != 1 || menu.view().routes.size() != 7) {
                    autoObservedAt = -1;
                    return;
                }
                require(menu.view().couriers.get(0).id.equals(BEE) && !menu.view().couriers.get(0).manual,
                        "expected one synced automatic fixture courier");
                if (!captureRenderedAutomaticCourier(client, gui, menu.view().couriers.get(0).name)) return;
                click(gui, 239, 71, 1); // Last pixel of the 224-wide filled selector.
                require(wheel(gui, 16, 90, -120), "courier dropdown was not open");
                require(!wheel(gui, 100, 35, -120), "courier dropdown consumed outside wheel");
                click(gui, 99, 35);
                require(menu.tab() == ContainerColonyController.COURIERS, "courier dropdown dismissed through to Routes");
                require(!wheel(gui, 16, 90, -120), "outside tab click did not dismiss courier dropdown");
                action("modal_dismissal", "courier popup did not consume outside wheel; outside tab click closed it without switching tabs");
                click(gui, 99, 35);
                next();
                break;
            case 7:
                verifySlots(client, menu, ContainerColonyController.ROUTES, compact);
                if (!CONTINUATION) {
                    BufferedImage enabledRoute = capture(client, "05-routes-unscrolled");
                    if (ZH) {
                        // Same existing fixture: the initial selected route is enabled and transports items.
                        visibleLabel(client, enabledRoute, gui.getGuiLeft() + 16, gui.getGuiTop() + 108, 214, 0x555555,
                                locale(GUI_KEYS + "route.status", locale(GUI_KEYS + "route.enabled")));
                        visibleLabel(client, enabledRoute, gui.getGuiLeft() + 16, gui.getGuiTop() + 120, 214, 0x555555,
                                locale(GUI_KEYS + "route.resource", locale(GUI_KEYS + "resource.item")));
                    }
                }
                click(gui, 100, 71);
                click(gui, 224, 179); // A click on the popup track alone moves to the bottom, without closing it.
                require(wheel(gui, 16, 90, -120), "track click closed the route dropdown");
                require(!wheel(gui, 100, 205, -120), "route popup sent outside wheel to the scrollable details or consumed it");
                next();
                break;
            case 8:
                capture(client, "06-route-dropdown-scrolled");
                click(gui, 221, 170); // Two pixels between the clipped last entry and the scrollbar.
                require(!wheel(gui, 16, 90, -120), "clicking the gap should dismiss the dropdown");
                action("scrollbar_track_gutter", "06-route-dropdown-scrolled.png; popup track click kept modal open; gutter click dismissed it");
                // Relative LayoutWidget drag: 4 px in the full viewport or 15 px in compact reaches the bottom.
                // Release outside the pane; the captured scrollbar must still process that drag.
                drag(gui, 234, 144, 244, COMPACT ? 159 : 148);
                click(gui, 100, 246 - routeScroll, 1);
                next();
                break;
            case 9:
                if (menu.view().routes.get(0).priority != 6) return;
                require(server(client, () -> tile(client).routes().get(FIRST).priority == 6
                        && tile(client).routes().get(A).priority == 5), "popup gutter selected a route or detail drag hit the wrong button");
                click(gui, 239, 71, 2);
                drag(gui, 224, 86, 245, 184); // Absolute ListWidget drag can leave the popup and must not dismiss it.
                require(wheel(gui, 16, 90, -120), "outside drag dismissed the route dropdown");
                require(!wheel(gui, 100, 205, 120), "route dropdown consumed outside wheel after drag");
                action("scrollbar_detail_popup_drag", "detail thumb dragged outside and Priority +1 hit original first UUID=" + FIRST
                        + "; popup thumb dragged outside, stayed open, and ignored outside wheel");
                server(client, () -> {
                    TileColonyController tile = tile(client);
                    CourierRoute disabled = tile.routes().get(DISABLED);
                    require(disabled != null && tile.removeRoute(DISABLED) && tile.addRoute(disabled), "could not reorder route fixture");
                    return true;
                });
                next();
                break;
            case 10:
                if (!DISABLED.equals(menu.view().routes.get(6).id)) return;
                if (CONTINUATION) {
                    require(A.equals(menu.view().routes.get(5).id), "expected original seventh route to move to label Route 6");
                    action("route_snapshot_reordered", "disabled UUID=" + DISABLED + " moved to row 7; original row 7 UUID=" + A
                            + " now has label Route 6; clicking old row 7 in the still-open popup");
                }
                click(gui, 100, 170); // Still the original seventh UUID (A), not the newly seventh disabled route.
                next();
                break;
            case 11:
                capture(client, "07-route-actions-scrolled");
                click(gui, 100, 246 - routeScroll);
                next();
                break;
            case 12:
                if (menu.view().routes.stream().noneMatch(r -> A.equals(r.id) && r.priority == 6)) return;
                require(server(client, () -> tile(client).routes().get(A).priority) == 6, "wrong route received the priority request");
                action("stable_route_uuid_priority", "07-route-actions-scrolled.png; Route 6 UUID=" + A
                        + "; old popup row selected same UUID; priority=6 on client/server after +1");
                click(gui, 100, 224 - routeScroll);
                next();
                break;
            case 13:
                if (menu.view().routes.stream().noneMatch(r -> A.equals(r.id) && !r.enabled)) return;
                require(!server(client, () -> tile(client).routes().get(A).enabled), "disabled only on the client");
                action("route_disable", "route=" + A + "; enabled=false on client/server");
                click(gui, 100, 289 - routeScroll);
                gui.keyTyped('\r', Keyboard.KEY_RETURN); // Focus on the old Delete button must not confirm the new action.
                scroll(gui, 100, 170);
                next();
                break;
            case 14:
                require(server(client, () -> tile(client).routes().containsKey(A)), "opening confirmation deleted a route");
                capture(client, "08-route-confirmation");
                action("route_delete_open_return", "08-route-confirmation.png; opening confirmation and pressing Return left route=" + A + " on server");
                click(gui, 100, 324 - confirmScroll, 1);
                next();
                break;
            case 15:
                require(server(client, () -> tile(client).routes().containsKey(A)), "cancel deleted a route");
                action("route_delete_cancel", "cancel left route=" + A + " on server");
                click(gui, 100, 289 - routeScroll);
                scroll(gui, 100, 170);
                click(gui, 100, 301 - confirmScroll);
                next();
                break;
            case 16:
                if (menu.view().routes.size() != 6) return;
                require(!server(client, () -> tile(client).routes().containsKey(A)), "deletion did not reach server");
                if (CONTINUATION) require(menu.view().routes.stream().noneMatch(r -> A.equals(r.id)), "deleted route remained in client snapshot");
                action("route_delete_confirm", "confirm removed route=" + A + "; 6 routes remain in client snapshot");
                click(gui, 155, 35);
                next();
                break;
            case 17:
                verifySlots(client, menu, ContainerColonyController.COURIERS, compact);
                click(gui, 100, 177);
                next();
                break;
            case 18:
                if (!menu.view().couriers.get(0).manual) return;
                require(server(client, () -> tile(client).couriers().isManual(BEE)), "manual scheduling did not reach server");
                if (CONTINUATION) require(BEE.equals(menu.view().couriers.get(0).id), "wrong manual courier snapshot");
                action("courier_manual", "courier=" + BEE + "; manual=true on client/server");
                click(gui, 100, 213);
                next();
                break;
            case 19:
                if (CONTINUATION) require(wheel(gui, 16, COMPACT ? 103 : 223, -120), "preferred dropdown was not open");
                capture(client, "09-manual-preferred-route-dropdown");
                // Popup flies above its anchor at a short scale. Fifth entry is the last enabled courier route.
                int popupTop = COMPACT ? 103 : 223;
                click(gui, 100, popupTop + 91);
                action("courier_preference_popup", "09-manual-preferred-route-dropdown.png; clicked fifth option at controller-relative 100," + (popupTop + 91));
                next();
                break;
            case 20:
                if (!synchronizedFrame(B.equals(menu.view().couriers.get(0).preferred))) return;
                require(server(client, () -> B.equals(tile(client).couriers().preferredRoute(BEE))), "preferred route did not reach server");
                if (CONTINUATION) {
                    require(BEE.equals(menu.view().couriers.get(0).id) && menu.view().couriers.get(0).manual
                            && B.equals(menu.view().routes.get(4).id), "expected manual courier and preference label Route 5");
                    require(server(client, () -> tile(client).couriers().isManual(BEE)), "preferred route reset server manual mode");
                }
                capture(client, "10-courier-manual-synced");
                action("courier_preference_sync", "10-courier-manual-synced.png; preferred Route 5 UUID=" + B
                        + "; manual=true; client/server agree; preference, not dispatch");
                click(gui, 211, 35);
                next();
                break;
            case 21:
                verifySlots(client, menu, ContainerColonyController.UPGRADES, compact);
                if (!REOPENED_ONLY) {
                    BufferedImage upgrades = CONTINUATION ? frame(client) : capture(client, "11-upgrades-before");
                    for (int x : new int[]{61, 118, 175}) pixel(upgrades, gui, x, 182 + compact, 0x555b68);
                    pixel(upgrades, gui, 46, 273 + compact, 0x20242c); // no player-slot frame
                    if (ZH) visibleLabel(client, upgrades, gui.getGuiLeft() + 12, gui.getGuiTop() + 8, 232, 0x404040,
                            locale(GUI_KEYS + "title"));
                }
                // Pick up the radius upgrade, then attempt a secondary tab click before finishing the vanilla gesture.
                gui.mouseClicked(gui.getGuiLeft() + 73, gui.getGuiTop() + 281 + compact, 0);
                click(gui, 99, 35, 1);
                require(menu.tab() == ContainerColonyController.UPGRADES, "tab changed during inventory gesture");
                gui.mouseReleased(gui.getGuiLeft() + 73, gui.getGuiTop() + 281 + compact, 0);
                require(client.player.inventory.getItemStack().getItem() == ColonyContent.upgrade(TileColonyController.RADIUS_SLOT), "hotbar slot hitbox");
                click(gui, 70, 190 + compact); // place it in the first upgrade slot
                action("tab_slot_gate_upgrade_gesture", "39 slots enabled on Upgrades on client/server; secondary tab click blocked during hotbar pickup; placed radius item in slot 0");
                next();
                break;
            case 22:
                if (!synchronizedFrame(menu.view().radius == 32)) return;
                require(menu.getSlot(0).getHasStack() && server(client, () -> tile(client).radius()) == 32, "upgrade click did not synchronize");
                if (CONTINUATION) require(menu.getSlot(0).getStack().getItem() == ColonyContent.upgrade(TileColonyController.RADIUS_SLOT),
                        "radius slot holds the wrong item");
                if (!REOPENED_ONLY) capture(client, "12-upgrades-synced");
                action("upgrade_sync", "12-upgrades-synced.png; radius item in slot 0; radius=32 on client/server");
                click(gui, 99, 35);
                next();
                break;
            case 23:
                verifySlots(client, menu, ContainerColonyController.ROUTES, compact);
                // Scroll back to the top before pressing the real Edit Source hitbox.
                gui.scrollAt(gui.getGuiLeft() + 100, gui.getGuiTop() + 145, 1200);
                click(gui, 100, 178);
                next();
                break;
            case 26:
                if (menu.view().radius != 32 || menu.view().routes.size() != 6 || menu.view().couriers.size() != 1) {
                    reopenedObservedAt = -1;
                    return;
                }
                if (CONTINUATION) require(menu.view().maxRoutes == 8 && menu.view().maxBees == 2,
                        "reopened overview capacity must be 8 routes and 2 couriers");
                if (!captureRenderedReopenedOverview(client, gui, menu)) return;
                verifySlots(client, menu, ContainerColonyController.OVERVIEW, compact);
                require(loggedToastPolicy, "fixture controller toast policy was not applied");
                action("upgrade_reopen", "13-reopened-overview.png; later rendered summary: radius=32, routes=6/8, couriers=1/2; fixture-only toast queue cleared");
                if (ZH) {
                    client.player.closeScreen();
                    next();
                } else pass(client);
                break;
            default: break;
        }
    }

    private static void tabFocusScope(Minecraft client) throws Exception {
        require(client.getIntegratedServer() != null && WORLD.equals(client.getIntegratedServer().getFolderName()),
                "tab focus witness must use the private fixture world");
        EntityPlayer player = client.player;
        require(player != null, "lost local player during tab focus witness");
        if (step == 5) {
            if (!tabFocusAwait(server(client, () -> {
                EntityPlayer actor = serverPlayer(client);
                return actor.openContainer == actor.inventoryContainer;
            }), "server did not close the Controller menu")) return;
            require(client.currentScreen == null && player.openContainer == player.inventoryContainer,
                    "client did not stay closed");
            action("tab_focus_inventory_close", "key=RIGHT; inventory_rebind=E->RIGHT; focus=0->1; screen_closed=true; client_menu=player; server_menu=player");
            pass(client);
            return;
        }
        if (!tabFocusAwait(client.currentScreen instanceof GuiColonyController && frames >= 2,
                "Controller did not open and render")) return;
        GuiColonyController gui = (GuiColonyController) client.currentScreen;
        ContainerColonyController menu = (ContainerColonyController) gui.inventorySlots;
        require(player.openContainer == menu, "unexpected local Controller window");
        // Observe the actual renderer's focus field. Never set focus or a page through reflection.
        Field focus = GuiColonyController.class.getDeclaredField("focus");
        focus.setAccessible(true);
        KeyBinding inventory = client.gameSettings.keyBindInventory;
        require(inventory.getKeyCode() == Keyboard.KEY_E && inventory.getKeyModifier() == KeyModifier.NONE,
                "expected the fresh profile's unmodified Inventory binding (E)");
        if (step == 3) {
            tabFocusWindow = menu.windowId;
            require(menu.tab() == 0 && focus.getInt(gui) == -1 && tabFocusServerPage(client) == 0,
                    "expected fresh Overview on both ends without focus");
            StringBuilder path = new StringBuilder();
            for (int i = 0; i < 4; ++i) {
                gui.keyTyped(i == 0 ? '\t' : '\0', i == 0 ? Keyboard.KEY_TAB : Keyboard.KEY_RIGHT);
                int actual = focus.getInt(gui);
                require(actual == i && menu.tab() == 0 && gui == client.currentScreen,
                        "key " + i + ": expected tab focus " + i + " and open Overview, got focus " + actual + ", page " + menu.tab());
                if (i != 0) path.append(',');
                path.append(actual);
            }
            int serverPage = tabFocusServerPage(client);
            require(serverPage == 0, "navigation changed the server page before Enter: " + serverPage);
            action("tab_focus_navigation", "keys=TAB,RIGHT,RIGHT,RIGHT; focus=" + path + "; client_page=" + menu.tab() + "; server_page=" + serverPage);
            gui.keyTyped('\r', Keyboard.KEY_RETURN);
            require(gui == client.currentScreen && player.openContainer == menu && menu.tab() == 3,
                    "Enter did not select Upgrades in the same client window");
        } else if (step == 4) {
            int serverPage = tabFocusServerPage(client);
            if (!tabFocusAwait(serverPage == 3, "Enter did not select Upgrades on the server: " + serverPage)) return;
            require(menu.windowId == tabFocusWindow && menu.tab() == 3 && focus.getInt(gui) == 3,
                    "lost selected Upgrades or focused tab in the client window");
            action("tab_focus_enter", "key=ENTER; focus=3; client_page=3; server_page=3; same_window=true");
            gui.keyTyped('\t', Keyboard.KEY_TAB);
            require(focus.getInt(gui) == 0 && menu.tab() == 3, "Tab did not wrap to Overview focus without selecting it");
            inventory.setKeyModifierAndCode(KeyModifier.NONE, Keyboard.KEY_RIGHT);
            KeyBinding.resetKeyBindingArrayAndHash();
            try {
                require(inventory.isActiveAndMatches(Keyboard.KEY_RIGHT), "failed to rebind Inventory in the active GUI");
                gui.keyTyped('\0', Keyboard.KEY_RIGHT);
                require(focus.getInt(gui) == 1 && client.currentScreen == null && player.openContainer == player.inventoryContainer,
                        "rebound Right must move focus and still close the native client menu");
            } finally {
                inventory.setKeyModifierAndCode(KeyModifier.NONE, Keyboard.KEY_E);
                KeyBinding.resetKeyBindingArrayAndHash();
            }
        } else {
            throw new IllegalStateException("unexpected tab focus step " + step);
        }
        startTabFocusWait();
        next();
    }

    private static int tabFocusServerPage(Minecraft client) throws Exception {
        return server(client, () -> {
            EntityPlayer actor = serverPlayer(client);
            Container open = actor.openContainer;
            require(open instanceof ContainerColonyController && open.windowId == tabFocusWindow && open.canInteractWith(actor),
                    "server did not have the matching live Controller window " + tabFocusWindow);
            return ((ContainerColonyController) open).tab();
        });
    }

    private static void startTabFocusWait() { tabFocusDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); }

    private static boolean tabFocusAwait(boolean ready, String detail) {
        require(ready || System.nanoTime() - tabFocusDeadline < 0, detail);
        return ready;
    }

    private static void offhandScope(Minecraft client, GuiColonyController gui, ContainerColonyController menu,
                                     int compact) throws Exception {
        int overview = ContainerColonyController.OVERVIEW, upgrades = ContainerColonyController.UPGRADES;
        switch (step) {
            case 3:
                if (!offhandState(client, menu, overview, true, 16)) return;
                verifySlots(client, menu, overview, compact);
                queueOffhandKey();
                next();
                break;
            case 4:
                if (!offhandControlSettled(client)) return;
                require(offhandState(client, menu, overview, true, 16), "Overview changed the offhand or hidden slot");
                action("offhand_hidden_refused", "Overview had no native hovered slot; same tagged stack in offhand, slot empty, radius=16 on client/server");
                click(gui, 211, 35);
                next();
                break;
            case 5:
                if (!offhandState(client, menu, upgrades, true, 16)) return;
                verifySlots(client, menu, upgrades, compact);
                queueOffhandKey();
                next();
                break;
            case 6:
                if (!offhandAwait(!offhandKeyPending && offhandState(client, menu, upgrades, false, 32),
                        "Swap Hands did not install the radius upgrade on both sides")) return;
                action("offhand_install", "native hover + configured Swap Hands; tagged radius upgrade installed; offhand/cursor empty; radius=32 on client/server");
                server(client, () -> {
                    Endpoint source = new Endpoint(position.east(20), EnumFacing.UP);
                    Endpoint destination = new Endpoint(position.east(21), EnumFacing.UP);
                    require(tile(client).addRoute(new CourierRoute(FIRST, Resource.ITEM, source, destination,
                            false, 0, Execution.INSTANT, Filter.NONE)), "could not seed an out-of-base-range route");
                    require(tile(client).requiredUpgrades(TileColonyController.RADIUS_SLOT) == 1, "missing server radius lock");
                    return null;
                });
                next();
                break;
            case 7:
                if (menu.view().requiredUpgrades(TileColonyController.RADIUS_SLOT) != 1) return;
                queueOffhandKey();
                next();
                break;
            case 8:
                if (!offhandControlSettled(client)) return;
                require(offhandState(client, menu, upgrades, false, 32), "Swap Hands bypassed the radius tier lock");
                action("offhand_locked_refused", "radius slot hovered; route still needs the tier; offhand/cursor empty; tagged upgrade still installed and radius=32");
                server(client, () -> {
                    require(tile(client).routes().containsKey(FIRST) && tile(client).removeRoute(FIRST), "lost the lock fixture route");
                    return null;
                });
                next();
                break;
            case 9:
                if (menu.view().requiredUpgrades(TileColonyController.RADIUS_SLOT) != 0) return;
                queueOffhandKey();
                next();
                break;
            case 10:
                if (!offhandAwait(!offhandKeyPending && offhandState(client, menu, upgrades, true, 16),
                        "Swap Hands did not return the unlocked upgrade to the offhand on both sides")) return;
                action("offhand_recover", "native hover + configured Swap Hands; same tagged upgrade back in offhand; slot/cursor empty; radius=16 on client/server");
                pass(client);
                break;
            default: throw new IllegalStateException("unexpected offhand step " + step);
        }
    }

    private static void seedOverflow(EntityPlayerMP player, BlockPos pos, int windowId) {
        Container open = player.openContainer;
        require(open instanceof ContainerColonyController && open.windowId == windowId && open.canInteractWith(player)
                        && ((ContainerColonyController) open).tab() == ContainerColonyController.OVERVIEW
                        && player.getHeldItemMainhand().isEmpty() && player.inventory.getItemStack().isEmpty(),
                "cannot seed overflow until the corresponding real server window is open: " + overflowWindowState(player));
        overflowPlayer = player;
        overflowWorld = player.getServerWorld();
        TileColonyController controller = (TileColonyController) overflowWorld.getTileEntity(pos);
        ItemStack oversized = overflowStack(7, "offered");
        require(!player.capabilities.isCreativeMode && oversized.getMaxStackSize() == 4, "expected survival and a deliberately oversized stack");
        for (int i = 0; i < player.inventory.mainInventory.size(); ++i) {
            player.inventory.mainInventory.set(i, new ItemStack(Items.STICK, 64));
        }
        player.setHeldItem(EnumHand.OFF_HAND, oversized);
        controller.upgrades().setStackInSlot(0, overflowStack(2, "displaced"));
        require(controller.addRoute(new CourierRoute(FIRST, Resource.ITEM,
                new Endpoint(pos.east(20), EnumFacing.UP), new Endpoint(pos.east(21), EnumFacing.UP),
                false, 0, Execution.INSTANT, Filter.NONE)), "could not install the overflow guard route");
        require(controller.requiredUpgrades(0) == 1 && controller.upgrades().extractItem(0, 2, true).getCount() == 1,
                "fixture must allow one extraction but lock full replacement");
        player.inventory.markDirty();
        open.detectAndSendChanges(); // Actual Controller window: seeds the upgrade slot and every displayed player slot.
        // Initial fixture sync only. Offhand is not in this window; future swap sync is exclusively production code.
        player.connection.sendPacket(new SPacketSetSlot(-2, ContainerColonyController.OFFHAND_SWAP_SLOT, oversized));
    }

    private static void startOverflowSetupWait() {
        overflowSetupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    }

    private static boolean awaitOverflowSetup(Minecraft client, boolean ready, String detail) {
        if (!ready && System.nanoTime() - overflowSetupDeadline >= 0) {
            String remote;
            try {
                remote = server(client, () -> overflowWindowState(serverPlayer(client)));
            } catch (Exception e) {
                remote = "unavailable (" + e + ")";
            }
            throw new IllegalStateException(detail + "; " + overflowClientState(client) + "; server " + remote);
        }
        return ready;
    }

    private static String overflowClientState(Minecraft client) {
        Object tile = client.world == null || position == null ? null : client.world.getTileEntity(position);
        return "client screen=" + (client.currentScreen == null ? "none" : client.currentScreen.getClass().getSimpleName())
                + " frames=" + frames + " tile=" + (tile == null ? "none" : tile.getClass().getSimpleName())
                + " " + overflowWindowState(client.player);
    }

    private static String overflowWindowState(EntityPlayer player) {
        if (player == null) return "no player";
        Container open = player.openContainer;
        String window = open == null ? "none" : open.getClass().getSimpleName() + "#" + open.windowId;
        if (open instanceof ContainerColonyController) {
            ContainerColonyController colony = (ContainerColonyController) open;
            window += " tab=" + colony.tab() + " slot0=" + overflowStackState(colony.getSlot(0).getStack());
            if (player.world.isRemote) {
                window += " viewRadius=" + colony.view().radius + " required=" + colony.view().requiredUpgrades(0);
            } else if (position != null) {
                Object tile = player.world.getTileEntity(position);
                if (tile instanceof TileColonyController) {
                    TileColonyController controller = (TileColonyController) tile;
                    window += " tileRadius=" + controller.radius() + " required=" + controller.requiredUpgrades(0);
                }
            }
        }
        return "window=" + window + " main=" + overflowStackState(player.getHeldItemMainhand())
                + " offhand=" + overflowStackState(player.getHeldItemOffhand()) + " cursor=" + overflowStackState(player.inventory.getItemStack())
                + " occupied=" + player.inventory.mainInventory.stream().filter(stack -> !stack.isEmpty()).count();
    }

    private static String overflowStackState(ItemStack stack) {
        return stack.isEmpty() ? "empty" : stack + "/" + stack.getTagCompound();
    }

    private static void offhandOverflowScope(Minecraft client, GuiColonyController gui, ContainerColonyController menu,
                                             int compact) throws Exception {
        ItemStack old = overflowStack(2, "displaced"), over = overflowStack(7, "offered");
        ItemStack four = overflowStack(4, "offered"), three = overflowStack(3, "offered");
        switch (step) {
            case 3:
                require(client.player.openContainer == menu && menu.tab() == ContainerColonyController.OVERVIEW,
                        "expected the real client Controller window in Overview: " + overflowClientState(client));
                int window = menu.windowId;
                server(client, () -> { seedOverflow(serverPlayer(client), position, window); return null; });
                FMLLog.log.info("[colony GUI overflow] seeded both stacks server-side in window {}; awaiting the client", window);
                click(gui, 211, 35);
                startOverflowSetupWait();
                next();
                break;
            case 4:
                if (!awaitOverflowSetup(client, overflowState(client, menu, old, over, 40, 1),
                        "seeded window did not synchronize the tagged offhand, slot and lock")) return;
                FMLLog.log.info("[colony GUI overflow] initial stacks and lock match both sides; {}", overflowClientState(client));
                verifySlots(client, menu, ContainerColonyController.UPGRADES, compact);
                queueOffhandKey();
                next();
                break;
            case 5:
                if (!offhandControlSettled(client)) return;
                require(overflowState(client, menu, old, over, 40, 1), "locked oversized swap mutated a slot");
                requireNoOverflow(client, 0);
                action("overflow_locked_refused", "full inventory; lock permits removing one of two but not replacing the slot; no toss");
                server(client, () -> {
                    require(tile(client).removeRoute(FIRST), "could not release the overflow guard route");
                    vetoOverflowJoin = true;
                    return null;
                });
                next();
                break;
            case 6:
                if (!overflowState(client, menu, old, over, 40, 0)) return;
                queueOffhandKey();
                next();
                break;
            case 7:
                if (!offhandControlSettled(client)) return;
                require(overflowState(client, menu, old, over, 40, 0), "EntityJoinWorldEvent veto lost the old stack or committed a slot");
                requireNoOverflow(client, 1);
                action("overflow_join_veto_refused", "one native entity join cancelled; inventory and both tagged stacks unchanged on both sides");
                server(client, () -> { vetoOverflowJoin = false; return null; });
                queueOffhandKey();
                next();
                break;
            case 8:
                if (!offhandAwait(!offhandKeyPending && overflowState(client, menu, four, three, 64, 0),
                        "oversized swap did not synchronize the slot and offhand")) return;
                witnessedOverflow = synchronizedOverflow(client, old);
                if (!offhandAwait(witnessedOverflow != null, "expected exactly one tagged entity despite reentry")) return;
                action("overflow_one_tagged_drop", "4 installed, 3 in offhand; reentry blocked; one tagged stack of 2; entity=" + witnessedOverflow);
                queueOffhandKey();
                next();
                break;
            case 9:
                if (!offhandControlSettled(client)) return;
                require(overflowState(client, menu, three, four, 48, 0), "second native click did not use the current inventory");
                require(witnessedOverflow.equals(synchronizedOverflow(client, old)), "repeat changed or duplicated the displaced entity");
                action("overflow_no_second_drop", "second key uses the current legal stacks; no predictive or second entity; same UUID=" + witnessedOverflow);
                pass(client);
                break;
            default: throw new IllegalStateException("unexpected offhand overflow step " + step);
        }
    }

    private static ItemStack overflowStack(int count, String role) {
        ItemStack stack = new ItemStack(ColonyContent.upgrade(0), count);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString(OVERFLOW_TAG, role);
        tag.setIntArray("ExactPayload", new int[] {40, 4, -2});
        stack.setTagCompound(tag);
        return stack;
    }

    private static boolean fullOverflowInventory(InventoryPlayer inventory, ItemStack hand) {
        return inventory.getItemStack().isEmpty() && ItemStack.areItemStacksEqual(inventory.getStackInSlot(40), hand)
                && inventory.mainInventory.stream().allMatch(stack -> stack.getItem() == Items.STICK && stack.getCount() == 64);
    }

    private static boolean overflowState(Minecraft client, ContainerColonyController menu, ItemStack installed,
                                         ItemStack hand, int radius, int required) throws Exception {
        return menu.upgradesVisible() && menu.view().radius == radius && menu.view().requiredUpgrades(0) == required
                && ItemStack.areItemStacksEqual(menu.getSlot(0).getStack(), installed)
                && fullOverflowInventory(client.player.inventory, hand) && server(client, () -> {
                    EntityPlayerMP actor = serverPlayer(client);
                    TileColonyController controller = tile(client);
                    return actor.openContainer instanceof ContainerColonyController && actor.openContainer.windowId == menu.windowId
                            && ((ContainerColonyController) actor.openContainer).upgradesVisible() && !actor.capabilities.isCreativeMode
                            && controller.radius() == radius && controller.requiredUpgrades(0) == required
                            && ItemStack.areItemStacksEqual(controller.upgrades().getStackInSlot(0), installed)
                            && fullOverflowInventory(actor.inventory, hand);
                });
    }

    private static List<EntityItem> overflowDrops(World world) {
        return world.getEntities(EntityItem.class, entity -> !entity.isDead && entity.getItem().hasTagCompound()
                && entity.getItem().getTagCompound().hasKey(OVERFLOW_TAG));
    }

    private static void requireNoOverflow(Minecraft client, int expectedAttempts) throws Exception {
        require(overflowDrops(client.world).isEmpty() && server(client, () -> overflowJoinAttempts == expectedAttempts
                        && overflowDrops(overflowWorld).isEmpty()), "unexpected drop or wrong number of native join attempts");
    }

    private static UUID synchronizedOverflow(Minecraft client, ItemStack expected) throws Exception {
        UUID clientDrop = oneOverflow(client.world, expected);
        UUID serverDrop = server(client, () -> overflowJoinAttempts == 2 && triedOverflowReentry ? oneOverflow(overflowWorld, expected) : null);
        return clientDrop != null && clientDrop.equals(serverDrop) ? clientDrop : null;
    }

    private static UUID oneOverflow(World world, ItemStack expected) {
        List<EntityItem> drops = overflowDrops(world);
        return drops.size() == 1 && ItemStack.areItemStacksEqual(drops.get(0).getItem(), expected) ? drops.get(0).getUniqueID() : null;
    }

    private static ItemStack offhandRadiusStack() {
        ItemStack stack = new ItemStack(ColonyContent.upgrade(TileColonyController.RADIUS_SLOT));
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("OffhandProbe", "same-radius-upgrade");
        stack.setTagCompound(tag);
        return stack;
    }

    private static boolean offhandState(Minecraft client, ContainerColonyController menu,
                                        int tab, boolean inHand, int radius) throws Exception {
        ItemStack expected = offhandRadiusStack();
        return menu.tab() == tab && menu.view().radius == radius && client.player.inventory.getItemStack().isEmpty()
                && ItemStack.areItemStacksEqual(client.player.getHeldItemOffhand(), inHand ? expected : ItemStack.EMPTY)
                && ItemStack.areItemStacksEqual(menu.getSlot(0).getStack(), inHand ? ItemStack.EMPTY : expected)
                && server(client, () -> {
                    EntityPlayerMP actor = serverPlayer(client);
                    return actor.openContainer instanceof ContainerColonyController && actor.openContainer.windowId == menu.windowId
                            && ((ContainerColonyController) actor.openContainer).tab() == tab && tile(client).radius() == radius
                            && actor.inventory.getItemStack().isEmpty()
                            && ItemStack.areItemStacksEqual(actor.getHeldItemOffhand(), inHand ? expected : ItemStack.EMPTY)
                            && ItemStack.areItemStacksEqual(tile(client).upgrades().getStackInSlot(0), inHand ? ItemStack.EMPTY : expected);
                });
    }

    private static void queueOffhandKey() {
        offhandKeyPending = true;
        offhandDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    }

    private static boolean offhandAwait(boolean ready, String message) {
        require(ready || System.nanoTime() - offhandDeadline < 0, message);
        return ready;
    }

    private static boolean offhandControlSettled(Minecraft client) throws Exception {
        return offhandAwait(!offhandKeyPending && server(client, () -> serverPlayer(client).world.getTotalWorldTime()) >= offhandSettlesAt,
                "offhand control did not get a render and six server ticks");
    }

    private static void pass(Minecraft client) {
        String prefix = "PASS: Forge " + FORGE + "; FFD " + FFD + "; " + client.displayWidth + "x" + client.displayHeight
                + "; lang=" + LANGUAGE + ";";
        if (TAB_FOCUS) {
            finish(client, prefix + TAB_FOCUS_VERDICT);
            return;
        }
        if (OFFHAND_OVERFLOW) {
            finish(client, prefix + OVERFLOW_VERDICT);
            return;
        }
        if (OFFHAND_ONLY) {
            finish(client, prefix + OFFHAND_VERDICT);
            return;
        }
        if (CONTINUATION) {
            finish(client, prefix + CONTINUATION_VERDICT);
            return;
        }
        if (REOPENED_ONLY) {
            finish(client, prefix + " 13 only; seeded post-route state; upgrade synchronized; controller reopened and rendered");
            return;
        }
        finish(client, prefix + " four pages and palette; modal clicks, clipping, drag and stable UUID; route toggle/priority/delete/cancel; "
                + "courier scheduling and preferred route; 39 slot coordinates and upgrade synchronization; server endpoint edit and reopening"
                + "; translated Dipper chat for source selection, rejection and queueing"
                + "; 04 fresh-frame pixel gate passed; fixture-only controller toast queue cleared"
                + (ZH ? "; localized controller spans and three real chooser buttons (native span and per-glyph ink)" : ""));
    }

    private static UUID verifyEndpointEdit(Minecraft client) {
        EntityPlayerMP player = serverPlayer(client);
        WorldServer world = player.getServerWorld();
        ItemStack dipper = player.getHeldItemOffhand();
        require(DipperLogistics.hasSelection(dipper), "source edit did not configure the offhand Honey Dipper");
        NBTTagCompound selection = dipper.getTagCompound().getCompoundTag("DipperLogistics");
        require(selection.hasUniqueId("EditRoute") && selection.getBoolean("EditSource"), "expected a source endpoint edit");
        TileColonyController colony = tile(client);
        CourierRoute route = colony.routes().get(selection.getUniqueId("EditRoute"));
        require(route != null, "source edit selected a missing route");
        if (CONTINUATION) require(FIRST.equals(route.id), "source edit should select the first remaining route");

        // The existing destination exposes the right capability, but assigning it as source must be rejected.
        EnumActionResult rejected = HoneyPotContent.DIPPER.onItemUseFirst(player, world, route.destination.pos,
                route.destination.side, .5F, .5F, .5F, EnumHand.OFF_HAND);
        require(rejected == EnumActionResult.FAIL && DipperLogistics.hasSelection(dipper) && !colony.isPending(route.id),
                "rejected endpoint consumed the edit or queued a change");

        BlockPos replacement = position.north(3);
        world.setBlockState(replacement, Blocks.CHEST.getDefaultState());
        EnumActionResult queued = HoneyPotContent.DIPPER.onItemUseFirst(player, world, replacement,
                EnumFacing.UP, .5F, .5F, .5F, EnumHand.OFF_HAND);
        require(queued == EnumActionResult.SUCCESS && !DipperLogistics.hasSelection(dipper) && colony.isPending(route.id),
                "valid endpoint did not queue the change and consume the edit");
        return route.id;
    }

    private static void verifyEditMessage(int index, String suffix) {
        String key = DIPPER_KEYS + suffix;
        ITextComponent received = editFeedback.get(index);
        require(received instanceof TextComponentTranslation, "expected translatable system chat for " + key + ": " + received);
        TextComponentTranslation translation = (TextComponentTranslation) received;
        require(key.equals(translation.getKey()) && translation.getFormatArgs().length == 0,
                "unexpected key or arguments for " + key + ": " + translation);
        String expected = locale(key);
        require(!expected.equals(key) && expected.equals(translation.getUnformattedText()),
                "wrong localized system chat for " + key + ": " + translation.getUnformattedText());
    }

    private static void verifyChooser(Minecraft client) throws IOException {
        BufferedImage image = ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
        // Keep the very frame under test even on failure; the runner publishes it with the failed verdict.
        saveCapture(client, "14-route-type-chooser", image);
        require(chooser.width * 2 == client.displayWidth && chooser.height * 2 == client.displayHeight,
                "unexpected chooser GUI scale");
        require(chooserButtons.size() == 3, "expected three visible route-type buttons");
        int left = (chooser.width - 220) / 2, top = (chooser.height - 130) / 2;
        int buttonWidth = 196, ink = 0x555555; // The hover sprite changes, not the text color or position.
        String[] types = {"item", "fluid", "energy"};
        visibleLabel(client, image, left + 12, top + 12, buttonWidth, ink,
                locale("items.resourcefulbees.honey_dipper.select_route_type"));
        for (int i = 0; i < types.length; i++) {
            GuiButton button = chooserButtons.get(i);
            int x = left + 12, y = top + 26 + 25 * i;
            String text = locale(GUI_KEYS + "resource." + types[i]);
            require(button.id == i && button.visible && button.enabled && text.equals(button.displayString),
                    "unexpected type button " + i + ": " + button.displayString);
            require(button.mousePressed(client, x, y) && button.mousePressed(client, x + buttonWidth - 1, y + 19)
                    && !button.mousePressed(client, x - 1, y) && !button.mousePressed(client, x + buttonWidth, y)
                    && !button.mousePressed(client, x, y - 1) && !button.mousePressed(client, x, y + 20), "chooser hitbox " + i);
            int textY = y + 6;
            visibleLabel(client, image, x, textY, buttonWidth, ink, text);
            int glyphX = x + (buttonWidth + 1) / 2 - (client.fontRenderer.getStringWidth(text) + 1) / 2;
            for (char glyph : text.toCharArray()) {
                int advance = client.fontRenderer.getCharWidth(glyph);
                require(advance > 0 && (Character.isSpaceChar(glyph) || textSpan(image, glyphX, textY, advance, ink) > 0),
                        "missing chooser glyph " + glyph + " at " + glyphX + "," + textY + " in " + text);
                glyphX += advance;
            }
        }
    }

    private static String locale(String key, Object... args) {
        String text = I18n.format(key, args);
        require(!ZH || text.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN),
                "expected Simplified Chinese for " + key + ": " + text);
        return text;
    }

    private static void visibleLabel(Minecraft client, BufferedImage image, int x, int y, int width, int color, String text) {
        int expected = client.fontRenderer.getStringWidth(text);
        require(expected > 0 && expected <= width, "label does not fit " + width + " logical px: " + text);
        int span = textSpan(image, x, y, width, color);
        require(span > 0 && Math.abs(span - expected) <= 3,
                "unexpected label footprint at " + x + "," + y + " for " + text + ": " + span + " vs " + expected);
    }

    private static void seed(Minecraft client) {
        TileColonyController tile = tile(client);
        WorldServer world = (WorldServer) tile.getWorld();
        tile.upgrades().insertItem(TileColonyController.ROUTES_SLOT, new ItemStack(ColonyContent.upgrade(TileColonyController.ROUTES_SLOT), 2), false);
        Endpoint source = new Endpoint(position.east(3), EnumFacing.UP), destination = new Endpoint(position.east(5), EnumFacing.UP);
        world.setBlockState(source.pos, Blocks.CHEST.getDefaultState());
        world.setBlockState(destination.pos, Blocks.CHEST.getDefaultState());
        for (int n = 1; n <= 7; ++n) {
            require(tile.addRoute(new CourierRoute(new UUID(0xC0L, n), Resource.ITEM, source, destination,
                    n != 2, 5, n == 3 ? Execution.INSTANT : Execution.COURIER, Filter.NONE)), "route fixture " + n);
        }
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id("courier_bee"), world);
        require(bee != null, "missing Courier Bee");
        bee.setUniqueId(BEE);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        bee.setPosition(position.getX() + 1.5, position.getY() + 3.5, position.getZ() + 0.5);
        require(world.spawnEntity(bee) && tile.couriers().recruitOrTransfer(bee), "could not recruit fixture courier");
    }

    // Reconstruct the post-10 world for a supplemental 13; this does not retest the skipped route/courier inputs.
    private static void seedReopenedState(Minecraft client) {
        seed(client);
        TileColonyController controller = tile(client);
        CourierRoute first = controller.routes().get(FIRST), disabled = controller.routes().get(DISABLED);
        require(first != null && disabled != null
                && controller.updateRoute(first.withSettings(first.resource, first.enabled, 6, first.execution, first.filter))
                && controller.removeRoute(DISABLED) && controller.addRoute(disabled)
                && controller.removeRoute(A) && controller.couriers().setScheduling(BEE, true, B),
                "could not restore the post-route Controller fixture");
    }

    private static TileColonyController tile(Minecraft client) { return (TileColonyController) serverPlayer(client).world.getTileEntity(position); }
    private static EntityPlayerMP serverPlayer(Minecraft client) { return client.getIntegratedServer().getPlayerList().getPlayers().get(0); }
    private static <T> T server(Minecraft client, Callable<T> call) throws Exception {
        FutureTask<T> task = new FutureTask<>(call);
        client.getIntegratedServer().addScheduledTask(task);
        return task.get(4, TimeUnit.SECONDS);
    }

    private static void verifySlots(Minecraft client, ContainerColonyController menu, int tab, int compact) throws Exception {
        boolean enabled = tab == ContainerColonyController.UPGRADES;
        require(menu.tab() == tab && menu.inventorySlots.size() == 39, "client tab/slot count");
        require(server(client, () -> serverPlayer(client).openContainer instanceof ContainerColonyController
                && ((ContainerColonyController) serverPlayer(client).openContainer).tab() == tab
                && serverPlayer(client).openContainer.inventorySlots.stream().allMatch(slot -> slot.isEnabled() == enabled)), "server tab/slot gate");
        for (int i = 0; i < menu.inventorySlots.size(); ++i) {
            Slot slot = menu.getSlot(i);
            int k = i - 3;
            int x = i < 3 ? 62 + 57 * i : 47 + 18 * (k % 9);
            int y = i < 3 ? 183 : k < 27 ? 216 + 18 * (k / 9) : 274;
            require(slot.isEnabled() == enabled && slot.xPos == x && slot.yPos == y + compact, "client slot " + i);
        }
    }

    private static void click(GuiColonyController gui, int x, int y) throws IOException { click(gui, x, y, 0); }

    private static void click(GuiColonyController gui, int x, int y, int button) throws IOException {
        gui.mouseClicked(gui.getGuiLeft() + x, gui.getGuiTop() + y, button);
        gui.mouseReleased(gui.getGuiLeft() + x, gui.getGuiTop() + y, button);
    }

    private static void drag(GuiColonyController gui, int x, int y, int endX, int endY) throws IOException {
        int left = gui.getGuiLeft(), top = gui.getGuiTop();
        gui.mouseClicked(left + x, top + y, 0);
        gui.mouseClickMove(left + endX, top + endY, 0, 20L);
        gui.mouseReleased(left + endX, top + endY, 0);
    }

    private static boolean wheel(GuiColonyController gui, int x, int y, int delta) {
        return gui.scrollAt(gui.getGuiLeft() + x, gui.getGuiTop() + y, delta);
    }

    private static void scroll(GuiColonyController gui, int x, int y) {
        require(wheel(gui, x, y, -1200), "scroll not handled");
    }

    private static BufferedImage capture(Minecraft client, String name) throws IOException {
        ScreenShotHelper.saveScreenshot(client.mcDataDir, name + ".png", client.displayWidth, client.displayHeight, client.getFramebuffer());
        return ImageIO.read(new File(client.mcDataDir, "screenshots/" + name + ".png"));
    }

    private static BufferedImage frame(Minecraft client) {
        return ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
    }

    private static void saveCapture(Minecraft client, String name, BufferedImage image) throws IOException {
        File file = new File(client.mcDataDir, "screenshots/" + name + ".png");
        Files.createDirectories(file.getParentFile().toPath());
        require(ImageIO.write(image, "PNG", file), "could not save frame " + name);
    }

    private static boolean captureRenderedAutomaticCourier(Minecraft client, GuiColonyController gui, String name) throws IOException {
        // Client ticks run before render. On first seeing the synced snapshot, wait for a NEW complete render.
        if (autoObservedAt < 0) {
            autoObservedAt = frames;
            return false;
        }
        if (frames <= autoObservedAt) return false;
        autoObservedAt = frames; // Do not read the same framebuffer twice while waiting.
        BufferedImage image = ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
        // Fixture-owned coordinates: populated selector, mode button and the detail text spans. Merely
        // observing the menu snapshot, HUD colors, or the old "Select a courier" row does not pass.
        String courier = ZH ? locale(GUI_KEYS + "courier.name", name) : "Courier: " + name;
        String automatic = ZH ? locale(GUI_KEYS + "courier.scheduling", locale(GUI_KEYS + "courier.automatic")) : "Scheduling: Automatic";
        if (!buttonFill(image, gui, 18, 65) || !buttonFill(image, gui, 220, 65)
                || !buttonFill(image, gui, 18, 172) || !buttonFill(image, gui, 220, 172)
                || !controllerTextSpan(image, gui, 96, client.fontRenderer.getStringWidth(courier))
                || !controllerTextSpan(image, gui, 156, client.fontRenderer.getStringWidth(automatic))) return false;
        if (ZH) visibleLabel(client, image, gui.getGuiLeft() + 16, gui.getGuiTop() + 144, 214, 0x555555,
                locale(GUI_KEYS + "courier.cargo", locale("gui.resourcefulbees.fluids.empty")));
        if (!CONTINUATION) saveCapture(client, "04-courier-automatic", image);
        FMLLog.log.info("[colony GUI] automatic courier rendered populated selector and details; recorded={}", !CONTINUATION);
        return true;
    }

    private static boolean captureRenderedReopenedOverview(Minecraft client, GuiColonyController gui,
                                                            ContainerColonyController menu) throws IOException {
        // Two renders since the use request may both be world renders (the full r6 13). First observe
        // the reopened snapshot, then wait for a later complete frame and check GUI ink before saving.
        if (reopenedObservedAt < 0) {
            reopenedObservedAt = frames;
            return false;
        }
        if (frames <= reopenedObservedAt) return false;
        reopenedObservedAt = frames;
        BufferedImage image = ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
        String radius = locale(GUI_KEYS + "operating_radius", menu.view().radius);
        String routes = locale(GUI_KEYS + "route.count", menu.view().routes.size(), menu.view().maxRoutes);
        String registered = locale(GUI_KEYS + "courier.registered_count", menu.view().couriers.size(), menu.view().maxBees);
        if (rgb(image, gui, 4, 4) != 0x20242c
                || !controllerTextSpan(image, gui, 50, client.fontRenderer.getStringWidth(radius))
                || !controllerTextSpan(image, gui, 62, client.fontRenderer.getStringWidth(routes))
                || !controllerTextSpan(image, gui, 74, client.fontRenderer.getStringWidth(registered))) return false;
        saveCapture(client, "13-reopened-overview", image);
        FMLLog.log.info("[colony GUI] 13 captured after the reopened overview rendered its synchronized summary");
        return true;
    }

    private static boolean buttonFill(BufferedImage image, GuiColonyController gui, int x, int y) {
        int rgb = rgb(image, gui, x, y);
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return Math.min(r, Math.min(g, b)) >= 128 && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) <= 20;
    }

    private static boolean controllerTextSpan(BufferedImage image, GuiColonyController gui, int y, int expectedWidth) {
        int span = textSpan(image, gui.getGuiLeft() + 16, gui.getGuiTop() + y, 224, 0x555555);
        // getStringWidth includes spacing that the last visible glyph need not paint.
        return span > 0 && Math.abs(span - expectedWidth) <= 3;
    }

    private static int textSpan(BufferedImage image, int x, int y, int width, int color) {
        int left = x + width, right = x - 1;
        // At GUI scale 2 a Unicode atlas texel can be a single framebuffer pixel.
        // Reading only even/even pixels erases the entire glyph for U+91CF (量).
        for (int row = y * 2; row < (y + 9) * 2; row++) {
            for (int col = x * 2; col < (x + width) * 2; col++) {
                if ((image.getRGB(col, row) & 0xFFFFFF) != color) continue;
                left = Math.min(left, col / 2);
                right = Math.max(right, col / 2);
            }
        }
        return right < left ? 0 : right - left + 1;
    }

    private static int rgb(BufferedImage image, GuiColonyController gui, int x, int y) {
        return image.getRGB((gui.getGuiLeft() + x) * 2, (gui.getGuiTop() + y) * 2) & 0xFFFFFF;
    }

    private static void pixel(BufferedImage image, GuiColonyController gui, int x, int y, int expectedRgb) {
        int rgb = rgb(image, gui, x, y);
        require(rgb == expectedRgb, "pixel (" + x + ", " + y + ") was 0x" + Integer.toHexString(rgb));
    }

    // For continuation checkpoints, wait for a completed render AFTER noticing the awaited packet.
    private static boolean synchronizedFrame(boolean ready) {
        if (!CONTINUATION) return ready;
        if (!ready || synchronizedFrame < 0) {
            synchronizedFrame = ready ? frames : -1;
            return false;
        }
        return frames > synchronizedFrame;
    }

    private static void action(String id, String observation) {
        if (!(CONTINUATION || OFFHAND_SCOPE || TAB_FOCUS)) return;
        String row = step + "\t" + id + "\t" + observation;
        actions.append(row).append('\n');
        FMLLog.log.info("[colony GUI action] {}", row);
    }

    private static void next() { enterStep(step + 1); }

    private static void enterStep(int next) {
        step = next;
        frames = 0;
        synchronizedFrame = -1;
        FMLLog.log.info("[colony GUI] step {}", step);
    }

    private static void require(boolean condition, String detail) { if (!condition) throw new IllegalStateException(detail); }

    private static void finish(Minecraft client, String result) {
        finished = true;
        FMLLog.log.info("[colony GUI] {}", result);
        try {
            if (CONTINUATION || OFFHAND_SCOPE || TAB_FOCUS) Files.write(new File(client.mcDataDir, "colony-gui-actions.tsv").toPath(),
                    actions.toString().getBytes(StandardCharsets.UTF_8));
            Files.write(new File(client.mcDataDir, "colony-gui-result.txt").toPath(), (result + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            FMLLog.log.error("[colony GUI] writing result", e);
        }
        client.shutdown();
    }
}
