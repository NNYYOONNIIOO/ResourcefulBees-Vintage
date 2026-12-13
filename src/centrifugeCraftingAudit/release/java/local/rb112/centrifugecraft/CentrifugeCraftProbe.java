package local.rb112.centrifugecraft;

import net.minecraft.block.BlockWorkbench;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = CentrifugeCraftProbe.MOD, name = "RB Basic Centrifuge Workbench Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = CentrifugeCraftProbe.MOD, value = Side.CLIENT)
public final class CentrifugeCraftProbe {
    static final String MOD = "rbcentrifugecraftsmoke";
    private static final String SCHEMA = "rb-centrifuge-crafting-v1", WORLD = "rb112-centrifuge-crafting";
    private static final String EMPTY = "-", OUT = "resourcefulbees:centrifuge", BASIC = "resourcefulbees:crafting/basic_centrifuge";
    private static final String IRON = "minecraft:iron_ingot", MACHINE = "resourcefulbees:waxed_machine_block";
    private static final String SLAB = "resourcefulbees:waxed_slab", FFD = "farmers_future_delight:honeycomb";
    private static final String COAL = "resourcefulbees:coal_honeycomb", BLOCK = "farmers_future_delight:honeycomb_block";
    private static final String REDSTONE = "minecraft:redstone_block";
    private static final String[] CASES = {"missing_iron", "ffd_comb", "rb_coal_comb", "classic"};
    private static final String[][] GRIDS = {
            {EMPTY, FFD, IRON, IRON, MACHINE, IRON, SLAB, SLAB, SLAB},
            {IRON, FFD, IRON, IRON, MACHINE, IRON, SLAB, SLAB, SLAB},
            {IRON, COAL, IRON, IRON, MACHINE, IRON, SLAB, SLAB, SLAB},
            {MACHINE, BLOCK, MACHINE, BLOCK, REDSTONE, BLOCK, MACHINE, BLOCK, MACHINE}
    };
    private static final String EMPTY_GRID = "-,-,-,-,-,-,-,-,-";
    private static final boolean ENABLED = Boolean.getBoolean("rb.centrifugeCraft.probe");
    private static final String RUN = System.getProperty("rb.centrifugeCraft.run", "");
    private static final StringBuilder TRACE = new StringBuilder();  // client thread only
    private enum Phase { MENU, JOIN, READY, TAKE, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static int next;
    private static long deadline;
    private static Path profile;
    private static Throwable failure;
    private static Future<?> shutdown;
    private static volatile IntegratedServer closing;
    private static volatile boolean stopArmed;
    private static volatile int saves;
    private static volatile Throwable serverFailure;
    private static volatile Before before;
    private static volatile Taken taken;
    // Server thread only: no client-side prediction can publish a crafting event or take witness.
    private static EntityPlayerMP player;
    private static ContainerWorkbench bench;
    private static int current, events;
    private static boolean published;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == Phase.STOP) { awaitStop(mc); return; }
            if (serverFailure != null) throw new IllegalStateException("Server probe failed", serverFailure);
            if (phase != Phase.MENU) require(System.nanoTime() < deadline, "Timed out in " + phase + " case " + next);
            switch (phase) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    profile = checkLease(mc);
                    row(SCHEMA, RUN);
                    mc.gameSettings.pauseOnLostFocus = false;
                    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
                    phase = Phase.JOIN;
                    mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(98174325L, GameType.SURVIVAL,
                            false, false, WorldType.FLAT));
                    break;
                case JOIN:
                    if (mc.player == null || mc.world == null || mc.player.ticksExisted <= 20) return;
                    require(mc.getIntegratedServer() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                            && !mc.player.isCreative() && !mc.player.isSpectator(), "not a stock integrated survival client");
                    row("runtime", "srg", "integrated-local", "survival", BASIC, OUT);
                    prepare(mc);
                    break;
                case READY: observe(mc); break;
                case TAKE: observeTake(mc); break;
                default: throw new IllegalStateException("unexpected phase " + phase);
            }
        } catch (Throwable error) {
            FMLLog.log.error("[centrifuge crafting] " + phase + " case " + next, error);
            if (profile == null) { phase = Phase.DONE; return; }  // never affect an unowned client
            if (phase != Phase.STOP) stop(mc, error);
            else if (closing != null && closing.isServerStopped()) finish(mc, false, error);
        }
    }

    private static void prepare(Minecraft mc) {
        IntegratedServer server = mc.getIntegratedServer();
        UUID uuid = mc.player.getUniqueID();
        int index = next;
        phase = Phase.READY;
        server.addScheduledTask(() -> {
            try {
                if (index == 0) open(server.getPlayerList().getPlayerByUUID(uuid));
                require(player.openContainer == bench, "server left the native workbench");
                expectInventory(player, Math.max(0, index - 1));
                current = index;
                published = false;
                for (int i = 0; i < 9; i++) {
                    String id = GRIDS[index][i];
                    // Supply ingredients only: do not set result, grant a recipe, or call server slotClick/onTake.
                    bench.getSlot(i + 1).putStack(EMPTY.equals(id) ? ItemStack.EMPTY : new ItemStack(item(id)));
                }
                String expected = recipe(index);
                IRecipe selected = CraftingManager.findMatchingRecipe(bench.craftMatrix, player.world);
                String actual = selected == null ? EMPTY : selected.getRegistryName().toString();
                String output = stack(bench.getSlot(0).getStack());
                require(expected.equals(actual) && (index == 0 || bench.craftResult.getRecipeUsed() == selected)
                        && result(index).equals(output), "unexpected server selection " + actual + " / " + output);
                before = new Before(index, bench.windowId, time(), actual, output, grid(bench.craftMatrix));
            } catch (Throwable error) { serverFailure = error; }
        });
    }

    private static void open(EntityPlayerMP owner) {
        require(owner != null && owner.interactionManager.getGameType() == GameType.SURVIVAL
                && owner.inventory.isEmpty(), "expected a fresh integrated survival player");
        player = owner;
        WorldServer world = owner.getServerWorld();
        require(!world.getGameRules().getBoolean("doLimitedCrafting"), "unexpected restricted crafting");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        for (String id : new String[] {BASIC, OUT}) {
            IRecipe recipe = ForgeRegistries.RECIPES.getValue(new ResourceLocation(id));
            require(recipe != null && id.equals(recipe.getRegistryName().toString()) && !recipe.isDynamic(),
                    "missing exact non-dynamic release recipe " + id);
        }
        BlockPos pos = new BlockPos(owner).east();
        require(world.setBlockState(pos, Blocks.CRAFTING_TABLE.getDefaultState()), "could not place vanilla workbench");
        owner.displayGui(new BlockWorkbench.InterfaceCraftingTable(world, pos));
        require(owner.openContainer.getClass() == ContainerWorkbench.class, "did not open native workbench");
        bench = (ContainerWorkbench) owner.openContainer;
    }

    private static void observe(Minecraft mc) {
        Before sample = before;
        if (sample == null || sample.index != next || !correctWindow(mc, sample.window)) return;
        ContainerWorkbench workbench = (ContainerWorkbench) mc.player.openContainer;
        String actualGrid = grid(workbench.craftMatrix), actualOutput = stack(workbench.getSlot(0).getStack());
        require(sample.grid.equals(expectedGrid(next)), "wrong server input grid");
        if (!sample.grid.equals(actualGrid) || !sample.output.equals(actualOutput)) return;
        row("before", CASES[next], sample.window, sample.tick, sample.recipe, sample.output, actualOutput, sample.grid, actualGrid);
        if (next == 0) { next++; prepare(mc); return; }
        expectInventory(mc.player, next - 1);
        phase = Phase.TAKE;
        mc.playerController.windowClick(sample.window, 0, next - 1, ClickType.SWAP, mc.player);
    }

    @SubscribeEvent public static void crafted(PlayerEvent.ItemCraftedEvent event) {
        if (!ENABLED || closing != null || event.player.world.isRemote || event.player != player) return;
        try {
            require(current > 0 && events == current - 1 && player.openContainer == bench
                    && event.craftMatrix == bench.craftMatrix && grid(event.craftMatrix).equals(expectedGrid(current))
                    && result(current).equals(stack(event.crafting)), "wrong or duplicate authoritative crafting event");
            events++;
        } catch (Throwable error) { serverFailure = error; }
    }

    @SubscribeEvent public static void serverTick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || closing != null || serverFailure != null
                || player == null || current == 0 || events != current || published) return;
        try {
            require(player.openContainer == bench && EMPTY_GRID.equals(grid(bench.craftMatrix))
                    && bench.getSlot(0).getStack().isEmpty(), "native take failed to consume the nine materials");
            expectInventory(player, events);
            published = true;
            taken = new Taken(current, bench.windowId, time(), events, hotbar(player), grid(bench.craftMatrix));
        } catch (Throwable error) { serverFailure = error; }
    }

    private static void observeTake(Minecraft mc) {
        Taken sample = taken;
        if (sample == null || sample.index != next || !correctWindow(mc, sample.window)) return;
        ContainerWorkbench workbench = (ContainerWorkbench) mc.player.openContainer;
        String actualGrid = grid(workbench.craftMatrix), actualHotbar = hotbar(mc.player);
        if (!sample.grid.equals(actualGrid) || !sample.hotbar.equals(actualHotbar) || !workbench.getSlot(0).getStack().isEmpty()) return;
        expectInventory(mc.player, next);
        row("take", CASES[next], sample.window, sample.tick, "window_swap", next - 1, sample.events,
                sample.hotbar, actualHotbar, sample.grid, actualGrid);
        if (++next < CASES.length) prepare(mc); else stop(mc, null);
    }

    private static boolean correctWindow(Minecraft mc, int id) {
        return mc.player != null && mc.currentScreen instanceof GuiCrafting
                && mc.player.openContainer.getClass() == ContainerWorkbench.class && mc.player.openContainer.windowId == id;
    }

    private static void expectInventory(EntityPlayer owner, int count) {
        require(owner.inventory.getItemStack().isEmpty(), "unexpected item on carried cursor");
        for (int i = 0; i < owner.inventory.mainInventory.size(); i++) {
            require(stack(owner.inventory.getStackInSlot(i)).equals(i < count ? OUT + "*1" : EMPTY), "wrong inventory slot " + i);
        }
    }

    private static String recipe(int index) { return index == 0 ? EMPTY : (index == 3 ? OUT : BASIC); }
    private static String result(int index) { return index == 0 ? EMPTY : OUT + "*1"; }
    private static String expectedGrid(int index) {
        StringJoiner out = new StringJoiner(",");
        for (String id : GRIDS[index]) out.add(id.equals(EMPTY) ? EMPTY : id + "*1");
        return out.toString();
    }
    private static String grid(IInventory inv) {
        StringJoiner out = new StringJoiner(",");
        for (int i = 0; i < inv.getSizeInventory(); i++) out.add(stack(inv.getStackInSlot(i)));
        return out.toString();
    }
    private static String hotbar(EntityPlayer owner) {
        return stack(owner.inventory.getStackInSlot(0)) + "," + stack(owner.inventory.getStackInSlot(1)) + ","
                + stack(owner.inventory.getStackInSlot(2));
    }
    private static String stack(ItemStack stack) {
        return stack.isEmpty() ? EMPTY : stack.getItem().getRegistryName() + "*" + stack.getCount();
    }
    private static Item item(String id) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(id));
        require(item != null && id.equals(item.getRegistryName().toString()), "missing registered release item " + id);
        return item;
    }
    private static long time() { return player.world.getTotalWorldTime(); }

    private static Path checkLease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty("rb.centrifugeCraft.game", "");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && RUN.matches("[0-9a-f]{32}") && !expected.isEmpty()
                && path.equals(Paths.get(expected).toRealPath()) && "client".equals(path.getFileName().toString())
                && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-centrifuge-crafting")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "not a fresh owned stock SRG slot");
        return path;
    }

    private static void stop(Minecraft mc, Throwable error) {
        failure = error;
        phase = Phase.STOP;
        closing = mc.getIntegratedServer();
        if (closing == null) { finish(mc, false, failure); return; }
        mc.displayGuiScreen(null);
        shutdown = closing.addScheduledTask(() -> { stopArmed = true; closing.initiateShutdown(); });
    }
    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (stopArmed && closing != null && event.getWorld() == closing.getWorld(0)) saves++;
    }
    private static void awaitStop(Minecraft mc) throws Exception {
        if (shutdown == null || !shutdown.isDone() || !closing.isServerStopped()) return;
        shutdown.get();
        if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
        mc.displayGuiScreen(new GuiMainMenu());
        require(mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning(), "client did not detach");
        row("close", saves, 1, 1);
        finish(mc, saves > 0, failure);
    }
    private static void finish(Minecraft mc, boolean saved, Throwable error) {
        phase = Phase.DONE;
        try {
            Files.write(profile.resolve("centrifuge-crafting-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
            String status = error == null && saved && next == CASES.length ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + error;
            Files.write(profile.resolve("centrifuge-crafting-result.txt"), (status + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception write) { FMLLog.log.error("could not preserve centrifuge crafting evidence", write); }
        mc.shutdown();
    }
    private static void row(Object... fields) {
        StringJoiner line = new StringJoiner("\t");
        for (Object f : fields) line.add(f.toString());
        TRACE.append(line).append('\n');
    }
    private static void require(boolean ok, String detail) { if (!ok) throw new IllegalStateException(detail); }

    private static final class Before {
        final int index, window;
        final long tick;
        final String recipe, output, grid;
        Before(int index, int window, long tick, String recipe, String output, String grid) {
            this.index = index; this.window = window; this.tick = tick;
            this.recipe = recipe; this.output = output; this.grid = grid;
        }
    }
    private static final class Taken {
        final int index, window, events;
        final long tick;
        final String hotbar, grid;
        Taken(int index, int window, long tick, int events, String hotbar, String grid) {
            this.index = index; this.window = window; this.tick = tick; this.events = events;
            this.hotbar = hotbar; this.grid = grid;
        }
    }
}
