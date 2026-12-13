package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.DipperLogistics;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.network.PortGui;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import local.rb112.dipper.DipperRouteProbe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Stock-only scope: GUI arm, two native block uses, and a real courier delivery between them. */
@Mod.EventBusSubscriber(modid = DipperRouteProbe.ID, value = Side.CLIENT)
public final class DipperPendingRetryProbe {
    private static final boolean ENABLED = Boolean.getBoolean("rb.dipper.pending-retry");
    private static final String WORLD = "rb112-dipper-pending-retry";
    private static final String SCHEMA = "rb-dipper-pending-retry-actions-v1";
    private static final String MARKER = ".rb-dipper-pending-retry-fixture";
    private static final String TOOL_ID = "RbDipperProbeRun";
    private static final String RUN = System.getProperty("rb.dipper.pending.run", "");
    private static final String CHAT_PREFIX = "items.resourcefulbees.honey_dipper.";
    private static final String[] CHAT = {"edit_source_selected", "edit_endpoint_rejected", "edit_endpoint_queued"};
    private static final UUID ROUTE = UUID.fromString("00000000-0000-00d1-0000-000000000001");
    private static final int DOSE = 13;
    private static final BlockPos HOME = new BlockPos(8, 100, 8), STAND = HOME.north(4).west(2);
    private static final Endpoint SOURCE = new Endpoint(HOME.east(4).south(4), EnumFacing.WEST);
    private static final Endpoint OLD = new Endpoint(HOME.east(14).south(4), EnumFacing.WEST);
    private static final Endpoint FIRST = new Endpoint(HOME.east(14).north(4), EnumFacing.WEST);
    private static final Endpoint RETRY = new Endpoint(HOME.north(4), EnumFacing.WEST);
    private static final CourierRoute ORIGINAL = new CourierRoute(ROUTE, Resource.ITEM, SOURCE, OLD, true, 0,
            CourierRoute.Execution.COURIER, CourierRoute.Filter.NONE);
    private static final CourierRoute FIRST_ROUTE = ORIGINAL.withEndpoints(SOURCE, FIRST);
    private static final CourierRoute FINAL_ROUTE = ORIGINAL.withEndpoints(RETRY, FIRST);

