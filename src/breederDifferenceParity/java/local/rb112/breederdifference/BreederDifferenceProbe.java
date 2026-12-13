package local.rb112.breederdifference;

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
import net.minecraft.server.MinecraftServer;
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

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Fresh fixture: writes an ordinary on-disk pack, runs the native command path, observes stock tile ticks. */
@Mod(modid = BreederDifferenceProbe.ID, name = "RB Breeder Difference Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = BreederDifferenceProbe.ID, value = Side.CLIENT)
public final class BreederDifferenceProbe {
    static final String ID = "rbbreederdifference";
    private static final String SCHEMA = "rb-breeder-difference/v1", WORLD = "rb112-breeder-difference";
    // Transport only: reuse the already signed stock breeder launcher without changing its wire or receipt schema.
    private static final String KEY = "rb.breederRepairCost.", RUN = System.getProperty(KEY + "run", "");
    private static final long SEED = 9983436L;
    private static final ResourceLocation RECIPE = new ResourceLocation("rbdifference", "flower_exclusions");
    private static final String[] FILES = {"pack.mcmeta", "data/rbdifference/recipe/flower_exclusions.json",
            "data/rbdifference/tags/item/feeds.json", "data/rbdifference/tags/item/excluded_feeds.json"};
    private static final String[] LANES = {"orchid", "poppy", "daisy", "dandelion", "one-orchid"};
    private static final int[] METADATA = {1, 0, 8, 0, 1};
    private static final TileBreeder[] TILES = new TileBreeder[LANES.length];
    private static final StringBuilder TRACE = new StringBuilder();
    private static Path profile;
    private static long deadline, start = -1, last;
    private static boolean finished;
    private static UUID owner;
    private static volatile IntegratedServer joined;
    private static volatile String progress = "", result;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                profile = ownedProfile(mc);
                validateMods();
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(160);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (result != null) {
                finish(mc, result);
            } else {
                require(System.nanoTime() < deadline, "Timed out waiting for native breeder ticks");
                if (joined == null && mc.player != null && mc.world != null && mc.currentScreen == null && mc.player.ticksExisted >= 20) {
                    IntegratedServer server = mc.getIntegratedServer();
                    require(server != null && mc.getConnection().getNetworkManager().isLocalChannel(), "Not a native local join");
                    owner = mc.player.getUniqueID();
                    joined = server; // publish UUID before the server thread starts the fixture
                }
            }
        } catch (Exception problem) {
            FMLLog.log.error("[breeder difference] client failure", problem);
            if (profile == null) finished = true; // Never close or write to an unowned profile.
            else finish(mc, "FAIL");
        }
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        MinecraftServer server = joined;
        World world = event.world;
        if (server == null || result != null || event.side != Side.SERVER || !(world instanceof WorldServer)
                || world.getMinecraftServer() != server || world.provider.getDimension() != 0) return;
        try {
            long tick = world.getTotalWorldTime();
            if (event.phase == TickEvent.Phase.START && start < 0) {
                seed(world, server, tick);
                capture("seed", world, tick);
                start = last = tick;
            } else if (event.phase == TickEvent.Phase.END && start >= 0) {
                require(tick == last + 1, "Nonconsecutive native world clock");
                last = tick;
                if (tick == start + 99) capture("before", world, tick);
                if (tick == start + 100) {
                    capture("first", world, tick);
                    result = "COMPLETE";
                }
            }
        } catch (Exception problem) {
            progress = TRACE.toString();
            FMLLog.log.error("[breeder difference] server failure", problem);
            result = "FAIL";
        }
    }

    private static void seed(World world, MinecraftServer server, long tick) throws Exception {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
        require(player != null && player.world == world && server.getCurrentPlayerCount() == 1
                && player.interactionManager.getGameType() == GameType.SURVIVAL && world.getWorldType() == WorldType.FLAT
                && world.getSeed() == SEED && !world.isRemote && tick > 0, "Wrong stock fixture world/player");
        row(SCHEMA, RUN);
        row("runtime", ForgeVersion.mcVersion, ForgeVersion.getVersion(), ffd().getVersion(), "integrated-local", "survival", 0, "flat", SEED, 1);
        BreederRecipes.Snapshot before = BreederRecipes.active();
        require(before.all().size() == 20 && before.all().stream().noneMatch(r -> r.id.equals(RECIPE)), "Pack already present or stock recipes changed");
        Path worldDir = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        require(worldDir.equals(profile.resolve("saves").resolve(WORLD)), "Wrong world save directory");
        Path pack = worldDir.resolve("datapacks/flower-exclusions");
        require(!Files.exists(pack), "Pack already on disk");
        for (String name : FILES) {
            Path out = pack.resolve(name);
            Files.createDirectories(out.getParent());
            try (InputStream input = BreederDifferenceProbe.class.getResourceAsStream("fixture/" + name)) {
                require(input != null, "Missing fixture " + name);
                Files.copy(input, out);
            }
        }
        // Use the integrated server as the authorized native command sender. Forge CommandEvent runs before vanilla reload.
        int commands = server.getCommandManager().executeCommand(server, "/reload");
        BreederRecipes.Snapshot after = BreederRecipes.active();
        long installed = after.all().stream().filter(r -> r.id.equals(RECIPE)).count();
        row("reload", tick, commands, before.all().size(), after.all().size(), installed, RECIPE);
        require(commands == 1 && before != after && after.all().size() == 21 && installed == 1, "Actual reload did not publish the fixture");
        BlockPos origin = player.getPosition().up(6).north(5);
        for (int i = 0; i < TILES.length; i++) {
            BlockPos pos = origin.east(2 * i);
            require(world.isAirBlock(pos) && world.isAirBlock(pos.up()), "Fixture would overwrite a block");
            require(world.setBlockState(pos, BreederContent.BREEDER.getDefaultState())
                    && world.setBlockState(pos.up(), BeeHouseContent.ROOF.getDefaultState()), "Could not place breeder and roof");
            require(world.getTileEntity(pos) instanceof TileBreeder, "Wrong native tile");
            TileBreeder tile = TILES[i] = (TileBreeder) world.getTileEntity(pos);
            require(!tile.hasItems(), "New tile was not empty");
            tile.items().setStackInSlot(1, new ItemStack(Items.COAL));
            tile.items().setStackInSlot(2, new ItemStack(i == 3 ? Blocks.YELLOW_FLOWER : Blocks.RED_FLOWER, i == 4 ? 1 : 5, METADATA[i]));
            tile.items().setStackInSlot(3, new ItemStack(Items.CLAY_BALL));
            tile.items().setStackInSlot(4, new ItemStack(Items.FLINT, 4));
            tile.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD, 3));
        }
    }

    private static void capture(String phase, World world, long tick) {
        for (int i = 0; i < TILES.length; i++) {
            TileBreeder tile = TILES[i];
            require(world.getTileEntity(tile.getPos()) == tile && !tile.isInvalid(), "Lost a native tile");
            NBTTagCompound nbt = tile.writeToNBT(new NBTTagCompound());
            int[] elapsed = nbt.getIntArray("Times"), end = nbt.getIntArray("EndTimes");
            require(elapsed.length == 2 && end.length == 2 && elapsed[0] == tile.elapsed(0) && end[0] == tile.end(0)
                    && elapsed[1] == tile.elapsed(1) && end[1] == tile.end(1), "Live/NBT timer mismatch");
            NBTTagCompound inventory = nbt.getCompoundTag("Items");
            require(inventory.getInteger("Size") == TileBreeder.SLOTS, "Wrong NBT inventory size");
            NBTTagList stacks = inventory.getTagList("Items", 10);
            ItemStack[] saved = new ItemStack[TileBreeder.SLOTS];
            Arrays.fill(saved, ItemStack.EMPTY);
            for (int j = 0; j < stacks.tagCount(); j++) {
                NBTTagCompound item = stacks.getCompoundTagAt(j);
                int slot = item.getInteger("Slot");
                require(slot >= 0 && slot < saved.length && saved[slot].isEmpty(), "Invalid or duplicate NBT slot");
                saved[slot] = new ItemStack(item);
                require(!saved[slot].isEmpty(), "Saved an empty stack");
            }
            String[] slots = new String[saved.length];
            for (int j = 0; j < saved.length; j++) {
                require(ItemStack.areItemStacksEqual(saved[j], tile.items().getStackInSlot(j)), "Live/NBT inventory mismatch " + j);
                ItemStack s = saved[j];
                slots[j] = s.isEmpty() ? "-" : s.getItem().getRegistryName() + "@" + s.getItemDamage() + "*" + s.getCount()
                        + "#" + (s.hasTagCompound() ? s.getTagCompound().toString() : "~");
            }
            row(phase, tick, LANES[i], elapsed[0], end[0], elapsed[1], end[1], String.join(",", slots));
        }
        progress = TRACE.toString();
    }

    private static void row(Object... columns) {
        for (int i = 0; i < columns.length; i++) {
            if (i != 0) TRACE.append('\t');
            TRACE.append(columns[i]);
        }
        TRACE.append('\n');
    }

    private static Path ownedProfile(Minecraft mc) throws Exception {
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

    private static void validateMods() throws Exception {
        ModContainer ffd = ffd(), port = Loader.instance().getIndexedModList().get("resourcefulbees");
        Path mods = profile.resolve("mods");
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && ffd != null && "1.7.1".equals(ffd.getVersion()) && port != null
                && ffd.getSource().toPath().toRealPath().equals(mods.resolve("farmers-future-delight-9983436.jar").toRealPath())
                && port.getSource().toPath().toRealPath().equals(mods.resolve("resourcefulbees-port.jar").toRealPath()), "Wrong runtime mod sources");
    }

    private static void finish(Minecraft mc, String verdict) {
        finished = true;
        try {
            Files.write(profile.resolve("breeder-difference.tsv"), progress.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("breeder-difference-result.txt"), (verdict + "\t" + RUN + "\n").getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
        } catch (Exception ex) {
            FMLLog.log.error("[breeder difference] evidence write failed", ex);
        } finally { mc.shutdown(); }
    }

    private static void require(boolean ok, String error) { if (!ok) throw new IllegalStateException(error); }
}
