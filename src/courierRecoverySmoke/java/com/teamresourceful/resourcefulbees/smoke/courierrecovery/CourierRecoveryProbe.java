package com.teamresourceful.resourcefulbees.smoke.courierrecovery;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.Bee;
import com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.Mode;
import com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.Snapshot;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.MinecraftException;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.*;

@Mod(modid = CourierRecoveryProbe.ID, name = "Resourceful Bees Courier Recovery QA", version = "1",
        clientSideOnly = true, dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = CourierRecoveryProbe.ID, value = Side.CLIENT)
public final class CourierRecoveryProbe {
    public static final String ID = "rbcourierrecovery";
    static final ResourceLocation PORT_ID = new ResourceLocation(ID, "port");
    // Wire protocol of the existing interrupt-private-writer.py; only this probe JAR is staged in this run.
    private static final String PREFIX = "resourcefulbees.smoke.naturalOffspringPersistence.";
    private static final String MARKER = ".rb-natural-offspring-persistence", TICKET = ".rb-offspring-await-interrupt";
    private static final String WORLD = "RBCourierRecovery";
    private static final String ENERGY_PHASE = "energy-ports", FLUID_PHASE = "fluid-pickup";
    private static final long SEED = 9983436L;
    private static final int TICK_LIMIT = 1400;
    private static final Gson JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();
    private static final Block PORT = new CourierRecoveryPort.FixtureBlock();

    private final Report report = new Report();
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(210);
    private boolean reading, energyPorts, fluidMode, launched, finished, settingUp, explicitSaving;
    private volatile boolean active, ready;
    private Path profile, save;
    private CourierRecoveryScenario scenario;
    private Map<String, int[]> energyPortRows;
    private CourierFluidPickupWitness fluidPickup;
    private Report writer;
    private long startTick = -1;

    static Block fixtureBlock() { return PORT; }

    @SubscribeEvent public static void registerBlock(RegistryEvent.Register<Block> event) {
        event.getRegistry().register(PORT);
    }

