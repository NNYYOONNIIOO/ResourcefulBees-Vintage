package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.MinecraftException;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.*;

@Mod(modid = "rbnaturaloffspringpersistence", name = "RB Natural Offspring Persistence Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
public final class NaturalOffspringPersistenceProbe {
    private static final String PREFIX = "resourcefulbees.smoke.naturalOffspringPersistence.";
    private static final String WORLD = "RBNaturalOffspringPersistence";
    private static final String MARKER = ".rb-natural-offspring-persistence";
    private static final long SEED = 9963505L;
    private static final String INTERRUPT_TICKET = ".rb-offspring-await-interrupt";
    private static final long BIRTH_LIMIT = 126, BEFORE_SAVE = 24, ARM_CONTROLS = 8, AFTER_REOPEN = 32;
    private static final int LOVE_START = 600, COAL_FEEDS = 4, SKELETON_FEEDS = 8, WITHER_FEEDS = 12;
    private static final Set<String> PARENTS = new HashSet<>(Arrays.asList(COAL, SKELETON));
    private static final Set<String> WITH_CONTROLS = new HashSet<>(Arrays.asList(COAL, SKELETON, WITHER, PARTIAL_COAL, LOVE_WITHER));
    private static final Gson JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();

    private final Report report = new Report();
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(
            report.lifecycle && "reopen".equals(report.phase) ? 355 : 180);
    private volatile boolean launched, ready, waitingForLifecycleClient, clientControlsObserved, clientSawJuvenile;
    private boolean armed, finished, reading, explicitSaving;
    private Path profile, save;
    private EntityPlayerMP feeder;
    private BlockPos base;
    private final Map<String, String> roles = new TreeMap<>();
    private EntityResourcefulBee coal, skeleton, newborn;
    private Report writer;
    private DespawnWitness despawnWitness;
    private AgeWitness ageWitness;
    private GrowthFeedbackWitness growthWitness;
    private AgeLockWitness ageLockWitness;
    private StorageClockWitness storageClockWitness;
    private FlightCornerWitness flightCornerWitness;
    private FlightStepWitness flightStepWitness;
    private FlightNavigationWitness flightNavigationWitness;
    private FlightClockWitness flightClockWitness;
    private FlightWorldUpdateWitness flightWorldUpdateWitness;
    private PollinationApproachWitness pollinationApproachWitness;
    private PollinationClockWitness pollinationClockWitness;
    private LifecycleWitness lifecycleWitness;
    private CourierClockWitness courierClockWitness;
    private long readWaitSince = -1L;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (report.phase != null) {
            report.ffdVersion = Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion();
            MinecraftForge.EVENT_BUS.register(this);
        }
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if ((ready || waitingForLifecycleClient) && report.error == null) {
                if (report.controls && !clientControlsObserved) clientControlsObserved = observeClientFeeds(client);
                if (waitingForLifecycleClient) observeLifecycleClient(client, ready);
            }
            if (ready && (report.error != null || ((!report.controls || clientControlsObserved)
                    && (!reading || !report.lifecycle || report.lifecycleClientAdult != null)))) {
                finish(client);
            } else if (System.nanoTime() - deadline >= 0) {
                if (ready) throw new IllegalStateException("Client never received the required tracked bee data");
                throw new IllegalStateException("Wall-clock timeout waiting for " + report.phase + " phase");
            } else if (!launched && client.currentScreen instanceof GuiMainMenu) {
                launch(client);
            } else if (client.world != null && client.currentScreen instanceof GuiIngameMenu) {
                client.displayGuiScreen(null);
            }
        } catch (IOException | RuntimeException | LinkageError error) {
            fail(error);
            finish(client);
        }
    }

    private boolean observeClientFeeds(Minecraft client) {
        if (client.world == null) return false;
        // A volatile server flag was set after both controls were sampled. Use UUIDs only to find
        // the corresponding network-spawned entities; the observed numbers come from the client.
        BroodSnapshot expected = reading ? report.readAfter : report.explicitSave;
        String partial = expected.bees.get(PARTIAL_COAL).uuid;
        String love = expected.bees.get(LOVE_WITHER).uuid;
        report.clientFeeds.clear();
        for (Entity entity : client.world.loadedEntityList) {
            if (!(entity instanceof EntityResourcefulBee)) continue;
            String uuid = entity.getUniqueID().toString();
            String role = partial.equals(uuid) ? PARTIAL_COAL : love.equals(uuid) ? LOVE_WITHER : null;
            if (role != null) report.clientFeeds.put(role, ((EntityResourcefulBee) entity).getFeedCount());
        }
        return Integer.valueOf(3).equals(report.clientFeeds.get(PARTIAL_COAL))
                && Integer.valueOf(WITHER_FEEDS).equals(report.clientFeeds.get(LOVE_WITHER));
    }

    private void observeLifecycleClient(Minecraft client, boolean adult) {
        if (client.world == null || (adult ? report.lifecycleClientAdult != null : clientSawJuvenile)) return;
        String uuid = report.readAfter.bees.get(WITHER).uuid;
        for (Entity entity : client.world.loadedEntityList) {
            if (!(entity instanceof EntityResourcefulBee) || !uuid.equals(entity.getUniqueID().toString())
                    || entity.isDead || ((EntityResourcefulBee) entity).isChild() == adult) continue;
            LifecycleWitness.ClientSize size = new LifecycleWitness.ClientSize((EntityResourcefulBee) entity);
            if (adult) {
                LifecycleWitness.ClientSize juvenile = report.lifecycleClientJuvenile;
                require(juvenile != null && juvenile.child && !size.child
                                && Math.abs(size.width - 2F * juvenile.width) < 1.0E-5F
                                && Math.abs(size.height - 2F * juvenile.height) < 1.0E-5F,
                        "The tracked client did not resize the same bee after maturity");
                report.lifecycleClientAdult = size;
            } else {
                report.lifecycleClientJuvenile = size;
                clientSawJuvenile = true;
            }
            return;
        }
    }

    private void launch(Minecraft client) throws IOException {
        profile = client.mcDataDir.toPath().toRealPath();
        Path marker = profile.resolve(MARKER);
        if (report.runId == null || !report.runId.matches("[0-9a-f]{32}") || !Files.isRegularFile(marker)
                || !report.runId.equals(new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim())) {
            // Never touch a real profile, even if the SRG JAR was left in mods/ by mistake.
            finished = true;
            MinecraftForge.EVENT_BUS.unregister(this);
            FMLLog.log.error("[offspring persistence] Refusing to arm without the private profile marker");
            return;
        }
        require("write".equals(report.phase) || "reopen".equals(report.phase), "Unknown phase");
        require(!Files.exists(result(report.phase)), "Phase receipt already exists");
        armed = true;
        reading = "reopen".equals(report.phase);
        save = profile.resolve("saves").resolve(WORLD);
        report.savePath = save.toString();
        if (reading) {
            try (Reader input = Files.newBufferedReader(result("write"), StandardCharsets.UTF_8)) {
                writer = JSON.fromJson(input, Report.class);
            }
            require(writer != null && writer.passed && "write".equals(writer.phase)
                            && writer.interruptAfterFlush == report.interruptAfterFlush
                            && writer.interruptArmed == report.interruptAfterFlush
                            && writer.integratedServerStopped != writer.interruptArmed
                            && report.runId.equals(writer.runId) && report.savePath.equals(writer.savePath)
                            && report.controls == writer.controls && report.despawn == writer.despawn
                            && report.hurt == writer.hurt && report.age == writer.age
                            && report.growthParticles == writer.growthParticles && report.ageLock == writer.ageLock
                            && report.lifecycle == writer.lifecycle && report.ffdVersion.equals(writer.ffdVersion)
                            && report.storageClocks == writer.storageClocks && report.flightCorners == writer.flightCorners
                            && report.flightSteps == writer.flightSteps && report.flightNavigation == writer.flightNavigation
                            && report.flightNodeTypes == writer.flightNodeTypes && report.waterTravel == writer.waterTravel
                            && report.flightClocks == writer.flightClocks
                            && report.pollinationApproach == writer.pollinationApproach
                            && report.pollinationClocks == writer.pollinationClocks
                            && report.courierClock == writer.courierClock
                            && report.courierClock == (writer.courierAtSave != null)
                            && writer.explicitSaveEvents == 1
                            && writer.explicitSave != null && writer.explicitSave.bees.keySet().equals(savedRoles()),
                    "Reopen requires this run's completed writer receipt");
            // This receipt supplies expectations only; no test entity is created or restored by the probe.
            report.anvil = SavedBrood.inspect(save, WORLD, SEED, writer.explicitSave, writer.courierAtSave);
            if (report.courierClock) {
                courierClockWitness = new CourierClockWitness(report.anvil.courier);
                report.courierRelease = courierClockWitness.release;
            }
            require(!writer.interruptArmed || report.anvil.snapshot.worldTick == writer.explicitSave.worldTick,
                    "Interrupted writer's save was replaced after the explicit flush");
            roles.putAll(report.anvil.snapshot.rolesByUuid());
        } else {
            require(!Files.exists(save) && !Files.exists(result("reopen")),
                    "Write phase requires a fresh private profile");
        }
        client.gameSettings.pauseOnLostFocus = false;
        client.gameSettings.renderDistanceChunks = 4;
        launched = true;
        client.launchIntegratedServer(WORLD, WORLD, reading ? null
                : new WorldSettings(SEED, GameType.CREATIVE, false, false, WorldType.FLAT));
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !matches(event.world) || event.world.playerEntities.isEmpty()) return;
        WorldServer world = (WorldServer) event.world;
        try {
            require(world.getMinecraftServer() instanceof IntegratedServer && world.getSeed() == SEED
                            && save.toRealPath().equals(world.getSaveHandler().getWorldDirectory().toPath().toRealPath()),
                    "Not the expected private integrated world");
            EntityPlayerMP player = (EntityPlayerMP) world.playerEntities.get(0);
            if (reading) readTick(world, player);
            else writeTick(world, player);
        } catch (IOException | MinecraftException | RuntimeException | LinkageError error) {
            if (growthWitness != null) {
                try {
                    growthWitness.close();
                } catch (RuntimeException | LinkageError cleanup) {
                    error.addSuppressed(cleanup);
                }
            }
            if (lifecycleWitness != null) {
                try {
                    lifecycleWitness.restorePacing();
                } catch (RuntimeException | LinkageError cleanup) {
                    error.addSuppressed(cleanup);
                }
            }
            fail(error);
        }
    }

    private boolean matches(World world) {
        return launched && !ready && world instanceof WorldServer && world.provider.getDimension() == 0
                && WORLD.equals(world.getWorldInfo().getWorldName());
    }

    private void writeTick(WorldServer world, EntityPlayerMP player) throws IOException, MinecraftException {
        long tick = world.getTotalWorldTime();
        if (base == null) {
            feeder = player;
            report.playerUuid = player.getUniqueID().toString();
            BlockPos pen = new BlockPos(player.getPosition().getX(), 72, player.getPosition().getZ());
            base = prepareWorld(world, player, pen);
            if (report.age) {
                ageWitness = new AgeWitness(world, player, base);
                report.ageResult = ageWitness.report;
                return;
            }
        }
        if (ageWitness != null) {
            if (!ageWitness.observe(world, player)) return;
            ageWitness = null;
        }
        if (report.growthParticles && report.growthParticleResult == null) {
            report.growthParticleResult = new GrowthFeedbackWitness.Observed();
            growthWitness = new GrowthFeedbackWitness(world, player, base.add(0, 0, -26), report.growthParticleResult);
            return;
        }
        if (growthWitness != null) {
            if (!growthWitness.observe(world, player)) return;
            growthWitness = null;
        }
        if (report.ageLock && report.ageLockResult == null) {
            report.ageLockResult = new AgeLockWitness.Observed();
            ageLockWitness = new AgeLockWitness(world, player, base.add(0, 0, -34), report.ageLockResult);
            return;
        }
        if (ageLockWitness != null) {
            if (!ageLockWitness.observe(world, player)) return;
            ageLockWitness = null;
        }
        if (report.storageClocks && report.storageClockResult == null) {
            report.storageClockResult = new StorageClockWitness.Observed();
            storageClockWitness = new StorageClockWitness(world, player, base.add(-8, 0, -43), report.storageClockResult);
            return;
        }
        if (storageClockWitness != null) {
            if (!storageClockWitness.observe(world, player)) return;
            storageClockWitness = null;
        }
        if (report.flightCorners && report.flightCornerResults.isEmpty() && flightCornerWitness == null) {
            flightCornerWitness = new FlightCornerWitness(world, base.add(16, 0, 0));
            return;
        }
        if (flightCornerWitness != null) {
            if (!flightCornerWitness.observe(world, report.flightCornerResults)) return;
            flightCornerWitness = null;
        }
        if (report.flightSteps && report.flightStepResults.isEmpty() && flightStepWitness == null) {
            flightStepWitness = new FlightStepWitness(world, base.add(16, 0, 12));
            return;
        }
        if (flightStepWitness != null) {
            if (!flightStepWitness.observe(world, report.flightStepResults)) return;
            flightStepWitness = null;
        }
        if (report.flightNodeTypes && report.flightNodeTypeResults.isEmpty()) {
            FlightNodeTypeWitness.observe(world, report.flightNodeTypeResults);
        }
        if (report.waterTravel && report.waterTravelResults.isEmpty()) {
            BeeWaterTravelWitness.observe(world, base.up(35), report.waterTravelResults);
        }
        if (report.flightNavigation && report.flightNavigationResults.isEmpty() && flightNavigationWitness == null) {
            flightNavigationWitness = new FlightNavigationWitness(world, base.add(15, 0, -23), report.flightNavigationResults);
            return;
        }
        if (flightNavigationWitness != null) {
            if (!flightNavigationWitness.observe(world)) return;
            flightNavigationWitness = null;
        }
        if (report.flightClocks && report.flightClockResults.isEmpty()) {
            if (tick <= 20L) return;
            flightClockWitness = new FlightClockWitness(world, base.up(50), report.flightClockResults);
            flightWorldUpdateWitness = new FlightWorldUpdateWitness(world, base.up(112), report.flightWorldUpdateResults);
            return;
        }
        // Advance both witnesses before waiting on either one.
        if (flightWorldUpdateWitness != null && flightWorldUpdateWitness.observe(world)) {
            flightWorldUpdateWitness = null;
        }
        if (flightClockWitness != null && flightClockWitness.observe(world)) {
            flightClockWitness = null;
        }
        if (flightWorldUpdateWitness != null || flightClockWitness != null) return;
        if (report.pollinationApproach && report.pollinationApproachResults.isEmpty()) {
            pollinationApproachWitness = new PollinationApproachWitness(world, base.up(94), report.pollinationApproachResults);
            return;
        }
        if (pollinationApproachWitness != null) {
            if (!pollinationApproachWitness.observe(world)) return;
            pollinationApproachWitness = null;
        }
        if (report.pollinationClocks && report.pollinationClockResults.isEmpty()) {
            pollinationClockWitness = new PollinationClockWitness(world, player, base, report.pollinationClockResults);
            return;
        }
        if (pollinationClockWitness != null) {
            if (!pollinationClockWitness.observe(world, player)) return;
            pollinationClockWitness = null;
        }
        if (report.fed == null) {
            if (report.despawn) {
                despawnWitness = new DespawnWitness(world, player);
                report.despawnResult = despawnWitness.report;
            }
            if (report.hurt) DamageWitness.verify(world, player, report.hurtResults);
            coal = spawn(world, base, COAL, COAL, 0.5, 0.35, 602L, report.controls);
            skeleton = spawn(world, base, SKELETON, SKELETON, 5.5, 0.5, 1122L, false);
            report.initialDistanceSq = coal.getDistanceSq(skeleton);
            require(report.initialDistanceSq > 9D && report.initialDistanceSq < 64D, "Bad natural pair spacing");
            report.adults = sample(world, PARENTS);
            ItemStack poppy = new ItemStack(Blocks.RED_FLOWER, 1, 0);
            feed(coal, COAL, player, poppy, COAL_FEEDS, COAL_FEEDS);
            feed(skeleton, SKELETON, player, poppy, SKELETON_FEEDS, SKELETON_FEEDS);
            report.fed = sample(world, PARENTS);
            if (despawnWitness != null) despawnWitness.start(world, player);
            return;
        }
        if (despawnWitness != null) despawnWitness.observe(world);
        if (report.birth == null) {
            require(tick - report.fed.worldTick < BIRTH_LIMIT, "No stock AI birth in " + BIRTH_LIMIT + " world ticks");
            return;
        }
        if (report.birthEnd == null) {
            require(tick == report.birth.worldTick && tick - report.fed.worldTick <= BIRTH_LIMIT,
                    "Did not sample the actual birth tick within the allotted window");
            for (EntityResourcefulBee bee : Arrays.asList(coal, skeleton, newborn)) {
                require(world.getEntityFromUuid(bee.getUniqueID()) == bee, "Expected the exact live event brood");
            }
            report.birthEnd = sample(world, SPECIES);
            checkBirthEnd();
            if (report.courierClock) courierClockWitness = CourierClockWitness.store(world, player, base.add(34, 1, -11));
        } else if (report.controls && tick - report.birthEnd.worldTick == ARM_CONTROLS) {
            armControls(world, player);
        } else if (tick - report.birthEnd.worldTick >= BEFORE_SAVE) {
            BroodSnapshot now = sample(world, savedRoles());
            expectWindow(report.birthEnd, now, BEFORE_SAVE, "Birth to save");
            if (report.controls) {
                expectWindow(report.controlsFed, now, BEFORE_SAVE - ARM_CONTROLS, "Control feeding to save");
            }
            if (courierClockWitness != null) report.courierAtSave = courierClockWitness.beforeSave(world, BEFORE_SAVE);
            player.getServer().getPlayerList().saveAllPlayerData();
            explicitSaving = true;
            try {
                world.saveAllChunks(true, null);
                world.flushToDisk();
            } finally {
                explicitSaving = false;
            }
            require(report.explicitSaveEvents == 1 && Files.isRegularFile(save.resolve("level.dat")),
                    "Explicit overworld save did not complete");
            report.explicitSave = now;
            FMLLog.log.info("[offspring persistence] Explicit overworld save and Anvil flush completed at {}", tick);
            ready = true;
        }
    }

    @SubscribeEvent public void worldSave(WorldEvent.Save event) {
        if (explicitSaving && matches(event.getWorld())) report.explicitSaveEvents++;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void baby(BabyEntitySpawnEvent event) {
        if (!matches(event.getParentA().world)
                || !(event.getParentA() instanceof EntityResourcefulBee || event.getParentB() instanceof EntityResourcefulBee)) return;
        try {
            report.babyEvents++;
            require(!reading && report.fed != null && report.birth == null && !event.isCanceled(),
                    "Unexpected extra, cancelled or reopen birth");
            Entity a = event.getParentA(), b = event.getParentB();
            require(((a == coal && b == skeleton) || (a == skeleton && b == coal)) && event.getCausedByPlayer() == feeder
                            && a.getDistanceSq(b) < 9D, "Birth was not the fed pair's close approach with the real player cause");
            require(event.getChild() instanceof EntityResourcefulBee && WITHER.equals(species(event.getChild())),
                    "Stock family did not propose a registered Wither bee");
            newborn = (EntityResourcefulBee) event.getChild();
            track(WITHER, newborn);
            report.configuredAges.put(WITHER, newborn.definition().childGrowthDelay());
            report.birth = new Birth(a.world.getTotalWorldTime(), a.getDistanceSq(b), a, b, newborn, feeder);
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    private void checkBirthEnd() {
        for (String parent : PARENTS) {
            Bee before = report.fed.bees.get(parent), after = report.birthEnd.bees.get(parent);
            int cooldown = report.configuredAges.get(parent);
            require(after.uuid.equals(before.uuid) && after.persistent == before.persistent
                            && after.age > 0 && (after.age == cooldown || after.age == cooldown - 1)
                            && after.inLove == 0 && after.feedCount == 0 && report.playerUuid.equals(after.loveCause),
                    "Wrong parent cooldown, persistence or love/feed reset: " + parent);
        }
        Bee child = report.birthEnd.bees.get(WITHER);
        int juvenileAge = report.configuredAges.get(WITHER);
        require(child.uuid.equals(report.birth.childUuid) && child.age < 0
                        && (child.age == juvenileAge || child.age == juvenileAge + 1)
                        && child.persistent && child.inLove == 0 && child.feedCount == 0 && child.loveCause == null,
                "Wrong natural newborn age, persistence or love/feed state");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void join(EntityJoinWorldEvent event) {
        if (!matches(event.getWorld())) return;
        if (!reading) {
            if (storageClockWitness != null) storageClockWitness.joined(event);
            return;
        }
        Entity entity = event.getEntity();
        if (courierClockWitness != null && courierClockWitness.isCourier(entity)) {
            try {
                courierClockWitness.join(event);
            } catch (RuntimeException | LinkageError error) {
                fail(error);
            }
            return;
        }
        String role = roles.get(entity.getUniqueID().toString());
        if (role == null) {
            if (!SPECIES.contains(species(entity))) return;
            if (waitingForLifecycleClient) {
                // Once the exact saved brood is verified, nearby worldgen nests may release other bees.
                // They are not load events for a tracked UUID and don't change the lifecycle assertions.
                report.backgroundBeeJoins++;
                return;
            }
        }
        try {
            require(role != null && entity instanceof EntityResourcefulBee && !event.isCanceled(),
                    "Unexpected or denied saved bee join: " + species(entity));
            Bee bee = Bee.live((EntityResourcefulBee) entity);
            bee.expectAfter(report.anvil.snapshot.bees.get(role), 0, "Deserialized join " + role);
            long tick = event.getWorld().getTotalWorldTime();
            require(tick >= report.anvil.snapshot.worldTick, "Reopened world time predates the save");
            require(bee.ticksExisted == 0 && report.loadedAtJoin.putIfAbsent(role,
                    new Join(tick, bee)) == null, "Duplicate or already ticked load: " + role);
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    private void readTick(WorldServer world, EntityPlayerMP player) {
        long tick = world.getTotalWorldTime();
        report.playerUuid = player.getUniqueID().toString();
        require(report.playerUuid.equals(writer.playerUuid), "Reopen needs the same offline host");
        boolean courierReleased = courierClockWitness == null || courierClockWitness.observe(world, player);
        if (report.readAfter != null) {
            if (!courierReleased) return;
            if (!report.lifecycle) {
                ready = true;
            } else if (lifecycleWitness != null) {
                ready = lifecycleWitness.observe(world, player);
            } else if (clientSawJuvenile && (!report.controls || clientControlsObserved)) {
                BroodSnapshot start = sample(world, savedRoles());
                expectWindow(report.readAfter, start, tick - report.readAfter.worldTick, "Client tracking to full lifecycle");
                report.lifecycleResult = new LifecycleWitness.Observed();
                lifecycleWitness = new LifecycleWitness(world, player, start, writer.configuredAges, report.lifecycleResult);
            }
            return;
        }
        if (report.readFirst == null) {
            if (readWaitSince < 0) readWaitSince = tick;
            require(tick - readWaitSince < 80, "Saved brood did not rejoin within 80 world ticks after host login");
            if (!report.loadedAtJoin.keySet().equals(savedRoles())) return;
            BroodSnapshot now = sample(world, savedRoles());
            now.bees.forEach((role, bee) -> {
                require(bee.ticksExisted <= 120, "First live observation came too late: " + role);
                bee.expectAfter(report.anvil.snapshot.bees.get(role), bee.ticksExisted, "First reopened tick " + role);
            });
            if (report.controls) checkControlAttribution(world, now, player);
            report.readFirst = now;
        } else if (tick - report.readFirst.worldTick >= AFTER_REOPEN) {
            BroodSnapshot now = sample(world, savedRoles());
            expectWindow(report.readFirst, now, AFTER_REOPEN, "Reopen progression");
            if (report.controls) checkControlAttribution(world, now, player);
            require(report.fixtureSpawns == 0 && report.babyEvents == 0, "Read phase must not create a brood");
            report.readAfter = now;
            FMLLog.log.info("[offspring persistence] Verified the saved brood after {} loaded world ticks", AFTER_REOPEN);
            if (report.lifecycle) waitingForLifecycleClient = true;
            else ready = courierReleased;
        }
    }

    private Set<String> savedRoles() { return report.controls ? WITH_CONTROLS : SPECIES; }

    private void track(String role, EntityResourcefulBee bee) {
        require(!roles.containsValue(role) && roles.putIfAbsent(bee.getUniqueID().toString(), role) == null,
                "Duplicate tracked role or UUID: " + role);
    }

    private BroodSnapshot sample(WorldServer world, Set<String> expected) {
        BroodSnapshot result = new BroodSnapshot(world.getTotalWorldTime());
        for (Entity entity : world.getLoadedEntityList()) {
            // Forge keeps a just-killed entity in the loaded list until the end
            // of the server tick; it is not part of the live brood snapshot.
            if (entity.isDead) continue;
            String role = roles.get(entity.getUniqueID().toString());
            if (role == null && (waitingForLifecycleClient || !SPECIES.contains(species(entity)))) continue;
            require(role != null && entity instanceof EntityResourcefulBee
                            && world.getEntityFromUuid(entity.getUniqueID()) == entity,
                    "Untracked live brood member: " + species(entity));
            require(result.bees.putIfAbsent(role, Bee.live((EntityResourcefulBee) entity)) == null,
                    "Duplicate live brood member: " + role);
        }
        require(result.bees.keySet().equals(expected), "Wrong loaded brood: " + result.bees.keySet());
        return result;
    }

    private static void expectWindow(BroodSnapshot before, BroodSnapshot after, long ticks, String where) {
        require(after.worldTick - before.worldTick == ticks, where + ": unexpected elapsed world ticks");
        before.bees.forEach((role, earlier) -> {
            Bee bee = after.bees.get(role);
            require(bee != null && bee.ticksExisted - earlier.ticksExisted == ticks,
                    where + ": " + role + " did not tick once per world tick");
            bee.expectAfter(earlier, ticks, where + " " + role);
        });
    }

    private static BlockPos prepareWorld(WorldServer world, EntityPlayerMP player, BlockPos pen) {
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        world.setWorldTime(6000);
        for (String rule : Arrays.asList("doDaylightCycle", "doWeatherCycle", "doMobSpawning")) {
            world.getGameRules().setOrCreateGameRule(rule, "false");
        }
        for (int cx = (pen.getX() - 32) >> 4; cx <= (pen.getX() + 48) >> 4; cx++) {
            for (int cz = (pen.getZ() - 32) >> 4; cz <= (pen.getZ() + 48) >> 4; cz++) world.getChunkFromChunkCoords(cx, cz);
        }
        // The donor moves a new child from its constructor origin. Use the same open origin as
        // the birth placement fixture so a flat bedrock/dirt shaft does not strand the brood
        // about 1,000 blocks from this stock spawn platform while testing persistence.
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 0; z++) {
                for (int y = 0; y <= 8; y++) world.setBlockState(new BlockPos(x, y, z), Blocks.AIR.getDefaultState(), 2);
            }
        }
        // Same open platform as the stock natural-goal control; no hive, obstacle or AI intervention.
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(pen.getX() + 5.5, pen.getY() + 2.0, pen.getZ() - 14.5, 0F, 0F);
        for (int x = -3; x <= 11; x++) {
            for (int z = 5; z <= 13; z++) world.setBlockState(pen.add(x, 0, z), Blocks.STONE.getDefaultState(), 2);
        }
        return pen.south(9);
    }

    private void armControls(WorldServer world, EntityPlayerMP player) {
        // Remote, closed cells keep the normal AIs apart and within the active chunks of the same host.
        EntityResourcefulBee partial = spawn(world, controlCell(world, base.add(-14, 0, -24)),
                PARTIAL_COAL, COAL, 0.5, 0.5, 1610L, true);
        EntityResourcefulBee love = spawn(world, controlCell(world, base.add(22, 0, -24)),
                LOVE_WITHER, WITHER, 0.5, 0.5, 731L, true);
        feed(partial, PARTIAL_COAL, player, new ItemStack(Blocks.RED_FLOWER, 1, 0), 3, COAL_FEEDS);
        feed(love, LOVE_WITHER, player, new ItemStack(Items.ROTTEN_FLESH), WITHER_FEEDS, WITHER_FEEDS);
        report.controlsFed = sample(world, WITH_CONTROLS);
    }

    static BlockPos controlCell(WorldServer world, BlockPos center) {
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 0; y <= 5; y++) {
            if (y == 0 || y == 5 || Math.abs(x) == 2 || Math.abs(z) == 2) {
                world.setBlockState(center.add(x, y, z), Blocks.STONE.getDefaultState(), 2);
            }
        }
        return center;
    }

    private static void checkControlAttribution(WorldServer world, BroodSnapshot sample, EntityPlayerMP player) {
        Bee partial = sample.bees.get(PARTIAL_COAL), love = sample.bees.get(LOVE_WITHER);
        EntityResourcefulBee active = (EntityResourcefulBee) world.getEntityFromUuid(UUID.fromString(love.uuid));
        require(partial.feedCount == 3 && partial.inLove == 0 && partial.loveCause == null
                        && love.feedCount == WITHER_FEEDS && love.inLove > 0 && active.getLoveCause() == player,
                "Reopened feed controls or active player attribution changed");
    }

    private EntityResourcefulBee spawn(WorldServer world, BlockPos base, String role, String id,
                                       double x, double z, long seed, boolean persistent) {
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(id), world);
        require(entity instanceof EntityResourcefulBee, "Missing stock species " + id);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.getRNG().setSeed(seed);
        bee.setLocationAndAngles(base.getX() + x, base.getY() + 1.08, base.getZ() + z, 0F, 0F);
        if (persistent) bee.enablePersistence();
        require(world.spawnEntity(bee), "Failed to add fixture bee " + role);
        track(role, bee);
        report.fixtureSpawns++;
        return bee;
    }

    private void feed(EntityResourcefulBee bee, String role, EntityPlayerMP player, ItemStack food,
                      int amount, int threshold) {
        Bee adult = Bee.live(bee);
        require(adult.age == 0 && adult.feedCount == 0 && adult.inLove == 0 && adult.loveCause == null,
                "Not an untouched adult: " + role);
        require(bee.definition().feedAmount() == threshold && amount > 0 && amount <= threshold
                        && player.capabilities.isCreativeMode && bee.isBreedingItem(food), "Unexpected feed setup: " + role);
        report.feedAmounts.put(role, amount);
        report.configuredAges.put(role, bee.definition().breedDelay());
        ItemStack previous = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, food);
            for (int n = 1; n <= amount; n++) {
                require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                        "Real player interaction could not feed " + role);
                Bee fed = Bee.live(bee);
                require(fed.feedCount == n && fed.inLove == (n == threshold ? LOVE_START : 0),
                        "Real player feed did not advance step " + n + " of " + amount + " for " + role);
            }
            require(bee.getLoveCause() == (amount == threshold ? player : null)
                            && adult.persistent == bee.isNoDespawnRequired(),
                    "Unexpected feeding attribution or persistence: " + role);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
        }
    }

    private static String species(Entity bee) { return String.valueOf(EntityList.getKey(bee)); }

    private void fail(Throwable error) {
        FMLLog.log.error("[offspring persistence] " + report.phase + " failed", error);
        if (report.error == null) report.error = error.toString();
        ready = true;
    }

    private Path result(String phase) { return profile.resolve("offspring-persistence-" + phase + ".json"); }

    private void finish(Minecraft client) {
        finished = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        if (!armed) return;
        try {
            IntegratedServer server = client.getIntegratedServer();
            if (!reading && report.interruptAfterFlush && report.error == null && report.explicitSave != null) {
                require(server != null && !server.isServerStopped() && report.explicitSaveEvents == 1,
                        "Cannot interrupt a server that did not reach the guarded flush point");
                // An opt-in private writer must leave no shutdown save or normal unload behind.
                report.interruptArmed = true;
            } else {
                if (server != null) {
                    client.loadWorld(null); // Vanilla disconnect waits for the ordinary integrated-server stop/save.
                    // Follow the vanilla pause-menu disconnect path. The current render loop can still run once.
                    client.displayGuiScreen(new GuiMainMenu());
                    report.integratedServerStopped = server.isServerStopped();
                }
                require(report.integratedServerStopped, "Integrated server did not shut down cleanly");
            }
            report.passed = report.error == null && (reading ? report.readAfter != null && (!report.lifecycle
                    || (report.lifecycleResult != null && report.lifecycleResult.completed && report.lifecycleClientAdult != null))
                    && (!report.courierClock || report.courierRelease.confirmedLive)
                    : report.explicitSave != null && (!report.courierClock || report.courierAtSave != null));
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
        try {
            Files.write(result(report.phase), (JSON.toJson(report) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException error) {
            FMLLog.log.error("[offspring persistence] Could not write phase receipt", error);
            report.passed = false;
        }
        if (report.passed && report.interruptArmed) {
            try {
                // The launcher owns this disposable process handle. Forge's terminal guard need not be changed.
                FMLLog.log.warn("[offspring persistence] Awaiting private launcher interruption after the confirmed Anvil flush");
                Files.createFile(profile.resolve(INTERRUPT_TICKET));
                return;
            } catch (IOException error) {
                FMLLog.log.error("[offspring persistence] Could not arm the private launcher", error);
            }
        }
        client.shutdown();
    }

    private static final class Report {
        final int schema = 1;
        final boolean controls = Boolean.getBoolean(PREFIX + "controls");
        final boolean despawn = Boolean.getBoolean(PREFIX + "despawn");
        DespawnWitness.Observed despawnResult;
        final boolean hurt = Boolean.getBoolean(PREFIX + "hurt");
        final boolean age = Boolean.getBoolean(PREFIX + "age");
        AgeWitness.Observed ageResult;
        final boolean growthParticles = Boolean.getBoolean(PREFIX + "growthParticles");
        GrowthFeedbackWitness.Observed growthParticleResult;
        final boolean ageLock = Boolean.getBoolean(PREFIX + "ageLock");
        AgeLockWitness.Observed ageLockResult;
        final boolean storageClocks = Boolean.getBoolean(PREFIX + "storageClocks");
        StorageClockWitness.Observed storageClockResult;
        final boolean courierClock = Boolean.getBoolean(PREFIX + "courierClock");
        CourierClockWitness.Stored courierAtSave;
        CourierClockWitness.Release courierRelease;
        final boolean flightCorners = Boolean.getBoolean(PREFIX + "flightCorners");
        final Map<String, FlightCornerWitness.Observation> flightCornerResults = new TreeMap<>();
        final boolean flightSteps = Boolean.getBoolean(PREFIX + "flightSteps");
        final Map<String, FlightStepWitness.Observation> flightStepResults = new TreeMap<>();
        final boolean flightNavigation = Boolean.getBoolean(PREFIX + "flightNavigation");
        final Map<String, FlightNavigationWitness.Trip> flightNavigationResults = new TreeMap<>();
        final boolean waterTravel = Boolean.getBoolean(PREFIX + "waterTravel");
        final Map<String, Map<String, List<BeeWaterTravelTrace.Frame>>> waterTravelResults = new TreeMap<>();
        final boolean flightNodeTypes = Boolean.getBoolean(PREFIX + "flightNodeTypes");
        final List<FlightNodeTypeWitness.Sample> flightNodeTypeResults = new ArrayList<>();
        final boolean flightClocks = Boolean.getBoolean(PREFIX + "flightClocks");
        final Map<String, Map<String, FlightClockScenarios.Frame>> flightClockResults = new TreeMap<>();
        final Map<String, Map<String, FlightWorldUpdateScenarios.Frame>> flightWorldUpdateResults = new TreeMap<>();
        final boolean pollinationApproach = Boolean.getBoolean(PREFIX + "pollinationApproach");
        final Map<String, List<PollinationApproachWitness.Frame>> pollinationApproachResults = new TreeMap<>();
        final boolean pollinationClocks = Boolean.getBoolean(PREFIX + "pollinationClocks");
        final Map<String, PollinationClockTrace> pollinationClockResults = new TreeMap<>();
        final boolean lifecycle = Boolean.getBoolean(PREFIX + "lifecycle");
        LifecycleWitness.Observed lifecycleResult;
        LifecycleWitness.ClientSize lifecycleClientJuvenile, lifecycleClientAdult;
        int backgroundBeeJoins;
        final Map<String, DamageWitness.Hit> hurtResults = new TreeMap<>();
        String phase = System.getProperty(PREFIX + "phase"), runId = System.getProperty(PREFIX + "runId");
        final String javaVersion = System.getProperty("java.version");
        String savePath, playerUuid, error, ffdVersion;
        final boolean interruptAfterFlush = Boolean.getBoolean(PREFIX + "interruptAfterFlush");
        boolean passed, integratedServerStopped, interruptArmed;
        int fixtureSpawns, babyEvents, explicitSaveEvents;
        double initialDistanceSq;
        final Map<String, Integer> feedAmounts = new TreeMap<>(), configuredAges = new TreeMap<>(), clientFeeds = new TreeMap<>();
        BroodSnapshot adults, fed, birthEnd, controlsFed, explicitSave, readFirst, readAfter;
        Birth birth;
        SavedBrood anvil;
        final Map<String, Join> loadedAtJoin = new TreeMap<>();
    }

    private static final class Birth {
        final long worldTick;
        final double distanceSq;
        final String parentAUuid, parentBUuid, childUuid, childSpecies, playerUuid;

        Birth(long tick, double distanceSq, Entity a, Entity b, Entity child, EntityPlayerMP player) {
            worldTick = tick;
            this.distanceSq = distanceSq;
            parentAUuid = a.getUniqueID().toString();
            parentBUuid = b.getUniqueID().toString();
            childUuid = child.getUniqueID().toString();
            childSpecies = species(child);
            playerUuid = player.getUniqueID().toString();
        }
    }

    private static final class Join {
        final long worldTick;
        final Bee bee;

        Join(long tick, Bee bee) { this.worldTick = tick; this.bee = bee; }
    }
}
