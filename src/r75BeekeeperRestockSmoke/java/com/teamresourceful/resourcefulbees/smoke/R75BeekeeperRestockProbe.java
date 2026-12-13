package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.GameType;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerHomes;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRoutines;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Cold Anvil witness. Same code in both arms; the arm label never changes game state. */
@Mod(modid = "r75beekeeperprobe", name = "R75 Beekeeper Restock Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class R75BeekeeperRestockProbe {
    static final String WORLD = "R75BeekeeperRestock";
    static final String PLAYER = "R75BeeProbe";
    static final long SEED = 9963505L;
    static final long IDLE_TIME = 1000L;
    static final long WORK_TIME = 4000L;
    static final long AGE_LIMIT = 12000L;
    static final int COOLDOWN = 300;
    static final int EARLY_WINDOW = 20;
    static final double WORK_RADIUS_SQ = 1.73D * 1.73D;
    static final String MODERN = "farmers_future_delight:modern_trades";
    static final String WORK_CHECK = "lastWorkCheck";
    static final String BINDING = "farmers_future_delight:workstation_binding";
    static final String WORKED = FFDVillagerRestocking.LAST_WORKED_TAG;
    static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees:beekeeper");
    static final ResourceLocation NEST = new ResourceLocation("resourcefulbees:nest/oak/1");
    private static final String SCHEMA = "r75-beekeeper-restock/v1";
    private static final ResourceLocation BOTTLE_FILL = new ResourceLocation("minecraft:item.bottle.fill");

    private String runId;
    private String arm;
    private String phase;
    private Path profile;
    private Path save;
    private long deadline;
    private volatile boolean launched;
    private volatile boolean checkpointReady;
    private volatile boolean closingWriter;
    private volatile boolean finished;
    private volatile String stage = "startup";
    private volatile R75BeekeeperTradeChecks trades;
    private final JsonObject evidence = new JsonObject();
    private JsonObject disk;
    private JsonObject saved;
    private long savedTime;
    private long savedCheck;
    private long savedWorked;
    private int waxRow;
    private BlockPos station;
    private UUID villagerId;
    private EntityVillager villager;
    private SoundTrace audio;
    private final JsonArray ticks = new JsonArray();
    private long observedUpdate = -1;
    private boolean eligible;
    private boolean capturedSave;

    @Mod.EventHandler public void init(FMLInitializationEvent event) throws IOException {
        profile = Minecraft.getMinecraft().mcDataDir.toPath();
        Path request = profile.resolve(".r75-beekeeper-request");
        if (!Files.isRegularFile(request)) return;
        String[] fields = new String(Files.readAllBytes(request), StandardCharsets.US_ASCII).trim().split(" ", -1);
        require(fields.length == 3 && fields[0].matches("[0-9a-f]{32}")
                && ("A".equals(fields[1]) || "B".equals(fields[1]))
                && ("write".equals(fields[2]) || "read".equals(fields[2])), "Invalid R75 request");
        runId = fields[0]; arm = fields[1]; phase = fields[2];
        save = profile.resolve("saves").resolve(WORLD);
        deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || closingWriter) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (finished) {
            MinecraftForge.EVENT_BUS.unregister(this);
            mc.shutdown();
            return;
        }
        try {
            require(System.nanoTime() - deadline < 0, "Client deadline exceeded");
            if (!launched && mc.currentScreen instanceof GuiMainMenu) {
                checkRuntime();
                if (writer()) require(!Files.exists(save), "The writer requires a new world");
                else prepareColdRead();
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                stage = "launch-integrated-" + phase;
                launched = true;
                mc.launchIntegratedServer(WORLD, WORLD, writer()
                        ? new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT) : null);
            } else if (writer() && checkpointReady && mc.player != null) {
                stage = "normal-integrated-save";
                closingWriter = true;
                // Native client cleanup disconnects and waits for the integrated server to flush Anvil.
                mc.shutdown();
            } else if (launched) {
                if (mc.world != null && mc.currentScreen instanceof GuiIngameMenu) mc.displayGuiScreen(null);
                R75BeekeeperTradeChecks liveTrades = trades;
                if (liveTrades != null) liveTrades.observe(mc);
            }
        } catch (RuntimeException | IOException failure) { finish("FAIL", failure); }
    }

    private void checkRuntime() {
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        ModContainer port = Loader.instance().getIndexedModList().get("resourcefulbees");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && FFDConfig.modernVillagerSystem
                && "farmers-future-delight-9983436.jar".equals(ffd.getSource().getName())
                && "14.23.5.2859".equals(ForgeVersion.getVersion()) && port != null
                && "resourcefulbees-port.jar".equals(port.getSource().getName())
                && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong pinned Forge/FFD/Java/port runtime");
        evidence.addProperty("forge", ForgeVersion.getVersion());
        evidence.addProperty("ffd", ffd.getVersion());
        evidence.addProperty("java", System.getProperty("java.version"));
        evidence.addProperty("jvm_start_ms", ManagementFactory.getRuntimeMXBean().getStartTime());
    }

    private void prepareColdRead() throws IOException {
        stage = "inspect-writer-anvil";
        Path report = profile.resolve("r75-beekeeper-write.json");
        JsonObject writer = new JsonParser().parse(new String(Files.readAllBytes(report), StandardCharsets.UTF_8)).getAsJsonObject();
        require(SCHEMA.equals(writer.get("schema").getAsString()) && "PASS".equals(writer.get("status").getAsString())
                && runId.equals(writer.get("run_id").getAsString()) && arm.equals(writer.get("arm").getAsString())
                && "write".equals(writer.get("phase").getAsString()), "Writer report is not this arm and run");
        saved = writer.getAsJsonObject("saved");
        savedTime = writer.get("save_tick").getAsLong();
        villagerId = UUID.fromString(writer.get("villager").getAsString());
        station = R75Anvil.position(writer.getAsJsonArray("site"));
        waxRow = writer.get("wax_row").getAsInt();
        disk = R75Anvil.inspect(save, writer);
        require(disk.get("state").equals(saved) && disk.get("tick").getAsLong() == savedTime,
                "Raw Anvil checkpoint differs from the writer at shutdown");
        NBTTagCompound level = R75Anvil.level(save);
        require(level.getLong("RandomSeed") == SEED && level.getLong("DayTime") == IDLE_TIME, "Wrong cold-save seed or daytime");
        savedCheck = writer.get("warm_tick").getAsLong();
        savedWorked = savedCheck;
        require(savedCheck >= COOLDOWN && savedTime < AGE_LIMIT && savedTime + EARLY_WINDOW < savedCheck + COOLDOWN,
                "Too little of the persisted cooldown remains for the early comparison");
        evidence.add("anvil", disk);
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (!launched || finished || closingWriter || !(event.world instanceof WorldServer) || event.world.provider.getDimension() != 0
                || event.world.getMinecraftServer().isDedicatedServer()) return;
        WorldServer server = (WorldServer) event.world;
        try {
            require(WORLD.equals(event.world.getWorldInfo().getWorldName()), "Wrong integrated world");
            if (writer()) {
                if (event.phase != TickEvent.Phase.END || checkpointReady) return;
                EntityPlayerMP player = server.getMinecraftServer().getPlayerList().getPlayerByUsername(PLAYER);
                if (player == null || player.world != server) return;
                stage = "native-claim-warm-work-paid-gui-sales";
                if (trades == null) trades = new R75BeekeeperTradeChecks(server, player);
                if (trades.tick(server, player, evidence)) checkpointReady = true;
            } else if (event.phase == TickEvent.Phase.START && villager == null) {
                startColdWorld(server);
            } else if (event.phase == TickEvent.Phase.END) {
                sampleColdWorld(server);
            }
        } catch (RuntimeException failure) { finish("FAIL", failure); }
    }

    private void startColdWorld(WorldServer server) {
        stage = "cold-join-before-native-work";
        World world = server;
        Entity entity = server.getEntityFromUuid(villagerId);
        require(entity instanceof EntityVillager && entity.ticksExisted == 0 && world.getTotalWorldTime() == savedTime
                && world.getWorldTime() == IDLE_TIME, "No unticked writer villager at the persisted level time");
        villager = (EntityVillager) entity;
        require(ownsSite(server, villager, station), "Cold villager lost its native nest binding or ticket");
        JsonObject reopened = state(villager);
        if ("B".equals(arm)) saved.getAsJsonObject("modern_trades").remove(WORK_CHECK);
        require(reopened.equals(saved), "Cold join changed the saved state beyond the arm's lastWorkCheck expectation");
        evidence.add("reopened", reopened);
        evidence.addProperty("entity_ticks_on_reopen", villager.ticksExisted);
        evidence.addProperty("enter_work_tick", savedTime);
        evidence.add("ticks", ticks);
        audio = new SoundTrace(world, villager, station);
        world.addEventListener(audio);
        world.setWorldTime(WORK_TIME); // Do not change total age, RNG, offers, or restock state.
        stage = "observe-native-cold-work";
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void observeEntityUpdate(LivingEvent.LivingUpdateEvent event) {
        if (writer() || finished || villager == null || event.getEntityLiving() != villager) return;
        World world = villager.world;
        observedUpdate = world.getTotalWorldTime();
        eligible = villager.isEntityAlive() && !villager.isTrading() && !villager.isBeingRidden()
                && !villager.isChild() && !FFDVillagerHomes.isSleeping(villager) && !FFDVillagerRoutines.isPanicking(villager)
                && world.isBlockLoaded(station) && villager.getDistanceSqToCenter(station) < WORK_RADIUS_SQ;
    }

    private void sampleColdWorld(WorldServer server) {
        World world = server;
        long now = world.getTotalWorldTime(), day = Math.floorMod(world.getWorldTime(), 24000L);
        require(now == savedTime + ticks.size() + 1 && now < AGE_LIMIT && day >= 2000 && day < 9000,
                "Non-contiguous or out-of-window native work tick");
        require(observedUpdate == now && ownsSite(server, villager, station), "No ordinary entity tick with the saved ticket");
        MerchantRecipeList offers = villager.getRecipes(null);
        require(R75BeekeeperTradeChecks.waxRow(offers) == waxRow, "The novice quote order changed");
        int uses = offers.get(waxRow).getToolUses();
        long worked = lastWorked(villager);
        long check = modern(villager).getLong(WORK_CHECK);
        JsonObject row = new JsonObject();
        row.addProperty("tick", now);
        row.addProperty("day_time", day);
        row.addProperty("eligible", eligible);
        row.addProperty("uses", uses);
        row.addProperty("last_worked", worked);
        row.addProperty("last_work_check", check);
        row.addProperty("sounds", audio.count);
        ticks.add(row);
        long boundary = savedCheck + COOLDOWN;
        if ("B".equals(arm)) require(eligible && now < boundary && ticks.size() <= EARLY_WINDOW,
                "Early window is not a run of eligible ticks before the retained boundary");
        if (uses == 0) {
            require(eligible && ("B".equals(arm) || now >= boundary) && worked == now && check == now && audio.count == 1,
                    "Restock did not come from this arm's native scheduled work");
            evidence.add("restocked", state(villager));
            evidence.add("work_sound", audio.evidence());
            finish("PASS", null);
        } else {
            require(uses == 3 && worked == savedWorked && audio.count == 0 && check == ("A".equals(arm) ? savedCheck : 0L),
                    "Work check or ledger changed without the expected native restock");
            if ("B".equals(arm) && ticks.size() == EARLY_WINDOW) finish("INCONCLUSIVE", null);
            else require(now < boundary + COOLDOWN, "Control did not restock at or after the 300-tick boundary");
        }
    }

    @SubscribeEvent public void captureNormalSave(WorldEvent.Unload event) {
        if (!closingWriter || finished || !(event.getWorld() instanceof WorldServer)
                || event.getWorld().provider.getDimension() != 0) return;
        WorldServer server = (WorldServer) event.getWorld();
        try {
            long now = event.getWorld().getTotalWorldTime();
            EntityVillager source = trades.villager;
            require(ownsSite(server, source, trades.station) && source.isEntityAlive() && !source.isTrading()
                    && event.getWorld().getWorldTime() == IDLE_TIME, "Closed-session writer state changed during shutdown");
            require(lastWorked(source) == modern(source).getLong(WORK_CHECK) && now < AGE_LIMIT
                    && now + EARLY_WINDOW < lastWorked(source) + COOLDOWN, "Shutdown missed the recent work check");
            evidence.addProperty("save_tick", now);
            evidence.addProperty("warm_tick", lastWorked(source));
            evidence.addProperty("villager", source.getUniqueID().toString());
            evidence.add("site", R75Anvil.position(trades.station));
            evidence.add("entity_pos", R75Anvil.position(source.getPosition()));
            evidence.add("saved", state(source));
            capturedSave = true;
        } catch (RuntimeException failure) { finish("FAIL", failure); }
    }

    @Mod.EventHandler public void afterVanillaStop(FMLServerStoppedEvent event) {
        if (!closingWriter || finished) return;
        try {
            require(capturedSave, "Integrated shutdown did not unload the saved world");
            JsonObject onDisk = R75Anvil.inspect(save, evidence);
            require(onDisk.get("state").equals(evidence.get("saved")) && onDisk.get("tick").equals(evidence.get("save_tick")),
                    "Normal integrated stop did not persist the post-sale witness");
            evidence.add("anvil", onDisk);
            evidence.addProperty("vanilla_stop_observed", true);
            finish("PASS", null);
        } catch (RuntimeException | IOException failure) { finish("FAIL", failure); }
    }

    private synchronized void finish(String status, Exception failure) {
        if (finished) return;
        JsonObject result = failure == null ? evidence : new JsonObject();
        result.addProperty("schema", SCHEMA);
        result.addProperty("phase", phase);
        result.addProperty("arm", arm);
        result.addProperty("run_id", runId);
        result.addProperty("status", status);
        if (failure != null) {
            result.addProperty("stage", stage);
            result.addProperty("error", failure.toString());
            FMLLog.log.error("[r75 beekeeper] failed at " + stage, failure);
        }
        try {
            Files.write(profile.resolve("r75-beekeeper-" + phase + ".json"), (result + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) { FMLLog.log.error("[r75 beekeeper] could not write proof", ex); }
        finished = true;
    }

    private boolean writer() { return "write".equals(phase); }

    static JsonObject state(EntityVillager source) { return R75Anvil.state(source.writeToNBT(new NBTTagCompound())); }
    static NBTTagCompound modern(EntityVillager source) { return source.getEntityData().getCompoundTag(MODERN); }
    static long lastWorked(EntityVillager source) { return source.getEntityData().getLong(WORKED); }

    static boolean ownsSite(WorldServer server, EntityVillager source, BlockPos site) {
        World world = server;
        if (!BEEKEEPER.equals(source.getProfessionForge().getRegistryName())
                || !"beekeeper".equals(FFDProfessionWorkstations.getCareerName(source))
                || FFDProfessionWorkstations.isProfessionUnassigned(source)
                || !site.equals(FFDWorkstationLifecycle.getWorkstation(source)) || !world.isBlockLoaded(site)
                || !NEST.equals(world.getBlockState(site).getBlock().getRegistryName())) return false;
        FFDWorkstationData tickets = FFDWorkstationData.get(server);
        return tickets.isClaimed(site) && !tickets.isClaimedByOther(site, source.getUniqueID());
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    static final class SoundTrace implements IWorldEventListener {
        private final World world;
        private final EntityVillager source;
        private final BlockPos site;
        long tick;
        int count;
        private double distance;
        private float volume;
        private float pitch;
        private String category;

        SoundTrace(World world, EntityVillager source, BlockPos site) {
            this.world = world; this.source = source; this.site = site;
        }

        JsonObject evidence() {
            JsonObject record = new JsonObject();
            record.addProperty("id", BOTTLE_FILL.toString());
            record.addProperty("tick", tick);
            record.addProperty("count", count);
            record.addProperty("villager", source.getUniqueID().toString());
            record.add("site", R75Anvil.position(site));
            record.addProperty("distance_sq", distance);
            record.addProperty("volume", volume);
            record.addProperty("pitch", pitch);
            record.addProperty("category", category);
            return record;
        }

        @Override public void playSoundToAllNearExcept(EntityPlayer except, SoundEvent sound, SoundCategory kind,
                                                       double x, double y, double z, float volume, float pitch) {
            if (!BOTTLE_FILL.equals(sound.getRegistryName()) || source.posX != x || source.posY != y || source.posZ != z) return;
            tick = world.getTotalWorldTime();
            count++;
            distance = source.getDistanceSqToCenter(site);
            category = kind.getName();
            this.volume = volume;
            this.pitch = pitch;
        }

        @Override public void notifyBlockUpdate(World w, BlockPos p, IBlockState old, IBlockState state, int flags) {}
        @Override public void notifyLightSet(BlockPos p) {}
        @Override public void markBlockRangeForRenderUpdate(int x0, int y0, int z0, int x1, int y1, int z1) {}
        @Override public void playRecord(SoundEvent sound, BlockPos p) {}
        @Override public void spawnParticle(int id, boolean ignore, double x, double y, double z, double dx, double dy, double dz, int... p) {}
        @Override public void spawnParticle(int id, boolean ignore, boolean minimum, double x, double y, double z, double dx, double dy, double dz, int... p) {}
        @Override public void onEntityAdded(Entity entity) {}
        @Override public void onEntityRemoved(Entity entity) {}
        @Override public void broadcastSound(int id, BlockPos p, int data) {}
        @Override public void playEvent(EntityPlayer player, int type, BlockPos p, int data) {}
        @Override public void sendBlockBreakProgress(int breaker, BlockPos p, int progress) {}
    }
}