    @Mod.EventHandler public void preInit(FMLPreInitializationEvent event) {
        GameRegistry.registerTileEntity(CourierRecoveryPort.class, PORT_ID);
    }

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (report.phase == null) return;
        report.ffdVersion = Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion();
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (ready) finish(client);
            else if (System.nanoTime() - deadline >= 0) throw new IllegalStateException("Wall time expired in " + report.phase);
            else if (!launched && client.currentScreen instanceof GuiMainMenu) launch(client);
            else if (active && client.world != null && client.currentScreen instanceof GuiIngameMenu) client.displayGuiScreen(null);
        } catch (IOException | RuntimeException | LinkageError error) {
            fail(error);
            finish(client);
        }
    }

    private void launch(Minecraft client) throws IOException {
        profile = client.mcDataDir.toPath().toRealPath();
        require(profile.getFileName().toString().equals("client") && profile.getParent().getFileName().toString().equals("rb-active-instance")
                        && report.runId != null && report.runId.matches("[0-9a-f]{32}")
                        && Files.isRegularFile(profile.resolve(MARKER))
                        && report.runId.equals(new String(Files.readAllBytes(profile.resolve(MARKER)), StandardCharsets.UTF_8).trim()),
                "Refusing an unmarked / non-private client save");
        energyPorts = ENERGY_PHASE.equals(report.phase);
        fluidMode = FLUID_PHASE.equals(report.phase);
        boolean singleJvm = energyPorts || fluidMode;
        require(("write".equals(report.phase) || "reopen".equals(report.phase) || singleJvm)
                && !Files.exists(result(report.phase)) && report.interruptAfterFlush != singleJvm
                && "1.7.1".equals(report.ffdVersion) && "1.8.0_202".equals(report.javaVersion),
                "Wrong phase, stale receipt or unpinned runtime");
        launched = true;
        reading = "reopen".equals(report.phase);
        if (energyPorts) {
            require("ENERGY".equals(report.resource) && "PORT_CONTRACT".equals(report.mode)
                    && !Files.exists(result("write")), "Expected only the energy-port witness, no writer phase");
        } else if (fluidMode) {
            require("FLUID".equals(report.resource) && "FLUID_PICKUP".equals(report.mode)
                    && !Files.exists(result("write")), "Expected only the live fluid-pickup witness, no writer phase");
        } else {
            scenario = new CourierRecoveryScenario(Resource.valueOf(report.resource), Mode.valueOf(report.mode));
            report.dose = scenario.dose;
            report.preAccepted = scenario.preAccepted;
        }
        save = profile.resolve("saves").resolve(WORLD);
        report.savePath = save.toString();
        if (reading) {
            try (Reader input = Files.newBufferedReader(result("write"), StandardCharsets.UTF_8)) {
                writer = JSON.fromJson(input, Report.class);
            }
            require(writer != null && writer.schema == 1 && writer.passed && writer.error == null && writer.interruptArmed
                    && writer.interruptAfterFlush && !writer.integratedServerStopped && writer.explicitSaveEvents == 1
                    && "write".equals(writer.phase) && report.runId.equals(writer.runId) && report.mode.equals(writer.mode)
                    && report.resource.equals(writer.resource) && report.savePath.equals(writer.savePath)
                    && report.ffdVersion.equals(writer.ffdVersion) && report.javaVersion.equals(writer.javaVersion)
                    && writer.explicitSave != null && Files.isRegularFile(profile.resolve(TICKET)), "Wrong writer flush receipt");
            // The writer receipt is an oracle only. Nothing is created or patched in the saved world on reopening.
            report.anvil = CourierCheckpointAnvil.inspect(save, WORLD, SEED, scenario, writer.explicitSave);
            require(JSON.toJsonTree(report.anvil).equals(JSON.toJsonTree(writer.explicitSave)),
                    "Raw Anvil worker/route/ports do not match the flushed snapshot");
            scenario.expectHeld(report.anvil, report.anvil.colony.id, "raw Anvil checkpoint");
        } else {
            require(!Files.exists(save) && !Files.exists(result("reopen")) && !Files.exists(profile.resolve(TICKET)),
                    "Expected a fresh private world and no interruption ticket");
        }
        client.gameSettings.pauseOnLostFocus = false;
        client.gameSettings.renderDistanceChunks = 4;
        active = true;
        client.launchIntegratedServer(WORLD, WORLD, reading ? null : new WorldSettings(SEED, GameType.CREATIVE, false, false, WorldType.FLAT));
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !matches(event.world) || event.world.playerEntities.isEmpty()) return;
        WorldServer world = (WorldServer) event.world;
        try {
            long now = world.getTotalWorldTime();
            if (startTick == -1) {
                require(world.getMinecraftServer() instanceof IntegratedServer && world.getSeed() == SEED
                        && save.toRealPath().equals(world.getSaveHandler().getWorldDirectory().toPath().toRealPath()),
                        "Wrong integrated-world save");
                startTick = now;
            }
            if (energyPorts) {
                energyPortRows = CourierEnergyPortWitness.verify(world, event.world.getSpawnPoint().up(12));
                ready = true;
                return;
            }
            if (fluidMode) {
                require(now - startTick < TICK_LIMIT, "Fluid pickup timed out at world tick " + now
                        + ": " + (fluidPickup == null ? "setup" : fluidPickup.progress()));
                if (fluidPickup == null) {
                    fluidPickup = new CourierFluidPickupWitness(world, (EntityPlayerMP) event.world.playerEntities.get(0));
                } else if (fluidPickup.tick(world)) {
                    ready = true;
                }
                return;
            }
            require(now - startTick < TICK_LIMIT, "Timed out at world tick " + now + " (pickup=" + (scenario.pickup == null ? "none" : scenario.pickup.worldTick)
                    + ", reopened delivery gate=" + scenario.openedTick + ")");
            if (reading) readTick(world);
            else if (!settingUp) {
                settingUp = true;
                scenario.setUp(world, (EntityPlayerMP) world.playerEntities.get(0));
            } else {
                Snapshot checkpoint = scenario.writerTick(world);
                report.pickup = scenario.pickup;
                if (checkpoint != null) flushAndHold(world, checkpoint);
            }
        } catch (IOException | MinecraftException | RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void join(EntityJoinWorldEvent event) {
        if (!reading || !matches(event.getWorld())) return;
        Entity entity = event.getEntity();
        if (!WORKER.equals(entity.getUniqueID()) && !SPECIES.equals(EntityList.getKey(entity))) return;
        try {
            require(++report.reopenJoins == 1 && !event.isCanceled() && entity instanceof EntityResourcefulBee
                    && !((EntityLiving) entity).isAIDisabled(), "Unexpected, canceled or duplicate post-reopen entity join");
            report.joined = scenario.liveBee((EntityResourcefulBee) entity);
            require(report.joined.sameSavedBee(report.anvil.bee)
                    && State.TRAVELING_TO_DESTINATION.name().equals(report.joined.state),
                    "Naturally loaded entity did not keep the saved UUID, position, route and cargo with the expected resumed state");
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    private boolean matches(World world) {
        return active && !ready && world instanceof WorldServer && world.provider.getDimension() == 0
                && WORLD.equals(world.getWorldInfo().getWorldName());
    }

    @SubscribeEvent public void worldSave(WorldEvent.Save event) {
        if (explicitSaving && matches(event.getWorld())) ++report.explicitSaveEvents;
    }

    private void flushAndHold(WorldServer world, Snapshot checkpoint) throws IOException, MinecraftException {
        require(report.pickup != null && report.pickup.worldTick < checkpoint.worldTick, "Checkpoint did not follow actual source pickup");
        world.getMinecraftServer().getPlayerList().saveAllPlayerData();
        explicitSaving = true;
        try {
            world.saveAllChunks(true, null);
            world.flushToDisk();
        } finally {
            explicitSaving = false;
        }
        require(report.explicitSaveEvents == 1 && Files.isRegularFile(save.resolve("level.dat"))
                && !world.getMinecraftServer().isServerStopped(), "Explicit writer flush did not complete exactly once");
        report.explicitSave = checkpoint;
        report.interruptArmed = true;
        report.passed = true; // This is only the guard for the existing process owner, not the two-JVM verdict.
        publish();
        FMLLog.log.info("[courier recovery] Holding the marked integrated writer at flush tick {}", checkpoint.worldTick);
        Files.createFile(profile.resolve(TICKET));
        try {
            // No later world tick or graceful server shutdown can replace the accepted checkpoint.
            new CountDownLatch(1).await(45, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The owner did not terminate the held JVM", error);
        }
        throw new IllegalStateException("Private launcher did not terminate the marked writer after its flush ticket");
    }

    private void readTick(WorldServer world) {
        if (!world.isBlockLoaded(HOME) || !world.isBlockLoaded(OLD.pos) || report.reopenJoins == 0) return;
        Snapshot seen = scenario.live(world);
        String colony = report.anvil.colony.id;
        if (report.first == null) {
            require(seen.worldTick > report.anvil.worldTick, "Reopen did not tick forward from the flushed checkpoint");
            scenario.expectHeld(seen, colony, "first live read");
            report.first = seen;
        }
        if (scenario.openedTick == -1) {
            scenario.expectHeld(seen, colony, "held before release");
            if (seen.worldTick - report.first.worldTick >= HOLD_TICKS && seen.bee.inside(OLD.pos)
                    && State.BLOCKED.name().equals(seen.bee.state)) {
                report.held = seen;
                scenario.allowDelivery(world, seen.worldTick);
            }
            return;
        }
        if (report.delivered == null && seen.oldPort.amount == scenario.preAccepted) {
            scenario.expectPending(seen, colony, "released gate before delivery");
            require(seen.oldPort.allowance == 2 * scenario.dose && seen.bee.cargo == scenario.dose - scenario.preAccepted,
                    "After reopening the gate, cargo vanished before committing to the old port");
            return;
        }
        scenario.expectDelivered(seen, colony, "delivery and duplicate watch");
        if (report.delivered == null) {
            require(seen.bee != null && WORKER.toString().equals(seen.bee.uuid), "First successful delivery lost its live courier");
            report.delivered = seen;
        }
        if (!seen.colony.original && !seen.colony.pending && seen.worldTick - report.delivered.worldTick >= QUIET_TICKS) {
            require(report.reopenJoins == 1, "Post-delivery watch crossed another courier spawn");
            report.settled = seen;
            ready = true;
        }
    }

    private Path result(String phase) { return profile.resolve("offspring-persistence-" + phase + ".json"); }

    private void publish() throws IOException {
        String payload;
        if (energyPorts) {
            JsonObject data = JSON.toJsonTree(report).getAsJsonObject();
            data.add("energyPorts", JSON.toJsonTree(energyPortRows));
            payload = JSON.toJson(data);
        } else if (fluidMode) {
            JsonObject data = JSON.toJsonTree(report).getAsJsonObject();
            data.add("fluidPickup", JSON.toJsonTree(fluidPickup == null ? null : fluidPickup.proofs));
            payload = JSON.toJson(data);
        } else {
            payload = JSON.toJson(report);
        }
        Files.write(result(report.phase), (payload + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private void fail(Throwable error) {
        report.passed = false;
        if (report.error == null) report.error = error.toString();
        FMLLog.log.error("[courier recovery] " + report.phase, error);
        ready = true;
    }

    private void finish(Minecraft client) {
        finished = true;
        active = false;
        MinecraftForge.EVENT_BUS.unregister(this);
        if (!launched) return; // Before validating the private marker, never touch the player's client/world.
        try {
            IntegratedServer server = client.getIntegratedServer();
            if (server != null) {
                client.loadWorld(null);
                client.displayGuiScreen(new GuiMainMenu());
                report.integratedServerStopped = server.isServerStopped();
            }
            boolean complete = energyPorts ? energyPortRows != null
                    : fluidMode ? fluidPickup != null && fluidPickup.complete() : reading && report.settled != null;
            report.passed = report.error == null && report.integratedServerStopped && complete;
            if (!Files.exists(result(report.phase))) publish();
        } catch (IOException | RuntimeException | LinkageError error) {
            fail(error);
        } finally {
            client.shutdown();
        }
    }

    private static final class Report {
        int schema = 1;
        String phase = System.getProperty(PREFIX + "phase"), runId = System.getProperty(PREFIX + "runId");
        String mode = System.getProperty(PREFIX + "courierRecoveryMode"), resource = System.getProperty(PREFIX + "courierRecoveryResource");
        String javaVersion = System.getProperty("java.version"), ffdVersion, savePath, error;
        boolean interruptAfterFlush = Boolean.getBoolean(PREFIX + "interruptAfterFlush");
        boolean passed, integratedServerStopped, interruptArmed;
        int explicitSaveEvents, reopenJoins, dose, preAccepted;
        Snapshot pickup, explicitSave, anvil, first, held, delivered, settled;
        Bee joined;
    }
}
