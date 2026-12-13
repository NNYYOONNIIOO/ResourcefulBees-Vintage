package local.rb112.r88cold;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.registries.ForgeRegistry;

import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Read the owned save. Never stage a pack, run /reload, recreate a tile, or force a chunk. */
@Mod(modid = R88Reader.MOD, name = "RB R88 Data Cold Reopen", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1];required-after:rbr81datasmoke")
@Mod.EventBusSubscriber(modid = R88Reader.MOD, value = Side.CLIENT)
public final class R88Reader {
    static final String MOD = "rbr88datacoldreopen";
    private static final String KEY = "rb.r88Cold.", RUN = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r81-data", WORKER = "resourcefulbees:r81_comb_worker_bee";
    private static final BlockPos NEST = new BlockPos(-146, 65, -106);
    private enum Phase { MENU, JOIN, SAMPLE, STOP, DONE }
    private static Phase phase = Phase.MENU; // only the client thread
    private static volatile Path profile;
    private static IntegratedServer server;
    private static long deadline;
    private static volatile JsonObject loaded, sampled;
    private static volatile Throwable failure;
    private static volatile boolean closing;
    private static volatile int saves;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == Phase.STOP) {
                if (server != null && !server.isServerStopped()) return;
                mc.loadWorld(null);
                mc.displayGuiScreen(new GuiMainMenu());
                finish(mc, mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning());
            } else if (phase == Phase.MENU) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                profile = leasedProfile(mc);
                require("14.23.5.2859".equals(ForgeVersion.getVersion()), "wrong Forge");
                checkMod("resourcefulbees", "resourcefulbees-port.jar", null);
                checkMod("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
                checkMod("rbr81datasmoke", "rb-r81-data-srg.jar", "1");
                checkMod(MOD, "rb-r88-data-cold-srg.jar", "1");
                mc.gameSettings.pauseOnLostFocus = false;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
                phase = Phase.JOIN;
                // Existing saves only: do not supply settings that could create a fresh world.
                mc.launchIntegratedServer(WORLD, WORLD, null);
            } else {
                require(System.nanoTime() < deadline, "timeout in " + phase);
                if (failure != null || sampled != null) {
                    stop(mc);
                } else if (phase == Phase.JOIN && mc.player != null && mc.player.ticksExisted > 20
                        && mc.world != null && mc.getConnection() != null) {
                    server = mc.getIntegratedServer();
                    require(server != null && mc.getConnection().getNetworkManager().isLocalChannel()
                            && !mc.player.isCreative() && !mc.player.isSpectator(), "not the integrated survival client");
                    UUID owner = mc.player.getUniqueID();
                    phase = Phase.SAMPLE;
                    server.addScheduledTask(() -> {
                        try { sampled = observe(server, owner); }
                        catch (Throwable error) { failure = error; }
                    });
                }
            }
        } catch (Throwable error) {
            failure = error;
            if (profile == null) phase = Phase.DONE; // Never close a foreign client.
            else if (phase == Phase.STOP) finish(mc, false);
            else stop(mc);
        }
    }

    @SubscribeEvent public static void chunkLoaded(ChunkEvent.Load event) {
        if (profile == null || loaded != null || !(event.getWorld() instanceof WorldServer)) return;
        WorldServer world = (WorldServer) event.getWorld();
        Chunk chunk = event.getChunk();
        if (world.provider.getDimension() != 0 || chunk.x != (NEST.getX() >> 4) || chunk.z != (NEST.getZ() >> 4)) return;
        try {
            IntegratedServer current = ownedWorld(world);
            require(current.getTickCounter() == 0 && world.getChunkProvider().getLoadedChunk(chunk.x, chunk.z) == chunk,
                    "target nest was not read from its native pre-tick loaded chunk");
            TileEntity tile = chunk.getTileEntityMap().get(NEST); // No create-on-miss.
            require(tile instanceof TileResourcefulNest, "saved spruce nest tile is absent");
            IBlockState state = chunk.getBlockState(NEST);
            Block block = state.getBlock();
            NBTTagCompound tag = tile.writeToNBT(new NBTTagCompound());
            NBTTagList bees = tag.getTagList("Bees", 10);
            require(bees.tagCount() == 1 && tag.hasKey("Honeycombs", 9), "missing saved occupant or comb list");
            NBTTagCompound bee = bees.getCompoundTagAt(0);
            require(bee.hasKey("MinOccupationTicks", 3) && bee.hasKey("TicksInHive", 3), "missing saved hive timer");
            JsonObject nest = new JsonObject();
            nest.add("pos", position(tile.getPos()));
            nest.addProperty("tile", tag.getString("id"));
            nest.addProperty("block", block.getRegistryName().toString());
            nest.addProperty("block_id", Block.getIdFromBlock(block));
            nest.addProperty("meta", block.getMetaFromState(state));
            nest.addProperty("bee", bee.getCompoundTag("EntityData").getString("id"));
            nest.addProperty("count", bees.tagCount());
            nest.addProperty("combs", tag.getTagList("Honeycombs", 10).tagCount());
            nest.addProperty("min_ticks", bee.getInteger("MinOccupationTicks"));
            nest.addProperty("ticks", bee.getInteger("TicksInHive"));
            JsonObject load = new JsonObject();
            load.addProperty("server_tick", current.getTickCounter());
            load.addProperty("world_time", world.getTotalWorldTime());
            load.add("nest", nest);
            loaded = load;
        } catch (Throwable error) { failure = error; }
    }

    private static JsonObject observe(IntegratedServer current, UUID owner) throws Exception {
        WorldServer world = current.getWorld(0);
        EntityPlayerMP player = current.getPlayerList().getPlayerByUUID(owner);
        require(ownedWorld(world) == current && player != null && player.world == world && loaded != null,
                "not the joined saved Overworld, or native tile load was not witnessed");
        require(current.getTickCounter() > 0, "startup snapshot alone is not a reader result");
        BlockPos pos = world.getSpawnPoint();
        require(world.isBlockLoaded(pos), "refused to generate or load the spawn-site chunk");
        EnumCreatureType type = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
        Biome biome = world.getBiome(pos);
        require(ForgeRegistries.BIOMES.getValue(biome.getRegistryName()) == biome, "unregistered spawn-site biome");
        List<Biome.SpawnListEntry> nativeRows = world.getChunkProvider().getPossibleCreatures(type, pos);
        JsonArray before = rows(nativeRows);
        require(before.equals(rows(biome.getSpawnableList(type))), "provider pool differs from raw biome pool");
        List<Biome.SpawnListEntry> forge = ForgeEventFactory.getPotentialSpawns(world, type, pos, nativeRows);
        require(forge != null, "Forge cancelled candidate query");
        JsonObject site = new JsonObject();
        site.add("pos", position(pos));
        site.addProperty("biome", biome.getRegistryName().toString());
        site.add("native", before);
        site.add("forge", rows(forge));
        Biome.SpawnListEntry ender = row(forge, "resourcefulbees:ender_bee");
        Biome.SpawnListEntry rawCoal = row(nativeRows, "resourcefulbees:coal_bee");

        JsonObject registry = new JsonObject();
        for (String name : new String[] {"resourcefulbees:nest/spruce/1", "resourcefulbees:r81_lane_comb_honeycomb_block",
                "resourcefulbees:r81_lane_default_honey_block"}) {
            ResourceLocation key = new ResourceLocation(name);
            require(ForgeRegistries.BLOCKS.containsKey(key), "missing block " + key);
            registry.addProperty(name, Block.getIdFromBlock(ForgeRegistries.BLOCKS.getValue(key)));
        }
        for (String name : new String[] {"resourcefulbees:r81_lane_comb_honeycomb", "resourcefulbees:r81_lane_effect_honey_bottle"}) {
            ResourceLocation key = new ResourceLocation(name);
            require(ForgeRegistries.ITEMS.containsKey(key), "missing item " + key);
            registry.addProperty(name, Item.getIdFromItem(ForgeRegistries.ITEMS.getValue(key)));
        }
        EntityEntry worker = ForgeRegistries.ENTITIES.getValue(new ResourceLocation(WORKER));
        require(worker != null && EntityResourcefulBee.class.isAssignableFrom(worker.getEntityClass())
                && WORKER.equals(String.valueOf(EntityList.getKey(worker.getEntityClass()))), "missing configured worker entity");
        registry.addProperty(WORKER, ((ForgeRegistry<EntityEntry>) ForgeRegistries.ENTITIES).getID(worker));

        JsonObject proof = new JsonObject();
        proof.addProperty("world", current.getFolderName());
        proof.addProperty("seed", world.getSeed());
        proof.addProperty("player", player.getUniqueID().toString());
        proof.addProperty("transport", "integrated-local");
        proof.addProperty("tick", current.getTickCounter());
        proof.addProperty("world_time", world.getTotalWorldTime());
        proof.addProperty("worker", worker.getRegistryName().toString());
        proof.addProperty("ender_admitted", ender != null && world.canCreatureTypeSpawnHere(type, ender, pos));
        proof.addProperty("raw_coal_blocked", rawCoal != null && !world.canCreatureTypeSpawnHere(type, rawCoal, pos));
        require(before.equals(rows(world.getChunkProvider().getPossibleCreatures(type, pos))), "candidate hook mutated the raw pool");
        proof.add("registry", registry);
        proof.add("site", site);
        proof.add("load", loaded);
        return proof;
    }

    private static IntegratedServer ownedWorld(WorldServer world) throws Exception {
        require(world != null && !world.isRemote && world.provider.getDimension() == 0 && world.isCallingFromMinecraftThread()
                && world.getMinecraftServer() instanceof IntegratedServer && WORLD.equals(world.getMinecraftServer().getFolderName())
                && world.getSaveHandler().getWorldDirectory().toPath().toRealPath().equals(profile.resolve("saves").resolve(WORLD)),
                "not the leased Overworld/server thread");
        return (IntegratedServer) world.getMinecraftServer();
    }

    private static JsonArray rows(List<Biome.SpawnListEntry> entries) {
        JsonArray result = new JsonArray();
        for (Biome.SpawnListEntry entry : entries) {
            JsonArray row = new JsonArray();
            row.add(EntityList.getKey(entry.entityClass).toString());
            row.add(entry.itemWeight);
            row.add(entry.minGroupCount);
            row.add(entry.maxGroupCount);
            result.add(row);
        }
        return result;
    }

    private static Biome.SpawnListEntry row(List<Biome.SpawnListEntry> entries, String id) {
        return entries.stream().filter(e -> id.equals(String.valueOf(EntityList.getKey(e.entityClass)))).findFirst().orElse(null);
    }

    private static JsonArray position(BlockPos pos) {
        JsonArray json = new JsonArray();
        json.add(pos.getX()); json.add(pos.getY()); json.add(pos.getZ());
        return json;
    }

    private static Path leasedProfile(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty(KEY + "profile", "");
        Path marker = path.resolve(".rb-r88-cold");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && !Boolean.getBoolean("rb.r81Data.enabled")
                && RUN.matches("[0-9a-f]{32}") && !expected.isEmpty() && path.equals(Paths.get(expected).toRealPath())
                && path.endsWith(Paths.get("rb-active-instance", "client")) && Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                && Files.size(marker) == 33 && (RUN + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)),
                "missing private reader lease or frozen writer enabled");
        Path world = path.resolve("saves").resolve(WORLD), packs = world.resolve("datapacks");
        require(world.toRealPath().equals(world) && packs.toRealPath().equals(packs)
                && Files.isRegularFile(world.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS), "expected an existing private save");
        try (Stream<Path> files = Files.list(packs)) {
            List<String> names = files.map(p -> p.getFileName().toString()).sorted().collect(Collectors.toList());
            require(names.size() == 2 && names.get(0).equals("00-r81-baseline.zip") && names.get(1).equals("10-r81-accepted.zip")
                    && names.stream().allMatch(n -> Files.isRegularFile(packs.resolve(n), LinkOption.NOFOLLOW_LINKS)), "unsafe cold-start pack set");
        }
        return path;
    }

    private static void checkMod(String id, String file, String version) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().toPath().toRealPath().equals(profile.resolve("mods").resolve(file).toRealPath()), "wrong loaded mod " + id);
    }

    private static void stop(Minecraft mc) {
        phase = Phase.STOP;
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc, false); return; }
        mc.displayGuiScreen(null);
        server.addScheduledTask(() -> { closing = true; server.initiateShutdown(); });
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (closing && server != null && event.getWorld() == server.getWorld(0)) saves++;
    }

    private static void finish(Minecraft mc, boolean detached) {
        phase = Phase.DONE;
        JsonObject result = sampled == null ? new JsonObject() : sampled;
        boolean complete = failure == null && sampled != null && detached && saves > 0;
        RuntimeMXBean jvm = ManagementFactory.getRuntimeMXBean();
        result.addProperty("schema", "rb-r88-data-cold-reopen/v1");
        result.addProperty("run", RUN);
        result.addProperty("jvm", jvm.getName());
        result.addProperty("jvm_start_ms", jvm.getStartTime());
        result.addProperty("forge", ForgeVersion.getVersion());
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        if (ffd != null) result.addProperty("ffd", ffd.getVersion());
        result.addProperty("status", complete ? "COMPLETE" : "FAIL");
        result.addProperty("detached", detached);
        result.addProperty("saves", saves);
        if (!complete) result.addProperty("error", failure == null ? "missing read/close/save" : failure.toString());
        try {
            Files.write(profile.resolve("r88-cold-trace.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(result) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception error) { FMLLog.log.error("Could not preserve R88 reader evidence", error); }
        mc.shutdown();
    }

    private static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("R88 reader: " + detail);
    }
}