    private static final List<String> chat = new ArrayList<>();
    private static final StringBuilder trace = new StringBuilder();
    private static boolean finished, owned;
    private static int step;
    private static long started, stageBegan;
    private static GuiColonyController renderedPending;
    private static NBTTagCompound selection;
    private static long retrySentTick, appliedTick = -1;
    private static volatile WorldServer fixtureWorld;
    private static volatile Throwable pickupFailure;
    // These values and the live bee are accessed only on the server thread.
    private static EntityResourcefulBee worker;
    private static long queuedRevision = -1;

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!ENABLED || finished || step != 4 || !(event.getGui() instanceof GuiColonyController)) return;
        GuiColonyController screen = (GuiColonyController) event.getGui();
        ContainerColonyController menu = (ContainerColonyController) screen.inventorySlots;
        if (menu.tab() == ContainerColonyController.ROUTES && viewShowsPending(menu)) renderedPending = screen;
    }

    @SubscribeEvent public static void chat(ClientChatReceivedEvent event) {
        if (!ENABLED || finished || !(event.getMessage() instanceof TextComponentTranslation)) return;
        TextComponentTranslation message = (TextComponentTranslation) event.getMessage();
        if (!message.getKey().startsWith(CHAT_PREFIX)) return;
        String key = message.getKey();
        String localized = I18n.format(key);
        chat.add(event.getType() == ChatType.SYSTEM && message.getFormatArgs().length == 0
                && !key.equals(localized) && localized.equals(message.getUnformattedText())
                ? key.substring(CHAT_PREFIX.length()) : "unexpected_chat:" + key);
    }

    // End of the actual server tick that extracted cargo. Gate the receiver before the bee can arrive.
    @SubscribeEvent public static void capturePickup(TickEvent.WorldTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || event.world != fixtureWorld
                || queuedRevision >= 0 || pickupFailure != null) return;
        WorldServer world = (WorldServer) event.world;
        try {
            require(worker.isEntityAlive(), "courier vanished before pickup");
            if (!worker.courier().trip().hasCargo()) return;
            TileColonyController colony = colony(world);
            require(ROUTE.equals(colony.couriers().assignment(worker.getUniqueID()))
                    && ROUTE.equals(worker.courier().trip().routeId()) && cargo() == DOSE
                    && countIron(chest(world, SOURCE)) == 0 && countIron(chest(world, OLD)) == 0,
                    "pending seed did not follow a real source extraction");
            require(CourierTransfer.hasPort(world, FIRST, Resource.ITEM),
                    "first replacement is not available");
            fillOldReceiver(world, true);
            require(colony.queueEndpoint(ROUTE, FIRST, false), "could not queue the fixture's first destination edit");
            queuedRevision = colony.routeRevision();
        } catch (Throwable failure) { pickupFailure = failure; }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!owned) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                checkProfile(mc);
                owned = true;
                started = stageBegan = System.nanoTime();
                ModContainer ffd = Loader.instance().getIndexedModList().get(ResourcefulBees.FFD_MOD_ID);
                require(ffd != null && "1.7.1".equals(ffd.getVersion()), "wrong loaded FFD version");
                require("en_us".equals(mc.gameSettings.language) && mc.gameSettings.guiScale == 2, "wrong probe language or GUI scale");
                trace.append(SCHEMA).append('\t').append(RUN).append('\t').append(ROUTE).append('\n');
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.CREATIVE, false, false,
                        WorldType.FLAT).enableCommands());
                next();
                return;
            }
            require(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(205), "overall client deadline");
            long budget = step == 1 ? 110 : step == 2 || step == 6 ? 45 : 22;
            require(System.nanoTime() - stageBegan < TimeUnit.SECONDS.toNanos(budget), "waiting for stage " + step + "; feedback=" + chat);
            if (pickupFailure != null) throw new IllegalStateException("first pickup failed", pickupFailure);
            for (int i = 0; i < chat.size(); i++)
                require(i < CHAT.length && CHAT[i].equals(chat.get(i)), "wrong Dipper feedback: " + chat);

            if (step == 1) {
                if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.player.ticksExisted <= 35) return;
                server(mc, () -> { seed(serverPlayer(mc)); return true; });
                next();
            } else if (step == 2) {
                if (!server(mc, () -> {
                    if (queuedRevision < 0) return false;
                    EntityPlayerMP player = serverPlayer(mc);
                    checkHeldPending(player);
                    player.openGui(ResourcefulBees.MOD_ID, PortGui.COLONY, fixtureWorld, HOME.getX(), HOME.getY(), HOME.getZ());
                    return true;
                })) return;
                next();
            } else if (step == 3) {
                if (!(mc.currentScreen instanceof GuiColonyController)) return;
                GuiColonyController gui = (GuiColonyController) mc.currentScreen;
                if (!viewShowsPending((ContainerColonyController) gui.inventorySlots)) return;
                click(gui, 99, 35); // real Routes tab hitbox
                next();
            } else if (step == 4) {
                if (renderedPending == null || mc.currentScreen != renderedPending) return;
                require(mc.displayWidth == 1024 && mc.displayHeight == 768 && renderedPending.height == 384, "expected full window and scale 2");
                require(viewShowsPending((ContainerColonyController) renderedPending.inventorySlots)
                        && ((ContainerColonyController) renderedPending.inventorySlots).tab() == ContainerColonyController.ROUTES,
                        "rendered pending view changed");
                Sample drawn = server(mc, () -> {
                    EntityPlayerMP player = serverPlayer(mc);
                    checkHeldPending(player);
                    if (!(player.openContainer instanceof ContainerColonyController)
                            || ((ContainerColonyController) player.openContainer).tab() != ContainerColonyController.ROUTES) return null;
                    require(!DipperLogistics.hasSelection(tool(player)), "fixture armed the tool before the GUI click");
                    return sample(player);
                });
                if (drawn == null) return;
                row("pending_drawn", drawn, "rendered_routes");
                click(renderedPending, 100, 178); // real Edit Source hitbox; sends the production window packet
                next();
            } else if (step == 5) {
                if (mc.currentScreen != null || chat.size() < 1) return;
                Sample armed = server(mc, () -> {
                    EntityPlayerMP player = serverPlayer(mc);
                    checkHeldPending(player);
                    Sample state = sample(player);
                    require(state.marker.getBoolean("EditSource") && ROUTE.equals(state.marker.getUniqueId("EditRoute"))
                            && colony(fixtureWorld).colonyId().equals(state.marker.getUniqueId("Colony")), "GUI did not arm this route/source");
                    return state;
                });
                if (!isFixtureTool(mc.player.getHeldItemMainhand()) || !armed.marker.equals(marker(tool(mc.player)))) return; // wait for original inventory sync, never inject NBT
                selection = armed.marker;
                row("preselected", armed, CHAT[0]);
                useRetryPort(mc);
                next();
            } else if (step == 6) {
                if (chat.size() < 2) return;
                Sample refused = server(mc, () -> {
                    EntityPlayerMP player = serverPlayer(mc);
                    checkHeldPending(player);
                    Sample state = sample(player);
                    require(selection.equals(state.marker) && state.received == 0, "second submission consumed selection or replaced first edit");
                    return state;
                });
                require(selection.equals(marker(tool(mc.player))), "client lost the edit selection after rejection");
                if (!server(mc, () -> {
                    checkHeldPending(serverPlayer(mc));
                    if (worker.courier().trip().state() != CourierTrip.State.BLOCKED) return false;
                    require(worker.getDistanceSqToCenter(OLD.pos) <= 4.0, "blocked courier did not reach the original receiver");
                    fillOldReceiver(fixtureWorld, false); // only free real storage; never acknowledge/edit/tick the courier by hand
                    return true;
                })) return;
                row("rejected", refused, CHAT[1]);
                next();
            } else if (step == 7) {
                Sample completed = server(mc, () -> {
                    EntityPlayerMP player = serverPlayer(mc);
                    TileColonyController tile = colony(fixtureWorld);
                    if (tile.isPending(ROUTE)) return null;
                    Sample state = sample(player);
                    require(FIRST_ROUTE.equals(tile.routes().get(ROUTE)) && state.revision == queuedRevision + 1
                            && state.cargo == 0 && state.received == DOSE && countIron(chest(fixtureWorld, FIRST)) == 0
                            && selection.equals(state.marker), "old trip/first edit did not finish unchanged");
                    return state;
                });
                if (completed == null) return;
                require(mc.currentScreen == null && selection.equals(marker(tool(mc.player))), "retry would require reselecting the edit");
                row("old_trip_completed", completed, "old_receiver_delivered");
                retrySentTick = completed.tick;
                useRetryPort(mc); // same native input as before, no reopen or new selection
                row("retry_sent", completed, "client_right_click");
                next();
            } else if (step == 8) {
                if (chat.size() < 3) return;
                Sample after = server(mc, () -> {
                    EntityPlayerMP player = serverPlayer(mc);
                    TileColonyController tile = colony(fixtureWorld);
                    if (tile.isPending(ROUTE)) return null;
                    Sample state = sample(player);
                    require(FINAL_ROUTE.equals(tile.routes().get(ROUTE)) && state.revision == queuedRevision + 3
                            && state.tick > retrySentTick && state.received == DOSE && state.cargo == 0
                            && countIron(chest(fixtureWorld, FIRST)) == 0 && state.marker.hasNoTags(), "retry did not queue/apply exactly once");
                    if (appliedTick < 0) appliedTick = state.tick;
                    return state.tick - appliedTick >= 10 ? state : null;
                });
                if (after == null || DipperLogistics.hasSelection(tool(mc.player))) return;
                row("retry_applied", after, CHAT[2]);
                finish(mc, null);
            }
        } catch (Throwable failure) { finish(mc, failure); }
    }

    private static void checkProfile(Minecraft mc) throws IOException {
        Path root = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty("rb.dipper.pending.game", "");
        require(!Boolean.getBoolean("rb.dipper-route.probe") && RUN.matches("[0-9a-f]{32}") && !expected.isEmpty()
                && root.toString().equalsIgnoreCase(new java.io.File(expected).getCanonicalPath())
                && "client".equals(root.getFileName().toString()) && "rb-active-instance".equals(root.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(root.resolve(MARKER)), StandardCharsets.UTF_8))
                && !Files.exists(root.resolve("saves").resolve(WORLD)), "expected freshly leased pending-retry profile only");
    }

    private static void seed(EntityPlayerMP player) {
        WorldServer world = player.getServerWorld();
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.setWorldTime(6000);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        for (int x = -1; x <= 2; x++) for (int z = -1; z <= 1; z++) world.getChunkProvider().provideChunk(x, z);
        world.setBlockState(STAND.down(), Blocks.STONE.getDefaultState());
        player.connection.setPlayerLocation(STAND.getX() + .5, STAND.getY(), STAND.getZ() + .5, -90F, 36F);
        require(world.setBlockState(HOME, ColonyContent.CONTROLLER.getDefaultState()), "cannot place controller");
        for (Endpoint port : new Endpoint[] {SOURCE, OLD, FIRST})
            require(world.setBlockState(port.pos, Blocks.CHEST.getDefaultState()), "cannot place inventory at " + port.pos);
        require(world.setBlockState(RETRY.pos, Blocks.FURNACE.getDefaultState())
                && CourierTransfer.hasPort(world, RETRY, Resource.ITEM), "retry furnace lacks sided item capability");
        chest(world, SOURCE).setInventorySlotContents(0, new ItemStack(Items.IRON_INGOT, DOSE));
        TileColonyController tile = colony(world);
        require(tile.addRoute(ORIGINAL), "cannot seed original courier route");
        ItemStack tool = new ItemStack(HoneyPotContent.DIPPER);
        tool.getOrCreateSubCompound(TOOL_ID).setString("Run", RUN);
        player.setHeldItem(EnumHand.MAIN_HAND, tool);
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation("resourcefulbees", "courier_bee"), world);
        require(entity instanceof EntityResourcefulBee, "registered courier bee missing");
        worker = (EntityResourcefulBee) entity;
        worker.setPosition(HOME.getX() + 1.5, HOME.getY() + .5, HOME.getZ() + 2.5);
        worker.setNoGravity(true); // initial hover only; flight, pickup, delivery and edit acknowledgement are production AI
        require(!worker.isAIDisabled() && world.spawnEntity(worker) && tile.couriers().recruitOrTransfer(worker), "cannot recruit stock courier");
        fixtureWorld = world;
    }

    private static void checkHeldPending(EntityPlayerMP player) {
        TileColonyController tile = colony(fixtureWorld);
        require(player.world == fixtureWorld && tile.isPending(ROUTE) && tile.routeRevision() == queuedRevision
                && ORIGINAL.equals(tile.routes().get(ROUTE)) && ROUTE.equals(tile.couriers().assignment(worker.getUniqueID()))
                && cargo() == DOSE && countIron(chest(fixtureWorld, OLD)) == 0, "expected original route and old cargo while edit is pending");
    }

    private static void fillOldReceiver(WorldServer world, boolean fill) {
        TileEntityChest port = chest(world, OLD);
        for (int i = 0; i < port.getSizeInventory(); i++) {
            ItemStack before = port.getStackInSlot(i);
            require(fill ? before.isEmpty() : before.getItem() == Items.STICK && before.getCount() == 64, "unexpected receiver contents before gate change");
            port.setInventorySlotContents(i, fill ? new ItemStack(Items.STICK, 64) : ItemStack.EMPTY);
        }
    }

    private static int cargo() {
        ItemStack carried = worker.courier().trip().cargo().items();
        require(worker.isEntityAlive() && !worker.courier().trip().isRecovery()
                && (!worker.courier().trip().hasCargo() || carried.getItem() == Items.IRON_INGOT), "wrong live courier cargo");
        return carried.getCount();
    }

    private static int countIron(TileEntityChest port) {
        int count = 0;
        for (int i = 0; i < port.getSizeInventory(); i++) {
            ItemStack stack = port.getStackInSlot(i);
            if (stack.getItem() == Items.IRON_INGOT) count += stack.getCount();
        }
        return count;
    }

    private static boolean viewShowsPending(ContainerColonyController menu) {
        if (menu.view().routes.size() != 1) return false;
        RouteView route = menu.view().routes.get(0);
        return ROUTE.equals(route.id) && route.pending && route.active && route.courier
                && SOURCE.equals(route.source) && OLD.equals(route.destination);
    }

    private static void click(GuiColonyController gui, int x, int y) throws IOException {
        gui.mouseClicked(gui.getGuiLeft() + x, gui.getGuiTop() + y, 0);
        gui.mouseReleased(gui.getGuiLeft() + x, gui.getGuiTop() + y, 0);
    }

    private static void useRetryPort(Minecraft mc) {
        require(mc.currentScreen == null && !mc.player.isSneaking(), "native block use needs the world view");
        Vec3d eye = mc.player.getPositionEyes(1F);
        Vec3d target = new Vec3d(RETRY.pos.getX() + .01, RETRY.pos.getY() + .5, RETRY.pos.getZ() + .5);
        double reach = mc.playerController.getBlockReachDistance();
        RayTraceResult hit = mc.world.rayTraceBlocks(eye, target);
        require(eye.squareDistanceTo(target) <= reach * reach && hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK
                && RETRY.pos.equals(hit.getBlockPos()) && hit.sideHit == RETRY.side, "retry endpoint is not a reachable west-face hit");
        require(mc.playerController.processRightClickBlock(mc.player, mc.world, hit.getBlockPos(), hit.sideHit, hit.hitVec, EnumHand.MAIN_HAND)
                == EnumActionResult.SUCCESS, "client did not dispatch the armed Dipper block use");
        // SUCCESS here is predicted on both clicks. Localized server chat + authoritative state decide rejection/acceptance.
    }

    private static boolean isFixtureTool(ItemStack stack) {
        return stack.getItem() == HoneyPotContent.DIPPER && stack.hasTagCompound()
                && RUN.equals(stack.getTagCompound().getCompoundTag(TOOL_ID).getString("Run"));
    }

    private static ItemStack tool(EntityPlayer player) {
        ItemStack stack = player.getHeldItemMainhand();
        require(isFixtureTool(stack), "fixture Dipper missing or replaced");
        return stack;
    }

    private static NBTTagCompound marker(ItemStack tool) { return tool.getTagCompound().getCompoundTag("DipperLogistics").copy(); }
    private static TileEntityChest chest(WorldServer world, Endpoint port) { return (TileEntityChest) world.getTileEntity(port.pos); }
    private static TileColonyController colony(WorldServer world) { return (TileColonyController) world.getTileEntity(HOME); }
    private static EntityPlayerMP serverPlayer(Minecraft mc) { return mc.getIntegratedServer().getPlayerList().getPlayerByUUID(mc.player.getUniqueID()); }
    private static <T> T server(Minecraft mc, Callable<T> task) throws Exception {
        MinecraftServer server = mc.getIntegratedServer();
        FutureTask<T> work = new FutureTask<>(task);
        server.addScheduledTask(work);
        return work.get(8, TimeUnit.SECONDS);
    }

    private static Sample sample(EntityPlayerMP player) {
        TileColonyController tile = colony(fixtureWorld);
        return new Sample(fixtureWorld.getTotalWorldTime(), tile.routeRevision(), tile.isPending(ROUTE), marker(tool(player)),
                cargo(), countIron(chest(fixtureWorld, OLD)));
    }

    private static void row(String event, Sample s, String witness) {
        trace.append(event).append('\t').append(s.tick).append('\t').append(s.revision).append('\t')
                .append(s.pending ? 1 : 0).append('\t').append(s.marker.hasNoTags() ? 0 : 1).append('\t')
                .append(s.cargo).append('\t').append(s.received).append('\t').append(witness).append('\n');
        FMLLog.log.info("[dipper pending retry] {} tick={} revision={}", event, s.tick, s.revision);
    }

    private static void next() { ++step; stageBegan = System.nanoTime(); }
    private static void require(boolean ok, String reason) { if (!ok) throw new IllegalStateException(reason); }

    private static void finish(Minecraft mc, Throwable failure) {
        finished = true;
        fixtureWorld = null;
        String status = failure == null ? "PASS\t" + RUN : "FAIL\t" + RUN + "\tstep=" + step + ": " + failure;
        if (failure != null) FMLLog.log.error("[dipper pending retry] " + status, failure);
        if (!owned) return; // a missing ownership guard must not write or shut down an unrelated client
        Path profile = mc.mcDataDir.toPath();
        try {
            Files.write(profile.resolve("dipper-pending-retry-actions.tsv"), trace.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("dipper-pending-retry-result.txt"), (status + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (IOException error) { FMLLog.log.error("[dipper pending retry] could not write evidence", error); }
        mc.shutdown();
    }

    private static final class Sample {
        final long tick, revision;
        final boolean pending;
        final NBTTagCompound marker;
        final int cargo, received;
        Sample(long tick, long revision, boolean pending, NBTTagCompound marker, int cargo, int received) {
            this.tick = tick;
            this.revision = revision;
            this.pending = pending;
            this.marker = marker;
            this.cargo = cargo;
            this.received = received;
        }
    }
}
