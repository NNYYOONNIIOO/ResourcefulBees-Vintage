package local.rb112.breederrepaircost;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Seeds inputs only. WorldTick END observes the stock TileEntity ticker and its serialized state. */
@Mod(modid = BreederRepairCostProbe.ID, name = "RB Breeder Repair Cost Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = BreederRepairCostProbe.ID, value = Side.CLIENT)
public final class BreederRepairCostProbe {
    static final String ID = "rbbreederrepaircost";
    private static final String SCHEMA = "rb-breeder-repair-cost/v1", WORLD = "rb112-breeder-repair-cost";
    private static final String KEY = "rb.breederRepairCost.", RUN = System.getProperty(KEY + "run", "");
    private static final long SEED = 9983436L;
    private static final boolean ENABLED = Boolean.getBoolean(KEY + "enabled");
    private static final ResourceLocation ZERO = new ResourceLocation("rbbreederrepaircost", "zero");
    private static final ResourceLocation FIVE = new ResourceLocation("rbbreederrepaircost", "five");
    private static final String[] LANES = {"zero-fit", "zero-capacity", "positive-distinct"};
    // Client-owned profile/lifecycle; joined publishes the player UUID to the server thread.
    private static Path profile;
    private static UUID owner;
    private static long deadline;
    private static boolean finished;
    private static volatile IntegratedServer joined;
    private static volatile String progress = "", verdict;
    // World-thread-only fixture and recorder.
    private static final TileBreeder[] machines = new TileBreeder[3];
    private static final StringBuilder trace = new StringBuilder();
    private static BreederRecipes.Snapshot original;
    private static long start = -1, last;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                profile = lease(mc);
                validateMods(profile);
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(160);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (verdict != null) {
                finish(mc, verdict);
            } else {
                require(System.nanoTime() < deadline, "Timed out waiting for integrated breeder ticks");
                if (joined == null && mc.player != null && mc.world != null && mc.currentScreen == null && mc.player.ticksExisted >= 20) {
                    IntegratedServer server = mc.getIntegratedServer();
                    require(server != null && mc.getConnection().getNetworkManager().isLocalChannel()
                            && !mc.player.isCreative() && !mc.player.isSpectator(), "Not a stock local survival connection");
                    owner = mc.player.getUniqueID();
                    joined = server;
                }
            }
        } catch (Exception problem) {
            FMLLog.log.error("[breeder repair cost] client failure", problem);
            if (profile == null) finished = true;  // Never write to or close an unowned game.
            else finish(mc, "FAIL");
        }
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer server = joined;
        World world = event.world; // inherited 1.12 members must resolve against their declaring World owner
        if (server == null || verdict != null || event.side != Side.SERVER || !(world instanceof WorldServer)
                || world.getMinecraftServer() != server || world.provider.getDimension() != 0) return;
        try {
            long tick = world.getTotalWorldTime();
            if (event.phase == TickEvent.Phase.START) {
                if (start < 0) {
                    seed(world, server, tick);
                    capture("seed", world, tick);
                } else if (tick == start + 100) {
                    // The previous WorldTick END captured rollback before this one external withdrawal.
                    for (int i = 1; i < machines.length; i++) {
                        ItemStack taken = machines[i].items().extractItem(28, 64, false);
                        row("withdraw", LANES[i], tick, 28, token(taken));
                    }
                    capture("freed", world, tick);
                }
            } else if (start >= 0) {
                require(tick == last + 1, "Unexpected total world time step");
                last = tick;
                int offset = (int) (tick - start);
                switch (offset) {
                    case 99: capture("before-first", world, tick); break;
                    case 100: capture("first", world, tick); break;
                    case 199: capture("before-retry", world, tick); break;
                    case 200: capture("retry", world, tick); break;
                    case 201:
                        capture("settled", world, tick);
                        restore();
                        verdict = "COMPLETE";
                        break;
                    default: break;
                }
            }
        } catch (Exception problem) {
            FMLLog.log.error("[breeder repair cost] server failure at world tick " + world.getTotalWorldTime(), problem);
            progress = trace.toString();
            restore();
            verdict = "FAIL";
        }
    }

    private static void seed(World world, IntegratedServer server, long tick) throws Exception {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
        require(player != null && player.world == world && server.getCurrentPlayerCount() == 1
                && player.interactionManager.getGameType() == GameType.SURVIVAL && world.getWorldType() == WorldType.FLAT
                && world.getSeed() == SEED && !world.isRemote && tick > 0, "Wrong fresh integrated world or player");
        row(SCHEMA, RUN);
        row("runtime", ForgeVersion.mcVersion, ForgeVersion.getVersion(), ffd().getVersion(), "integrated-local", "survival",
                world.provider.getDimension(), "flat", world.getSeed(), server.getCurrentPlayerCount());
        row("start", tick);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        JsonObject zero;
        try (Reader reader = new InputStreamReader(Objects.requireNonNull(BreederRepairCostProbe.class.getResourceAsStream("fixture.json")), StandardCharsets.US_ASCII)) {
            zero = new JsonParser().parse(reader).getAsJsonObject();
        }
        JsonObject five = new JsonParser().parse(zero.toString()).getAsJsonObject();
        five.getAsJsonObject("parent1").addProperty("feedItems", "minecraft:sugar");
        five.getAsJsonObject("parent2").getAsJsonObject("returnItem").getAsJsonObject("components").addProperty("minecraft:repair_cost", 5);
        Map<ResourceLocation, JsonObject> pack = new LinkedHashMap<>();
        pack.put(ZERO, zero);
        pack.put(FIVE, five);
        original = BreederRecipes.active();
        BreederRecipes.publish(BreederRecipes.prepare(pack));
        BlockPos chunk = new BlockPos(player);
        for (int i = 0; i < machines.length; i++) {
            BlockPos pos = new BlockPos((chunk.getX() & ~15) + 4 + 3 * i, 96, (chunk.getZ() & ~15) + 6);
            require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.isAirBlock(pos.up()), "Fixture chunk or site unavailable " + pos);
            require(world.setBlockState(pos, BreederContent.BREEDER.getDefaultState())
                    && world.setBlockState(pos.up(), BeeHouseContent.ROOF.getDefaultState()), "Fixture placement failed " + pos);
            TileBreeder t = (TileBreeder) world.getTileEntity(pos);
            require(t != null && !t.hasItems(), "Expected an empty native breeder " + pos);
            machines[i] = t;
            t.items().setStackInSlot(1, new ItemStack(Items.COAL));
            t.items().setStackInSlot(2, new ItemStack(i == 2 ? Items.SUGAR : Items.PAPER, 5));
            t.items().setStackInSlot(3, new ItemStack(Items.CLAY_BALL));
            t.items().setStackInSlot(4, new ItemStack(Items.FLINT, 6));
            t.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD, 3));
            t.items().setStackInSlot(11, new ItemStack(Items.DIAMOND, 63));
            t.items().setStackInSlot(12, new ItemStack(Items.IRON_INGOT, 62));
            t.items().setStackInSlot(13, new ItemStack(Items.GLASS_BOTTLE, i == 1 ? 63 : 62));
            for (int j = 14; j < 29; j++) t.items().setStackInSlot(j, new ItemStack(Blocks.COBBLESTONE, 64));
            ResourceLocation want = i == 2 ? FIVE : ZERO;
            ResourceLocation found = null;
            for (BreederRecipes.Recipe r : BreederRecipes.all()) {
                if (r.matches(t.items().getStackInSlot(1), t.items().getStackInSlot(2), t.items().getStackInSlot(3),
                        t.items().getStackInSlot(4), t.items().getStackInSlot(5))) {
                    require(found == null, "The fixture overlaps another recipe");
                    found = r.id;
                }
            }
            require(want.equals(found), "No uniquely matching production recipe " + want);
            row("tile", LANES[i], pos.getX(), pos.getY(), pos.getZ(), found);
        }
        start = last = tick;
    }

    private static void capture(String phase, World world, long tick) {
        for (int i = 0; i < machines.length; i++) {
            TileBreeder t = machines[i];
            require(!t.isInvalid() && t.getWorld() == world && world.getTileEntity(t.getPos()) == t, "Lost native breeder " + LANES[i]);
            NBTTagCompound nbt = t.writeToNBT(new NBTTagCompound());
            NBTTagCompound inventory = nbt.getCompoundTag("Items");
            require("resourcefulbees:breeder".equals(nbt.getString("id")) && inventory.getInteger("Size") == 29
                    && inventory.hasKey("Items", 9) && t.items().getSlots() == 29, "Wrong serialized native breeder inventory");
            NBTTagList items = inventory.getTagList("Items", 10);
            NBTTagCompound[] bySlot = new NBTTagCompound[29];
            for (int j = 0; j < items.tagCount(); j++) {
                NBTTagCompound saved = items.getCompoundTagAt(j);
                int slot = saved.getInteger("Slot");
                require(saved.hasKey("Slot", 3) && slot >= 0 && slot < 29 && bySlot[slot] == null, "Malformed inventory slot");
                bySlot[slot] = saved;
            }
            int[] times = nbt.getIntArray("Times"), ends = nbt.getIntArray("EndTimes");
            require(times.length == 2 && ends.length == 2 && times[0] == t.elapsed(0) && times[1] == t.elapsed(1)
                    && ends[0] == t.end(0) && ends[1] == t.end(1), "Serialized timers do not match live timers");
            StringJoiner live = new StringJoiner(","), saved = new StringJoiner(",");
            for (int j = 0; j < 29; j++) {
                ItemStack stack = t.items().getStackInSlot(j);
                live.add(token(stack));
                if (stack.isEmpty()) {
                    require(bySlot[j] == null, "Unexpected serialized item in empty slot " + j);
                    saved.add("-");
                } else {
                    NBTTagCompound expected = stack.writeToNBT(new NBTTagCompound());
                    expected.setInteger("Slot", j);
                    require(expected.equals(bySlot[j]), "Serialized id/count/damage/tag mismatch in slot " + j);
                    NBTTagCompound item = bySlot[j];
                    saved.add(token(item.getString("id"), item.getShort("Damage"), item.getByte("Count"), item.getTag("tag")));
                }
            }
            row("sample", LANES[i], phase, tick, times[0] + "," + ends[0] + "," + times[1] + "," + ends[1], live, saved);
        }
        progress = trace.toString();
    }

    private static String token(ItemStack stack) {
        return stack.isEmpty() ? "-" : token(Objects.requireNonNull(stack.getItem().getRegistryName()).toString(),
                stack.getMetadata(), stack.getCount(), stack.getTagCompound());
    }

    private static String token(String id, int damage, int count, Object tag) {
        return id + "@" + damage + "*" + count + "#" + (tag == null ? "~" : tag);
    }

    private static void row(Object... values) {
        StringJoiner line = new StringJoiner("\t");
        for (Object value : values) line.add(value.toString());
        trace.append(line).append('\n');
    }

    private static void restore() {
        if (original != null) { BreederRecipes.publish(original); original = null; }
    }

    private static Path lease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String pinned = System.getProperty(KEY + "game", "");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && RUN.matches("[0-9a-f]{32}") && !pinned.isEmpty()
                && path.equals(Paths.get(pinned).toRealPath()) && "client".equals(path.getFileName().toString())
                && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-breeder-repair-cost")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "Not a fresh owned stock SRG slot");
        return path;
    }

    private static ModContainer ffd() { return Loader.instance().getIndexedModList().get("farmers_future_delight"); }

    private static void validateMods(Path path) throws Exception {
        ModContainer ffd = ffd(), port = Loader.instance().getIndexedModList().get("resourcefulbees");
        Path mods = path.resolve("mods");
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && ffd != null && "1.7.1".equals(ffd.getVersion()) && port != null
                && ffd.getSource().toPath().toRealPath().equals(mods.resolve("farmers-future-delight-9983436.jar").toRealPath())
                && port.getSource().toPath().toRealPath().equals(mods.resolve("resourcefulbees-port.jar").toRealPath()), "Wrong loaded Forge, FFD or port source");
    }

    private static void finish(Minecraft mc, String result) {
        finished = true;
        try {
            Files.write(profile.resolve("breeder-repair-cost.tsv"), progress.getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("breeder-repair-cost-result.txt"), (result + "\t" + RUN + "\n").getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            FMLLog.log.error("[breeder repair cost] could not preserve evidence", failure);
        } finally { mc.shutdown(); } // Do not disconnect within the current render/tick, and never call System.exit.
    }

    private static void require(boolean ok, String problem) { if (!ok) throw new IllegalStateException(problem); }
}
